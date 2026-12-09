-- Deliberately diverging fixture (XQ-P0-08): consumed_at is TEXT, "note" is missing, index is missing.
CREATE TABLE approvals (
  id          CHAR(26) PRIMARY KEY,
  consumed_at TEXT
);
