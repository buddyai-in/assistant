-- Memory module V5 (PostgreSQL): working_state, short-lived scratch values with a TTL (CP-P1-19).
-- Keep logically identical to ../sqlite/V5__working_state.sql (MigrationParityTest).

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

CREATE FUNCTION working_state_update_guard() RETURNS trigger AS $$
BEGIN
  IF NEW.subject_id IS DISTINCT FROM OLD.subject_id
     OR NEW.state_key IS DISTINCT FROM OLD.state_key
     OR (NEW.created_at IS DISTINCT FROM OLD.created_at
         AND NOT (OLD.expires_at <= NEW.updated_at
                  AND NEW.created_at = NEW.updated_at
                  AND NEW.updated_at >= OLD.updated_at)) THEN
    RAISE EXCEPTION 'working_state: immutable column changed'
      USING ERRCODE = 'integrity_constraint_violation';
  END IF;
  RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER working_state_update_guard BEFORE UPDATE ON working_state
  FOR EACH ROW EXECUTE FUNCTION working_state_update_guard();
