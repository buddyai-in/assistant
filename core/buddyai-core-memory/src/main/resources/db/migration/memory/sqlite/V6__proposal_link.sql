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
