-- Conformance smoke schema (not the production schema). Portable types per ADR-004.
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE docs (
  id   CHAR(26) PRIMARY KEY,
  body TEXT NOT NULL,
  tsv  tsvector GENERATED ALWAYS AS (to_tsvector('simple', body)) STORED
);
CREATE INDEX docs_tsv_idx ON docs USING GIN (tsv);

CREATE TABLE vec_items (
  id        CHAR(26) PRIMARY KEY,
  embedding vector(3) NOT NULL
);
CREATE INDEX vec_items_hnsw ON vec_items USING hnsw (embedding vector_l2_ops);

CREATE TABLE approvals (
  id          CHAR(26) PRIMARY KEY,
  consumed_at BIGINT
);
