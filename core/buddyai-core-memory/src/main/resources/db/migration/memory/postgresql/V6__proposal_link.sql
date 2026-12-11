-- Memory module V6 (PostgreSQL): proposal link on versions + unique fact key (CP-P1-18; ADR-002 T2).
-- Keep logically identical to ../sqlite/V6__proposal_link.sql (MigrationParityTest).

ALTER TABLE fact_versions ADD COLUMN proposal_id CHAR(26) REFERENCES fact_proposals (id);
CREATE INDEX idx_fact_versions_proposal ON fact_versions (proposal_id);

-- Schema backstop for first-insert races: one fact per (subject, entity, predicate).
-- predicate is TEXT (a CLOB to the jOOQ DDL simulator, which cannot index it), so hide the index from codegen.
/* [jooq ignore start] */
CREATE UNIQUE INDEX uq_facts_key ON facts (subject_id, entity_id, predicate);
/* [jooq ignore stop] */

-- Predicate cap: 256 Unicode code points (length() counts characters). Keeps uq_facts_key within the btree row limit.
ALTER TABLE facts ADD CONSTRAINT facts_predicate_len CHECK (length(predicate) <= 256);
ALTER TABLE fact_proposals ADD CONSTRAINT fact_proposals_predicate_len CHECK (length(predicate) <= 256);
