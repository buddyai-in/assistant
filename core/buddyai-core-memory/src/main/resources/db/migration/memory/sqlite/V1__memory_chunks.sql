-- Memory module V1 (SQLite): memory_chunks and its text and vector companions (ADR-004, ADR-006).
-- Instants are BIGINT epoch millis UTC. Ids are ULIDs (26 chars). Key columns use VARCHAR(n): jOOQ's DDL
-- parser maps TEXT to CLOB and a CLOB cannot be a primary key.
-- NEVER_LOG content is never stored (ADR-002), so privacy_class has no NEVER_LOG value.

CREATE TABLE memory_chunks (
  id               VARCHAR(26) NOT NULL PRIMARY KEY,
  subject_id       VARCHAR(128)      NOT NULL,
  source           TEXT        NOT NULL,
  origin_event_id  VARCHAR(26),
  content          TEXT        NOT NULL,
  search_text      TEXT        NOT NULL,
  trust_level      TEXT        NOT NULL CHECK (trust_level IN ('UNTRUSTED_EXTERNAL', 'VERIFIED_SYSTEM', 'TRUSTED_USER')),
  privacy_class    TEXT        NOT NULL CHECK (privacy_class IN ('CLOUD_OK', 'LOCAL_ONLY')),
  visibility_scope TEXT        NOT NULL DEFAULT 'OWNER' CHECK (visibility_scope IN ('OWNER', 'HOUSEHOLD', 'EXTERNAL')),
  model_id         TEXT,
  observed_at      BIGINT      NOT NULL,
  created_at       BIGINT      NOT NULL
);

CREATE INDEX idx_memory_chunks_subject ON memory_chunks (subject_id);
CREATE INDEX idx_memory_chunks_origin_event ON memory_chunks (origin_event_id);

/* [jooq ignore start] */
-- Full-text companion (CP-P1-09 fills it). Tokens are produced in Java (ADR-006 section 6), so the
-- tokenizer only has to keep them whole: categories L, N, Co and the combining marks M.
CREATE VIRTUAL TABLE memory_chunks_fts USING fts5(
  search_text,
  chunk_id UNINDEXED,
  tokenize = "unicode61 remove_diacritics 0 categories 'L* N* Co M*'"
);

-- Vector companion (CP-P1-10 fills it). 384 dimensions: multilingual-e5-small (ADR-006 section 5).
CREATE VIRTUAL TABLE memory_chunk_vectors USING vec0(
  chunk_id text primary key,
  embedding float[384] distance_metric=cosine
);
/* [jooq ignore stop] */
