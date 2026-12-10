-- Memory module V4 (PostgreSQL): approvals, the hash-bound single-use approval store (ADR-003, CP-P1-20).
-- Keep logically identical to ../sqlite/V4__approvals.sql (MigrationParityTest).

CREATE TABLE approvals (
  approval_id  VARCHAR(26) NOT NULL PRIMARY KEY,
  proposal_id  VARCHAR(26) NOT NULL,
  binding_json TEXT        NOT NULL,
  binding_hash VARCHAR(71) NOT NULL,
  state        VARCHAR(16) NOT NULL CHECK (state IN ('PENDING', 'GRANTED', 'CONSUMED', 'DENIED', 'EXPIRED', 'WITHDRAWN')),
  expires_at   BIGINT      NOT NULL,
  created_at   BIGINT      NOT NULL,
  decided_at   BIGINT,
  consumed_at  BIGINT,
  CHECK ((state = 'CONSUMED') = (consumed_at IS NOT NULL))
);

CREATE INDEX idx_approvals_state_expires ON approvals (state, expires_at);
CREATE INDEX idx_approvals_proposal ON approvals (proposal_id);

CREATE FUNCTION approvals_update_guard() RETURNS trigger AS $$
BEGIN
  IF NEW.approval_id IS DISTINCT FROM OLD.approval_id
     OR NEW.proposal_id IS DISTINCT FROM OLD.proposal_id
     OR NEW.binding_json IS DISTINCT FROM OLD.binding_json
     OR NEW.binding_hash IS DISTINCT FROM OLD.binding_hash
     OR NEW.expires_at IS DISTINCT FROM OLD.expires_at
     OR NEW.created_at IS DISTINCT FROM OLD.created_at
     OR OLD.state IN ('CONSUMED', 'DENIED', 'EXPIRED', 'WITHDRAWN')
     OR (OLD.state = 'PENDING' AND NEW.state NOT IN ('PENDING', 'GRANTED', 'DENIED', 'WITHDRAWN', 'EXPIRED'))
     OR (OLD.state = 'GRANTED' AND NEW.state NOT IN ('GRANTED', 'CONSUMED', 'EXPIRED', 'WITHDRAWN')) THEN
    RAISE EXCEPTION 'approvals: immutable binding or illegal state transition'
      USING ERRCODE = 'integrity_constraint_violation';
  END IF;
  RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER approvals_update_guard BEFORE UPDATE ON approvals
  FOR EACH ROW EXECUTE FUNCTION approvals_update_guard();
