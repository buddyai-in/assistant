-- Memory module V1 (PostgreSQL): same logical schema as the SQLite migration (ADR-004, ADR-006).
-- The pgvector extension is created here; StorageRuntime only checks that it is available.
-- NEVER_LOG content is never stored (ADR-002), so privacy_class has no NEVER_LOG value.

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE memory_chunks (
  id               CHAR(26) NOT NULL PRIMARY KEY,
  subject_id       VARCHAR(128)   NOT NULL,
  source           TEXT     NOT NULL,
  origin_event_id  CHAR(26),
  content          TEXT     NOT NULL,
  search_text      TEXT     NOT NULL,
  trust_level      TEXT     NOT NULL CHECK (trust_level IN ('UNTRUSTED_EXTERNAL', 'VERIFIED_SYSTEM', 'TRUSTED_USER')),
  privacy_class    TEXT     NOT NULL CHECK (privacy_class IN ('CLOUD_OK', 'LOCAL_ONLY')),
  visibility_scope TEXT     NOT NULL DEFAULT 'OWNER' CHECK (visibility_scope IN ('OWNER', 'HOUSEHOLD', 'EXTERNAL')),
  model_id         TEXT,
  observed_at      BIGINT   NOT NULL,
  created_at       BIGINT   NOT NULL,
  -- Full-text companion (CP-P1-09 fills it from a Java-built literal, ADR-006 section 6).
  search_tsv       tsvector
);

CREATE INDEX idx_memory_chunks_subject ON memory_chunks (subject_id);
CREATE INDEX idx_memory_chunks_origin_event ON memory_chunks (origin_event_id);
CREATE INDEX idx_memory_chunks_search_tsv ON memory_chunks USING GIN (search_tsv);

-- Vector companion (CP-P1-10 fills it). 384 dimensions: multilingual-e5-small (ADR-006 section 5).
CREATE TABLE memory_chunk_vectors (
  chunk_id  CHAR(26)    NOT NULL PRIMARY KEY,
  embedding vector(384) NOT NULL
);

CREATE INDEX idx_memory_chunk_vectors_hnsw ON memory_chunk_vectors USING hnsw (embedding vector_cosine_ops);
