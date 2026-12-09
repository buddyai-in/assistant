-- INTERIM (XQ-P1-01): PostgreSQL twin of the placeholder in core-audit, until the module ships its own
-- postgresql V1 (CP-P1-25). Delete this file when that lands; Flyway fails on a duplicate V1.
CREATE TABLE audit_events (
  event_id VARCHAR(26) NOT NULL PRIMARY KEY
);
