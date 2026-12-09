-- INTERIM (XQ-P1-01): PostgreSQL twin of the placeholder in core-memory, until the module ships its own
-- postgresql V1 (CP-P1-08). Delete this file when that lands; Flyway fails on a duplicate V1.
CREATE TABLE memory_chunks (
  id VARCHAR(26) NOT NULL PRIMARY KEY
);
