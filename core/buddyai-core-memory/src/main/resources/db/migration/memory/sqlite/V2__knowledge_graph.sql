-- Memory module V2 (SQLite): knowledge graph (CP-P1-16; ADR-002 fact write gate, ADR-004, ADR-006).
-- Same logical schema as the PostgreSQL migration. Instants are BIGINT epoch millis UTC; ids are ULIDs.
-- Key columns use VARCHAR(n) because jOOQ's DDL parser maps TEXT to CLOB.
-- NEVER_LOG content is never stored (ADR-002).

CREATE TABLE entities (
  id         VARCHAR(26)  NOT NULL PRIMARY KEY,
  subject_id VARCHAR(128) NOT NULL,
  kind       TEXT         NOT NULL,
  name       TEXT         NOT NULL,
  created_at BIGINT       NOT NULL
);
CREATE INDEX idx_entities_subject ON entities (subject_id);

CREATE TABLE relations (
  id             VARCHAR(26)  NOT NULL PRIMARY KEY,
  subject_id     VARCHAR(128) NOT NULL,
  from_entity_id VARCHAR(26)  NOT NULL REFERENCES entities (id),
  to_entity_id   VARCHAR(26)  NOT NULL REFERENCES entities (id),
  kind           TEXT         NOT NULL,
  trust_level    TEXT         NOT NULL CHECK (trust_level IN ('UNTRUSTED_EXTERNAL', 'VERIFIED_SYSTEM', 'TRUSTED_USER')),
  created_at     BIGINT       NOT NULL
);
CREATE INDEX idx_relations_from ON relations (from_entity_id);
CREATE INDEX idx_relations_to ON relations (to_entity_id);

-- Canonical facts. current_version points at the newest fact_versions row (moved by FactService, CP-P1-17).
CREATE TABLE facts (
  id              VARCHAR(26)  NOT NULL PRIMARY KEY,
  subject_id      VARCHAR(128) NOT NULL,
  entity_id       VARCHAR(26)  NOT NULL REFERENCES entities (id),
  predicate       TEXT         NOT NULL,
  current_version BIGINT       NOT NULL,
  created_at      BIGINT       NOT NULL
);
CREATE INDEX idx_facts_entity ON facts (entity_id);

-- Append-only history. Only trusted provenance may write here (ADR-002 write gate), so the CHECK
-- excludes UNTRUSTED_EXTERNAL; untrusted content goes to fact_proposals.
CREATE TABLE fact_versions (
  fact_id         VARCHAR(26) NOT NULL REFERENCES facts (id),
  version         BIGINT      NOT NULL,
  value           TEXT        NOT NULL,
  trust_level     TEXT        NOT NULL CHECK (trust_level IN ('VERIFIED_SYSTEM', 'TRUSTED_USER')),
  source          TEXT        NOT NULL,
  origin_event_id VARCHAR(26),
  valid_from      BIGINT      NOT NULL,
  valid_to        BIGINT,
  created_at      BIGINT      NOT NULL,
  PRIMARY KEY (fact_id, version)
);

-- Non-canonical proposals from any trust level, awaiting owner confirmation.
CREATE TABLE fact_proposals (
  id              VARCHAR(26)  NOT NULL PRIMARY KEY,
  subject_id      VARCHAR(128) NOT NULL,
  entity_id       VARCHAR(26)  NOT NULL REFERENCES entities (id),
  predicate       TEXT         NOT NULL,
  value           TEXT         NOT NULL,
  trust_level     TEXT         NOT NULL CHECK (trust_level IN ('UNTRUSTED_EXTERNAL', 'VERIFIED_SYSTEM', 'TRUSTED_USER')),
  source          TEXT         NOT NULL,
  origin_event_id VARCHAR(26),
  status          TEXT         NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED')),
  created_at      BIGINT       NOT NULL,
  decided_at      BIGINT
);
CREATE INDEX idx_fact_proposals_entity ON fact_proposals (entity_id);

/* [jooq ignore start] */
-- Versions are never rewritten. The BEFORE INSERT trigger closes INSERT OR REPLACE, which deletes the
-- old row without firing DELETE triggers.
CREATE TRIGGER fact_versions_no_update BEFORE UPDATE ON fact_versions
BEGIN
  SELECT RAISE(ABORT, 'fact_versions is append-only');
END;

CREATE TRIGGER fact_versions_no_replace BEFORE INSERT ON fact_versions
WHEN EXISTS (SELECT 1 FROM fact_versions WHERE fact_id = NEW.fact_id AND version = NEW.version)
BEGIN
  SELECT RAISE(ABORT, 'fact_versions is append-only');
END;
/* [jooq ignore stop] */
