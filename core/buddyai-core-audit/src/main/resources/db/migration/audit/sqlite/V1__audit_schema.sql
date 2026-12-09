-- Audit module schema V1 (ADR-006 section 3, ADR-007, audit-spec). SQLite dialect.
-- Keep logically identical to ../postgresql/V1__audit_schema.sql (AuditMigrationParityTest).
-- Key columns use VARCHAR(n), not TEXT: jOOQ DDL parsing maps TEXT to CLOB, and a CLOB cannot be a primary key.
-- 64-bit values (seq, epoch millis) are BIGINT.

CREATE TABLE audit_events (
  seq            BIGINT       NOT NULL PRIMARY KEY CHECK (seq >= 1),
  event_id       VARCHAR(26)  NOT NULL UNIQUE,
  event_type     TEXT         NOT NULL,
  recorded_at    BIGINT       NOT NULL,
  observed_at    BIGINT       NOT NULL,
  key_id         VARCHAR(26)  NOT NULL,
  payload        BLOB         NOT NULL,
  payload_digest VARCHAR(71)  NOT NULL,
  prev_hash      VARCHAR(71)  NOT NULL,
  hash           VARCHAR(71)  NOT NULL
);

CREATE TABLE audit_chain_head (
  id   INTEGER     NOT NULL PRIMARY KEY CHECK (id = 1),
  seq  BIGINT      NOT NULL,
  hash VARCHAR(71) NOT NULL
);

CREATE TABLE audit_anchors (
  seq           BIGINT      NOT NULL PRIMARY KEY,
  install_id    VARCHAR(26) NOT NULL,
  hash          VARCHAR(71) NOT NULL,
  recorded_at   BIGINT      NOT NULL,
  signer_key_id VARCHAR(26) NOT NULL,
  statement     BLOB        NOT NULL,
  signature     BLOB        NOT NULL
);

CREATE TABLE subject_keys (
  key_id      VARCHAR(26) NOT NULL PRIMARY KEY,
  subject_id  VARCHAR(26) NOT NULL,
  kek_id      VARCHAR(64) NOT NULL,
  wrapped_dek BLOB        NOT NULL,
  created_at  BIGINT      NOT NULL
);

CREATE INDEX subject_keys_subject_idx ON subject_keys (subject_id);

/* [jooq ignore start] */
INSERT INTO audit_chain_head (id, seq, hash)
VALUES (1, 0, 'sha256:0000000000000000000000000000000000000000000000000000000000000000');

-- Append-only: the database rejects changes to history even if Java is bypassed.
CREATE TRIGGER audit_events_no_update BEFORE UPDATE ON audit_events
BEGIN
  SELECT RAISE(ABORT, 'audit_events is append-only');
END;

CREATE TRIGGER audit_events_no_delete BEFORE DELETE ON audit_events
BEGIN
  SELECT RAISE(ABORT, 'audit_events is append-only');
END;

CREATE TRIGGER audit_anchors_no_update BEFORE UPDATE ON audit_anchors
BEGIN
  SELECT RAISE(ABORT, 'audit_anchors is append-only');
END;

CREATE TRIGGER audit_anchors_no_delete BEFORE DELETE ON audit_anchors
BEGIN
  SELECT RAISE(ABORT, 'audit_anchors is append-only');
END;

-- The chain head is one row that only moves forward.
CREATE TRIGGER audit_chain_head_no_delete BEFORE DELETE ON audit_chain_head
BEGIN
  SELECT RAISE(ABORT, 'audit_chain_head is append-only');
END;

CREATE TRIGGER audit_chain_head_forward_only BEFORE UPDATE ON audit_chain_head
WHEN typeof(NEW.seq) <> 'integer' OR NEW.seq <= OLD.seq OR NEW.id <> OLD.id
BEGIN
  SELECT RAISE(ABORT, 'audit_chain_head is append-only: seq must increase');
END;

-- INSERT OR REPLACE deletes the conflicting row without firing DELETE triggers (recursive_triggers
-- is off), and the tables are not STRICT (a text seq sorts above every integer). BEFORE INSERT
-- triggers close both holes: type check, then reject any key that already exists.
CREATE TRIGGER audit_events_no_replace BEFORE INSERT ON audit_events
WHEN typeof(NEW.seq) <> 'integer'
  OR EXISTS (SELECT 1 FROM audit_events WHERE seq = NEW.seq OR event_id = NEW.event_id)
BEGIN
  SELECT RAISE(ABORT, 'audit_events is append-only: bad or duplicate seq/event_id');
END;

CREATE TRIGGER audit_anchors_no_replace BEFORE INSERT ON audit_anchors
WHEN typeof(NEW.seq) <> 'integer'
  OR EXISTS (SELECT 1 FROM audit_anchors WHERE seq = NEW.seq)
BEGIN
  SELECT RAISE(ABORT, 'audit_anchors is append-only: bad or duplicate seq');
END;

-- The only row is the seed above; no later INSERT (including REPLACE) may touch the head.
CREATE TRIGGER audit_chain_head_no_insert BEFORE INSERT ON audit_chain_head
BEGIN
  SELECT RAISE(ABORT, 'audit_chain_head is append-only: single seeded row');
END;
/* [jooq ignore stop] */
