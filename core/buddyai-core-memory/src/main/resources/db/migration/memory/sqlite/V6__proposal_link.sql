-- Memory module V6 (SQLite): proposal link on versions + unique fact key (CP-P1-18; ADR-002 T2).
-- Keep logically identical to ../postgresql/V6__proposal_link.sql (MigrationParityTest).
-- proposal_id is a VARCHAR, so no typeof() trigger is needed. fact_versions triggers (append-only,
-- no INSERT OR REPLACE) are unchanged; ADD COLUMN does not fire them.

ALTER TABLE fact_versions ADD COLUMN proposal_id VARCHAR(26) REFERENCES fact_proposals (id);
CREATE INDEX idx_fact_versions_proposal ON fact_versions (proposal_id);

-- Schema backstop for first-insert races: one fact per (subject, entity, predicate).
-- predicate is TEXT (a CLOB to the jOOQ DDL simulator, which cannot index it), so hide the index from codegen.
/* [jooq ignore start] */
CREATE UNIQUE INDEX uq_facts_key ON facts (subject_id, entity_id, predicate);
/* [jooq ignore stop] */

-- Predicate cap: 256 Unicode code points (SQLite length() counts characters). SQLite cannot ADD CONSTRAINT CHECK,
-- so triggers enforce it. The PostgreSQL twin uses CHECK constraints.
/* [jooq ignore start] */
CREATE TRIGGER facts_predicate_len_insert BEFORE INSERT ON facts
WHEN length(NEW.predicate) > 256
BEGIN
  SELECT RAISE(ABORT, 'facts: predicate longer than 256 code points');
END;

CREATE TRIGGER facts_predicate_len_update BEFORE UPDATE OF predicate ON facts
WHEN length(NEW.predicate) > 256
BEGIN
  SELECT RAISE(ABORT, 'facts: predicate longer than 256 code points');
END;

CREATE TRIGGER fact_proposals_predicate_len_insert BEFORE INSERT ON fact_proposals
WHEN length(NEW.predicate) > 256
BEGIN
  SELECT RAISE(ABORT, 'fact_proposals: predicate longer than 256 code points');
END;

CREATE TRIGGER fact_proposals_predicate_len_update BEFORE UPDATE OF predicate ON fact_proposals
WHEN length(NEW.predicate) > 256
BEGIN
  SELECT RAISE(ABORT, 'fact_proposals: predicate longer than 256 code points');
END;
/* [jooq ignore stop] */
