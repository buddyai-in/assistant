-- Memory module V2 (SQLite): knowledge graph (CP-P1-16; ADR-002 fact write gate, ADR-004, ADR-006).
-- Same logical schema as the PostgreSQL migration. Instants are BIGINT epoch millis UTC; ids are ULIDs.
-- Key columns use VARCHAR(n) because jOOQ's DDL parser maps TEXT to CLOB.
-- NEVER_LOG content is never stored (ADR-002).
-- SQLite is dynamically typed, so every integer column used for ordering also gets a typeof() trigger.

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
-- The pointer is a deferred composite FK, so a fact and its first version go in one transaction.
CREATE TABLE facts (
  id              VARCHAR(26)  NOT NULL PRIMARY KEY,
  subject_id      VARCHAR(128) NOT NULL,
  entity_id       VARCHAR(26)  NOT NULL REFERENCES entities (id),
  predicate       TEXT         NOT NULL,
  current_version BIGINT       NOT NULL CHECK (current_version >= 1),
  created_at      BIGINT       NOT NULL
  /* [jooq ignore start] */
  -- fact_versions is created after facts and jOOQ's DDL parser needs the order; SQLite does not.
  , FOREIGN KEY (id, current_version) REFERENCES fact_versions (fact_id, version) DEFERRABLE INITIALLY DEFERRED
  /* [jooq ignore stop] */
);
CREATE INDEX idx_facts_entity ON facts (entity_id);

-- Append-only history. A version is in force until the next version's valid_from (LEAD(valid_from));
-- there is no valid_to. Retraction is a tombstone version with retracted = 1. The column is declared BOOLEAN
-- (parity with PostgreSQL) but SQLite stores 0/1, enforced by CHECK and the typeof() trigger.
-- Only trusted provenance may write here (ADR-002 write gate), so the CHECK excludes
-- UNTRUSTED_EXTERNAL; untrusted content goes to fact_proposals.
CREATE TABLE fact_versions (
  fact_id         VARCHAR(26) NOT NULL REFERENCES facts (id),
  version         BIGINT      NOT NULL CHECK (version >= 1),
  value           TEXT        NOT NULL,
  trust_level     TEXT        NOT NULL CHECK (trust_level IN ('VERIFIED_SYSTEM', 'TRUSTED_USER')),
  source          TEXT        NOT NULL,
  origin_event_id VARCHAR(26),
  valid_from      BIGINT      NOT NULL,
  retracted       BOOLEAN     NOT NULL DEFAULT 0 /* [jooq ignore start] */ CHECK (retracted IN (0, 1)) /* [jooq ignore stop] */,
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

CREATE TRIGGER fact_versions_types BEFORE INSERT ON fact_versions
WHEN typeof(NEW.version) <> 'integer' OR typeof(NEW.valid_from) <> 'integer'
  OR typeof(NEW.created_at) <> 'integer' OR typeof(NEW.retracted) <> 'integer'
BEGIN
  SELECT RAISE(ABORT, 'fact_versions: version, valid_from, retracted and created_at must be an integer');
END;

CREATE TRIGGER facts_types_insert BEFORE INSERT ON facts
WHEN typeof(NEW.current_version) <> 'integer' OR typeof(NEW.created_at) <> 'integer'
BEGIN
  SELECT RAISE(ABORT, 'facts: current_version and created_at must be an integer');
END;

CREATE TRIGGER facts_types_update BEFORE UPDATE ON facts
WHEN typeof(NEW.current_version) <> 'integer' OR typeof(NEW.created_at) <> 'integer'
BEGIN
  SELECT RAISE(ABORT, 'facts: current_version and created_at must be an integer');
END;

CREATE TRIGGER entities_types_insert BEFORE INSERT ON entities
WHEN typeof(NEW.created_at) <> 'integer'
BEGIN
  SELECT RAISE(ABORT, 'entities: created_at must be an integer');
END;

CREATE TRIGGER entities_types_update BEFORE UPDATE ON entities
WHEN typeof(NEW.created_at) <> 'integer'
BEGIN
  SELECT RAISE(ABORT, 'entities: created_at must be an integer');
END;

CREATE TRIGGER relations_types_insert BEFORE INSERT ON relations
WHEN typeof(NEW.created_at) <> 'integer'
BEGIN
  SELECT RAISE(ABORT, 'relations: created_at must be an integer');
END;

CREATE TRIGGER relations_types_update BEFORE UPDATE ON relations
WHEN typeof(NEW.created_at) <> 'integer'
BEGIN
  SELECT RAISE(ABORT, 'relations: created_at must be an integer');
END;

CREATE TRIGGER fact_proposals_types_insert BEFORE INSERT ON fact_proposals
WHEN typeof(NEW.created_at) <> 'integer' OR (NEW.decided_at IS NOT NULL AND typeof(NEW.decided_at) <> 'integer')
BEGIN
  SELECT RAISE(ABORT, 'fact_proposals: created_at and decided_at must be an integer');
END;

CREATE TRIGGER fact_proposals_types_update BEFORE UPDATE ON fact_proposals
WHEN typeof(NEW.created_at) <> 'integer' OR (NEW.decided_at IS NOT NULL AND typeof(NEW.decided_at) <> 'integer')
BEGIN
  SELECT RAISE(ABORT, 'fact_proposals: created_at and decided_at must be an integer');
END;
/* [jooq ignore stop] */
