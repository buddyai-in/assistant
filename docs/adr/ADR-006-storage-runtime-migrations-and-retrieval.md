# ADR-006: Storage runtime, migrations layout and retrieval rules

- Status: Accepted
- Date: 2026-12-09
- Owner: architect
- Implements: dev-foundation (CP-P1-02, 03), dev-memory (CP-P1-05..15), dev-audit (CP-P1-07), dev-qa (XQ-P1-01, 02)
- Resolves: core-platform-P1 NA-1, NA-4, NA-6, NA-10. Amends: ADR-001 (Amendment 4), ADR-004 (Amendment 2)

## Context

P1 builds memory and audit on ADR-004. Both need the same DataSource factory, writer queue and Flyway runner, but core-memory depends on core-audit and not the reverse. Both ship migrations, so a single `db/migration/<dialect>/V1__*.sql` path would collide. Retrieval also needs a visibility label, a fixed embedding model and dimension, and a text-search setup that gives the same results on FTS5 and PostgreSQL.

## Decision

### 1. New module `core/buddyai-core-storage` (NA-1)

- Package `in.buddyai.assistant.core.storage`. Internal dependencies: **common only**. External: jOOQ, Flyway, sqlite-jdbc, PostgreSQL JDBC, HikariCP (versions from `buddyai-bom`).
- Contents, and nothing else: `StorageProfile`, the DataSource factory, `SqliteVecLocator` (moved from tests to main), `WriterQueue` + `UnitOfWork` / `Tx` handle, `LockdownSwitch`, `FlywayRunner`, `SnapshotBackup` (ADR-008).
- May be used by: core-audit, core-memory, core-app, tests/*. No other module (core-security, orchestrator and the rest go through the memory and audit APIs). ADR-001 Amendment 4 records the table rows.
- A package inside core-audit was rejected: memory would then take storage plumbing from audit, and audit would own code unrelated to the chain.

### 2. One database per install

- `lite`: one SQLite file, `~/.buddyai/data/buddyai.db`. `standard`/`full`: one PostgreSQL database, schema `public`.
- **Audit does not get its own SQLite file.** An audited memory change and its audit record commit in the **same transaction** on both engines (`AuditLog.append(Tx, …)`, ADR-007). This removes the crash window between "memory changed" and "audit written" without an outbox. On SQLite the writer connection sets `PRAGMA synchronous=FULL` before `BEGIN IMMEDIATE` for any unit that contains an audit append, and `NORMAL` otherwise.
- SQLite pragmas on every connection: `journal_mode=WAL`, `foreign_keys=ON`, `busy_timeout=5000`, **`secure_delete=ON`** (ADR-008). PostgreSQL keeps `synchronous_commit=on`.
- `LockdownSwitch` is shared by the single writer queue (SQLite) and the pass-through queue (PostgreSQL). When it is set, every unit of work throws `StorageLockedDownException`; reads still work (ADR-007 §5).

### 3. Migrations layout

- Locations: `classpath:db/migration/<module>/<dialect>/`, `<module>` ∈ {`audit`, `memory`}, `<dialect>` ∈ {`sqlite`, `postgresql`}.
- One Flyway history table per module: `flyway_history_audit`, `flyway_history_memory`. Version numbers are independent per module. Run order: audit, then memory.
- Each module creates and alters only the tables it owns. No foreign keys across modules.

| Module | Tables |
|---|---|
| audit | `audit_events`, `audit_chain_head`, `audit_anchors`, `subject_keys` |
| memory | `memory_chunks` and its FTS5 / vec0 / tsvector companions, `entities`, `relations`, `facts`, `fact_versions`, `fact_proposals`, `working_state`, `approvals`, `standing_approvals`, `standing_approval_uses`, `idempotency_keys`, `forget_requests` |

- jOOQ codegen runs per module against that module's SQLite migrations only (no Docker; ADR-004 choice 3). Generated package `in.buddyai.assistant.core.<module>.db`.
- `MigrationParityTest` runs per module folder. The P0 smoke migrations move to a test fixture location (XQ-P1-01).

### 4. Visibility scope (NA-4) — no contracts change

- Enum `VisibilityScope { OWNER, HOUSEHOLD, EXTERNAL }` in **core-memory** (`in.buddyai.assistant.core.memory`), not in contracts. Only core code reads or writes it; nothing outside core needs it. If a surface or connector ever does, it moves to contracts by ADR.
- A chunk's scope is the **widest audience** allowed to see it. Order `OWNER < HOUSEHOLD < EXTERNAL`. A chunk is visible to a caller with audience `a` iff `chunk.scope >= a`. So `OWNER` sees everything, and `EXTERNAL` (third-party-facing contexts such as a call brief or a reply) sees only `EXTERNAL` chunks. Default for new chunks: `OWNER`.
- `HOUSEHOLD` has no producer until multi-user is decided (ADR-002 choice 4). It is in V1 only so the SQLite `CHECK` constraint does not need a table rebuild later.
- Retrieval takes `RetrievalScope(VisibilityScope audience, PrivacyClass maxPrivacy)`. Both filters run **inside** both arms' queries, before ranking and limit. `NEVER_LOG` content is never stored as a chunk.
- Derivation of the audience from the ingress surface or outbound target is core-orchestrator's job (P3). In P1 the caller passes it explicitly.

### 5. Embedding model (NA-6)

| Item | Value |
|---|---|
| Model | `intfloat/multilingual-e5-small` (multilingual, so it covers Hindi/Devanagari), ONNX export, **fp32** (not int8: the golden test needs the same output on 4 runners) |
| Dimension | **384**, fixed in both dialects' V1 migrations. A model with another dimension needs a new migration and an ADR amendment. |
| License | MIT (model); onnxruntime (`com.microsoft.onnxruntime:onnxruntime`) MIT; tokenizer `ai.djl.huggingface:tokenizers` Apache-2.0 |
| Input | `"passage: "` prefix when indexing, `"query: "` prefix for queries; mean pooling; L2-normalised; cosine distance |
| Distribution | Not in any Maven artifact. `scripts/fetch-model.{sh,ps1}` downloads the ONNX file and `tokenizer.json` and checks a pinned sha256 for each, like sqlite-vec. The loader checks the hash again at load and fails closed (CP-P1-13). CI caches by hash. |
| Footprint | about 470 MB on disk and about 0.5–1 GB RAM while embedding (owner to confirm, see below) |

`memory_chunks.model_id` records the model; a model change re-embeds (CP-P1-15). If the DJL tokenizer has no native build for one of the 4 CI runners, dev-foundation reports it in CP-P1-03 before any fallback is chosen.

### 6. Text search and ranking parity (NA-10)

- **Tokenisation happens in Java**, the same way for both engines: NFKC, then `toLowerCase(Locale.ROOT)`, then tokens = maximal runs of code points in Unicode categories L, M, N, Co. No stemming, no diacritic removal, no stop words. (Removing diacritics would break Devanagari vowel signs.)
- SQLite: FTS5 over a `search_text` column holding the Java tokens joined by spaces, `tokenize = "unicode61 remove_diacritics 0 categories 'L* N* Co M*'"` (the `M*` keeps combining marks inside tokens). Query: the Java tokens as quoted phrases joined by `OR`.
- PostgreSQL: the `tsvector` is built **from a literal** produced in Java (`'tok':1,4 'tok2':2`), cast with `::tsvector`, so PostgreSQL's parser never re-splits tokens. Query: a `tsquery` literal `'t1' | 't2'`. GIN index. The database is UTF-8.
- Each arm orders by its score, then by id. Fusion is RRF in Java (ADR-004).
- **Conformance asserts:** identical result **sets** for every query (fixtures include Devanagari, accented Latin and hyphenated words); identical **order** only on the unambiguous fixture, where documents have equal length and each query's matches have strictly different counts of distinct matched tokens. BM25 and `ts_rank` order is not compared anywhere else. Vector arm: identical top-k ids on the seeded set with `hnsw.ef_search ≥ 4k`.
- ADR-004's "ranking is engine-independent" now means **fusion** is engine-independent. Per-arm order may differ beyond the cases above.

## Consequences

- One more core module. CLAUDE.md's dependency summary ("core-audit -> contracts", "core-memory -> contracts, audit") needs core-storage added. The owner edits CLAUDE.md; ADR-001 Amendment 4 is authoritative until then.
- Audited writes on SQLite pay `synchronous=FULL`. That is fine at personal-assistant write rates.
- On PostgreSQL every audited write serialises on `audit_chain_head`. Accepted for the same reason.
- No accent-insensitive or stemmed search in P1. "cafe" does not match "café".
- The model download adds about 470 MB to install and CI cache.

## P2+ follow-ups

- P3 (dev-orchestrator): derive `VisibilityScope` audience per ingress/outbound path.
- P3 (tl-core-platform): ADR-004 condition (c) is unchanged. core-app drives `FlywayRunner` explicitly and never uses Boot auto-configuration.
- Later, if needed: accent folding per script, or a stemmed second index. Both need an ADR amendment.

## Owner to confirm (P1 proceeds on this default)

1. The local embedding model is `multilingual-e5-small`, which understands Hindi and English. It needs about 470 MB of disk and up to about 1 GB of RAM on the home server.
