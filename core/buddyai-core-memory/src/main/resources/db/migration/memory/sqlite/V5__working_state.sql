-- Memory module V5 (SQLite): working_state, short-lived scratch values with a TTL (CP-P1-19).
-- Keep logically identical to ../postgresql/V5__working_state.sql (MigrationParityTest).
-- Instants are BIGINT epoch millis UTC, stamped by the server clock, never by a caller.
-- expires_at is exclusive: a row is live only while now < expires_at. Reads hide expired rows even
-- before the sweeper deletes them. value_json is canonical JSON (RFC 8785); value_hash its SHA-256.

CREATE TABLE working_state (
  subject_id VARCHAR(128) NOT NULL,
  state_key  VARCHAR(128) NOT NULL,
  value_json TEXT         NOT NULL CHECK (length(value_json) <= 65536),
  value_hash VARCHAR(71)  NOT NULL,
  expires_at BIGINT       NOT NULL,
  created_at BIGINT       NOT NULL,
  updated_at BIGINT       NOT NULL,
  PRIMARY KEY (subject_id, state_key)
);

CREATE INDEX idx_working_state_expires ON working_state (expires_at);

/* [jooq ignore start] */
-- The tables are not STRICT, so a text value would sort above every integer: type-check on write.
-- INSERT OR REPLACE deletes the conflicting row without firing DELETE triggers, so reject any
-- existing key on INSERT too (overwriting is an UPDATE).
CREATE TRIGGER working_state_insert_guard BEFORE INSERT ON working_state
WHEN typeof(NEW.expires_at) <> 'integer'
  OR typeof(NEW.created_at) <> 'integer'
  OR typeof(NEW.updated_at) <> 'integer'
  OR EXISTS (SELECT 1 FROM working_state WHERE subject_id = NEW.subject_id AND state_key = NEW.state_key)
BEGIN
  SELECT RAISE(ABORT, 'working_state: bad type or duplicate key');
END;

-- created_at may change only on a revival of an expired row, which stamps both created_at and
-- updated_at with the same now (>= expiry, never before the old updated_at).
CREATE TRIGGER working_state_update_guard BEFORE UPDATE ON working_state
WHEN typeof(NEW.expires_at) <> 'integer'
  OR typeof(NEW.created_at) <> 'integer'
  OR typeof(NEW.updated_at) <> 'integer'
  OR NEW.subject_id IS NOT OLD.subject_id
  OR NEW.state_key IS NOT OLD.state_key
  OR (NEW.created_at IS NOT OLD.created_at
      AND NOT (OLD.expires_at <= NEW.updated_at
               AND NEW.created_at = NEW.updated_at
               AND NEW.updated_at >= OLD.updated_at))
BEGIN
  SELECT RAISE(ABORT, 'working_state: bad type or immutable column changed');
END;
/* [jooq ignore stop] */
