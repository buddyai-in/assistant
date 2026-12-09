-- Memory module V2 (PostgreSQL): knowledge graph (CP-P1-16; ADR-002 fact write gate, ADR-004, ADR-006).
-- Same logical schema as the SQLite migration. Instants are BIGINT epoch millis UTC; ids are ULIDs.
-- NEVER_LOG content is never stored (ADR-002).
-- PostgreSQL enforces column types itself, so no typeof() triggers are needed.

CREATE TABLE entities (
  id         CHAR(26)     NOT NULL PRIMARY KEY,
  subject_id VARCHAR(128) NOT NULL,
  kind       TEXT         NOT NULL,
  name       TEXT         NOT NULL,
  created_at BIGINT       NOT NULL
);
CREATE INDEX idx_entities_subject ON entities (subject_id);

CREATE TABLE relations (
  id             CHAR(26)     NOT NULL PRIMARY KEY,
  subject_id     VARCHAR(128) NOT NULL,
  from_entity_id CHAR(26)     NOT NULL REFERENCES entities (id),
  to_entity_id   CHAR(26)     NOT NULL REFERENCES entities (id),
  kind           TEXT         NOT NULL,
  trust_level    TEXT         NOT NULL CHECK (trust_level IN ('UNTRUSTED_EXTERNAL', 'VERIFIED_SYSTEM', 'TRUSTED_USER')),
  created_at     BIGINT       NOT NULL
);
CREATE INDEX idx_relations_from ON relations (from_entity_id);
CREATE INDEX idx_relations_to ON relations (to_entity_id);

-- Canonical facts. current_version points at the newest fact_versions row (moved by FactService, CP-P1-17).
-- The pointer is a deferred composite FK (added below, after fact_versions exists), so a fact and its first version go in one transaction.
CREATE TABLE facts (
  id              CHAR(26)     NOT NULL PRIMARY KEY,
  subject_id      VARCHAR(128) NOT NULL,
  entity_id       CHAR(26)     NOT NULL REFERENCES entities (id),
  predicate       TEXT         NOT NULL,
  current_version BIGINT       NOT NULL CHECK (current_version >= 1),
  created_at      BIGINT       NOT NULL
);
CREATE INDEX idx_facts_entity ON facts (entity_id);

-- Append-only history. A version is in force until the next version's valid_from (LEAD(valid_from));
-- there is no valid_to. Retraction is a tombstone version with retracted = TRUE.
-- Only trusted provenance may write here (ADR-002 write gate), so the CHECK excludes
-- UNTRUSTED_EXTERNAL; untrusted content goes to fact_proposals.
CREATE TABLE fact_versions (
  fact_id         CHAR(26)    NOT NULL REFERENCES facts (id),
  version         BIGINT      NOT NULL CHECK (version >= 1),
  value           TEXT        NOT NULL,
  trust_level     TEXT        NOT NULL CHECK (trust_level IN ('VERIFIED_SYSTEM', 'TRUSTED_USER')),
  source          TEXT        NOT NULL,
  origin_event_id CHAR(26),
  valid_from      BIGINT      NOT NULL,
  retracted       BOOLEAN     NOT NULL DEFAULT FALSE,
  created_at      BIGINT      NOT NULL,
  PRIMARY KEY (fact_id, version)
);

-- Non-canonical proposals from any trust level, awaiting owner confirmation.
CREATE TABLE fact_proposals (
  id              CHAR(26)     NOT NULL PRIMARY KEY,
  subject_id      VARCHAR(128) NOT NULL,
  entity_id       CHAR(26)     NOT NULL REFERENCES entities (id),
  predicate       TEXT         NOT NULL,
  value           TEXT         NOT NULL,
  trust_level     TEXT         NOT NULL CHECK (trust_level IN ('UNTRUSTED_EXTERNAL', 'VERIFIED_SYSTEM', 'TRUSTED_USER')),
  source          TEXT         NOT NULL,
  origin_event_id CHAR(26),
  status          TEXT         NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED')),
  created_at      BIGINT       NOT NULL,
  decided_at      BIGINT
);
CREATE INDEX idx_fact_proposals_entity ON fact_proposals (entity_id);

-- facts.current_version must name an existing version; checked at commit so both rows can go in together.
ALTER TABLE facts ADD CONSTRAINT facts_current_version_fk
  FOREIGN KEY (id, current_version) REFERENCES fact_versions (fact_id, version) DEFERRABLE INITIALLY DEFERRED;

-- Versions are never rewritten (BEFORE UPDATE also fires for UPDATE ... SET x = x).
CREATE FUNCTION fact_versions_reject_update() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION 'fact_versions is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER fact_versions_no_update BEFORE UPDATE ON fact_versions
  FOR EACH ROW EXECUTE FUNCTION fact_versions_reject_update();
