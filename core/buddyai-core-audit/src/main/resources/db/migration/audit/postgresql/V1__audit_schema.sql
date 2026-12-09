-- Audit module schema V1 (ADR-006 section 3, ADR-007, audit-spec). PostgreSQL dialect.
-- Keep logically identical to ../sqlite/V1__audit_schema.sql (AuditMigrationParityTest).

CREATE TABLE audit_events (
  seq            BIGINT       NOT NULL PRIMARY KEY CHECK (seq >= 1),
  event_id       VARCHAR(26)  NOT NULL UNIQUE,
  event_type     TEXT         NOT NULL,
  recorded_at    BIGINT       NOT NULL,
  observed_at    BIGINT       NOT NULL,
  key_id         VARCHAR(26)  NOT NULL,
  payload        BYTEA        NOT NULL,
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
  statement     BYTEA       NOT NULL,
  signature     BYTEA       NOT NULL
);

CREATE TABLE subject_keys (
  key_id      VARCHAR(26) NOT NULL PRIMARY KEY,
  subject_id  VARCHAR(26) NOT NULL,
  kek_id      VARCHAR(64) NOT NULL,
  wrapped_dek BYTEA       NOT NULL,
  created_at  BIGINT      NOT NULL
);

CREATE INDEX subject_keys_subject_idx ON subject_keys (subject_id);

INSERT INTO audit_chain_head (id, seq, hash)
VALUES (1, 0, 'sha256:0000000000000000000000000000000000000000000000000000000000000000');

-- Append-only: the database rejects changes to history even if Java is bypassed.
CREATE FUNCTION audit_reject_mutation() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = 'integrity_constraint_violation';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER audit_events_no_update BEFORE UPDATE ON audit_events
  FOR EACH ROW EXECUTE FUNCTION audit_reject_mutation();
CREATE TRIGGER audit_events_no_delete BEFORE DELETE ON audit_events
  FOR EACH ROW EXECUTE FUNCTION audit_reject_mutation();
CREATE TRIGGER audit_events_no_truncate BEFORE TRUNCATE ON audit_events
  FOR EACH STATEMENT EXECUTE FUNCTION audit_reject_mutation();

CREATE TRIGGER audit_anchors_no_update BEFORE UPDATE ON audit_anchors
  FOR EACH ROW EXECUTE FUNCTION audit_reject_mutation();
CREATE TRIGGER audit_anchors_no_delete BEFORE DELETE ON audit_anchors
  FOR EACH ROW EXECUTE FUNCTION audit_reject_mutation();
CREATE TRIGGER audit_anchors_no_truncate BEFORE TRUNCATE ON audit_anchors
  FOR EACH STATEMENT EXECUTE FUNCTION audit_reject_mutation();

-- The chain head is one row that only moves forward.
CREATE FUNCTION audit_chain_head_forward_only() RETURNS trigger AS $$
BEGIN
  IF NEW.seq <= OLD.seq OR NEW.id <> OLD.id THEN
    RAISE EXCEPTION 'audit_chain_head is append-only: seq must increase'
      USING ERRCODE = 'integrity_constraint_violation';
  END IF;
  RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER audit_chain_head_forward_only BEFORE UPDATE ON audit_chain_head
  FOR EACH ROW EXECUTE FUNCTION audit_chain_head_forward_only();
CREATE TRIGGER audit_chain_head_no_delete BEFORE DELETE ON audit_chain_head
  FOR EACH ROW EXECUTE FUNCTION audit_reject_mutation();
CREATE TRIGGER audit_chain_head_no_truncate BEFORE TRUNCATE ON audit_chain_head
  FOR EACH STATEMENT EXECUTE FUNCTION audit_reject_mutation();
