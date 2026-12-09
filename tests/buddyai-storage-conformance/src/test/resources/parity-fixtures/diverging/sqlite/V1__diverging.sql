-- Deliberately diverging fixture (XQ-P0-08): the PostgreSQL twin differs in schema, not in file name.
CREATE TABLE approvals (
  id          TEXT PRIMARY KEY,
  consumed_at INTEGER,
  note        TEXT
);
CREATE INDEX approvals_consumed_idx ON approvals (consumed_at);
