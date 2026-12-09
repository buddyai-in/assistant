-- Placeholder for CP-P1-02 (jOOQ codegen). Replaced by the real V1 migration of the audit module.
-- Key columns use VARCHAR(n), not TEXT: jOOQ DDL parsing maps TEXT to CLOB, and a CLOB cannot be a primary key.
CREATE TABLE audit_events (
  event_id VARCHAR(26) NOT NULL PRIMARY KEY
);
