-- Conformance smoke schema (not the production schema). Portable types per ADR-004.
CREATE TABLE docs (
  id   TEXT PRIMARY KEY,
  body TEXT NOT NULL
);

CREATE VIRTUAL TABLE docs_fts USING fts5(body, content='docs', content_rowid='rowid');

CREATE TRIGGER docs_ai AFTER INSERT ON docs BEGIN
  INSERT INTO docs_fts(rowid, body) VALUES (new.rowid, new.body);
END;

CREATE VIRTUAL TABLE vec_items USING vec0(id TEXT PRIMARY KEY, embedding float[3]);

CREATE TABLE approvals (
  id          TEXT PRIMARY KEY,
  consumed_at INTEGER
);
