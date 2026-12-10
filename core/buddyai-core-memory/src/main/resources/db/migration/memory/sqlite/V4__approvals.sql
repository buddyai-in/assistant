-- Memory module V4 (SQLite): approvals, the hash-bound single-use approval store (ADR-003, CP-P1-20).
-- Keep logically identical to ../postgresql/V4__approvals.sql (MigrationParityTest).
-- state is VARCHAR(16), not TEXT: jOOQ maps TEXT to CLOB and a CLOB cannot be indexed.
-- Instants are BIGINT epoch millis UTC; ids are ULIDs. binding_json is the canonical JSON the approver
-- signed and binding_hash its SHA-256 text form; neither is ever updated (requests are never mutated).
-- The store changes state only by conditional UPDATE; the triggers below make the database refuse the
-- same illegal moves if Java is bypassed.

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

/* [jooq ignore start] */
-- The tables are not STRICT, so a text value would sort above every integer: type-check on write.
-- INSERT OR REPLACE deletes the conflicting row without firing DELETE triggers, so reject any
-- existing key on INSERT too.
CREATE TRIGGER approvals_insert_guard BEFORE INSERT ON approvals
WHEN typeof(NEW.expires_at) <> 'integer'
  OR typeof(NEW.created_at) <> 'integer'
  OR (NEW.decided_at IS NOT NULL AND typeof(NEW.decided_at) <> 'integer')
  OR (NEW.consumed_at IS NOT NULL AND typeof(NEW.consumed_at) <> 'integer')
  OR EXISTS (SELECT 1 FROM approvals WHERE approval_id = NEW.approval_id)
BEGIN
  SELECT RAISE(ABORT, 'approvals: bad type or duplicate approval_id');
END;

CREATE TRIGGER approvals_update_guard BEFORE UPDATE ON approvals
WHEN typeof(NEW.expires_at) <> 'integer'
  OR typeof(NEW.created_at) <> 'integer'
  OR (NEW.decided_at IS NOT NULL AND typeof(NEW.decided_at) <> 'integer')
  OR (NEW.consumed_at IS NOT NULL AND typeof(NEW.consumed_at) <> 'integer')
  OR NEW.approval_id IS NOT OLD.approval_id
  OR NEW.proposal_id IS NOT OLD.proposal_id
  OR NEW.binding_json IS NOT OLD.binding_json
  OR NEW.binding_hash IS NOT OLD.binding_hash
  OR NEW.expires_at IS NOT OLD.expires_at
  OR NEW.created_at IS NOT OLD.created_at
  OR OLD.state IN ('CONSUMED', 'DENIED', 'EXPIRED', 'WITHDRAWN')
  OR (OLD.state = 'PENDING' AND NEW.state NOT IN ('PENDING', 'GRANTED', 'DENIED', 'WITHDRAWN', 'EXPIRED'))
  OR (OLD.state = 'GRANTED' AND NEW.state NOT IN ('GRANTED', 'CONSUMED', 'EXPIRED', 'WITHDRAWN'))
BEGIN
  SELECT RAISE(ABORT, 'approvals: immutable binding or illegal state transition');
END;
/* [jooq ignore stop] */
