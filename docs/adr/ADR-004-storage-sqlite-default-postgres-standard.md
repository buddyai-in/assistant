# ADR-004: Storage — SQLite default (lite), PostgreSQL for standard/full

- Status: Accepted
- Date: 2026-12-09
- Owner: architect
- Implements: dev-memory, dev-audit (P1), dev-qa (storage-conformance harness, P0)

## Context

The default install (`lite`) must run on a small home server or laptop with no database server. Larger installs (`standard`, `full`) want PostgreSQL for concurrency, backups and pgvector. Memory needs relational data, full-text search, vector search, an append-only audit chain with crypto-shredding, and short-lived state (approvals, idempotency keys). Every feature must behave identically on both engines (CLAUDE.md rule 7).

## Decision

### Engines per profile

| Profile | Engine | Text search | Vectors |
|---|---|---|---|
| `lite` (default) | SQLite 3 in WAL mode, file under `~/.buddyai/data/` | FTS5 | sqlite-vec (`vec0` virtual table), loaded as an extension |
| `standard`, `full` | PostgreSQL 17 | `tsvector` + GIN | pgvector (`vector` type, HNSW index) |

### Access layer

- **jOOQ** for all relational access; dialect chosen at runtime (`SQLDialect.SQLITE` / `POSTGRES`).
- **Flyway** migrations in per-dialect folders: `db/migration/sqlite/` and `db/migration/postgresql/`. Each version number exists in both folders (same `V<n>__<name>.sql`), enforced by a conformance test.
- Full-text and vector search are **not** expressed through jOOQ-generated tables; they sit behind two small interfaces in core-memory, each with a SQLite and a PostgreSQL implementation: `TextIndex` (index, delete, query → ranked ids) and `VectorIndex` (upsert, delete, knn → ranked ids).
- Hybrid retrieval uses **Reciprocal Rank Fusion** in Java (`score = Σ 1/(k + rank)`, k = 60) so ranking is engine-independent.

### Portable column types (both engines)

| Logical | SQLite | PostgreSQL |
|---|---|---|
| ID (ULID) | `TEXT` (26) | `CHAR(26)` |
| Instant | `INTEGER` epoch millis UTC | `BIGINT` epoch millis UTC |
| Canonical JSON | `TEXT` | `TEXT` (JSONB only in added PG-only indexes, never as source of truth) |
| Boolean | `INTEGER` 0/1 | `BOOLEAN` (jOOQ maps both) |
| Enum | `TEXT` with `CHECK` | `TEXT` with `CHECK` |
| Bytes (ciphertext, digests) | `BLOB` | `BYTEA` |

### Concurrency

- SQLite: one **single writer queue** — a dedicated thread owns the only read-write connection; all writes are submitted as units of work and executed serially in short transactions (`BEGIN IMMEDIATE`). Readers use a small pool of read-only connections. Pragmas: `journal_mode=WAL`, `synchronous=NORMAL` (FULL for audit commits), `foreign_keys=ON`, `busy_timeout=5000`.
- PostgreSQL: pooled connections (HikariCP), `READ COMMITTED`, conditional updates for single-use consumes. The writer queue abstraction exists but is a pass-through.
- Atomic single-use consume (ADR-003) is a conditional `UPDATE` checked by affected-row count on both engines.

### Memory tiers (tables; detailed schemas owned by dev-memory / dev-audit in P1)

| Tier | Tables | Notes |
|---|---|---|
| Audit | `audit_events` | Hash chain (`prev_hash`, `hash` over JCS of the record header + payload digest); per-record encrypted payload (AES-256-GCM, per-subject data key); crypto-shredding by destroying the data key; chain stays verifiable after shredding because hashes cover the ciphertext digest. |
| Episodic/semantic | `memory_chunks` + text index + vector index | Columns include `source`, `trust_level`, `visibility_scope`, `privacy_class`, `created_at`. |
| Knowledge graph | `entities`, `relations`, `facts`, `fact_versions`, `fact_proposals` | Write-gated per ADR-002; facts are versioned, never updated in place. |
| Working state | `working_state`, `approvals`, `standing_approvals`, `standing_approval_uses`, `idempotency_keys` | TTL column `expires_at`; a sweeper deletes expired rows (approvals move to EXPIRED first, then are archived to audit). |

### Storage-conformance suite

- Module `tests/buddyai-storage-conformance`. JUnit 6 (Jupiter) abstract test classes take a `StorageFixture` and run once per engine: SQLite (temp file, WAL, FTS5 and sqlite-vec loaded) and PostgreSQL (Testcontainers image `pgvector/pgvector:pg17`).
- Every storage feature in P1+ adds conformance tests; a feature is done only when both engines pass in CI.
- P0 delivers the harness plus smoke tests: migrations apply, FTS query returns a ranked match, vector KNN returns nearest neighbour, conditional update affects exactly 1 row under 2 concurrent attempts.

## Consequences

- Two migration folders double SQL authoring effort; the parity test catches drift.
- Epoch-millis instants and TEXT JSON lose some PostgreSQL ergonomics in exchange for identical behaviour.
- sqlite-vec must ship native binaries for linux/macos/windows on amd64/arm64; distribution owns packaging.
- Single writer limits SQLite write throughput; acceptable for a personal assistant.
- Lite → standard migration is a P1 deliverable of dev-audit and must preserve the audit chain.

## Alternatives considered

- **PostgreSQL only.** Rejected: too heavy for the default install.
- **H2 / embedded Derby.** Rejected: no mature FTS + vector story; not the design choice.
- **One shared migration folder with vendor-neutral SQL.** Rejected: FTS5/vec0 virtual tables and tsvector/GIN differ fundamentally.
- **Hibernate/JPA.** Rejected: hides SQL needed for conditional consumes and dialect-specific indexes.
- **Engine-native hybrid ranking.** Rejected: results would differ by engine.

## Choices made (owner review)

1. PostgreSQL major version **17**, pgvector ≥ 0.8, Testcontainers image `pgvector/pgvector:pg17`.
2. SQLite driver `org.xerial:sqlite-jdbc` (load-extension enabled only for the sqlite-vec library path shipped with the distribution).
3. jOOQ code generation runs against the **SQLite** migrations (no Docker needed for a normal build); PostgreSQL parity is proven by the conformance suite.
4. Instants stored as epoch millis on both engines; JSON stored as canonical TEXT.
5. RRF constant k = 60.
6. HikariCP for PostgreSQL pooling.
7. Audit payload cipher AES-256-GCM with per-subject data keys wrapped by a master key held by the secret broker (details in dev-audit's P1 design, reviewed by architect).
8. Exact library versions (jOOQ 3.20.x, Flyway 11.x, sqlite-jdbc 3.5x, sqlite-vec 0.1.x) are pinned by dev-foundation in `buddyai-bom` at P0 to the latest patch releases.
9. **Decided 2026-12-09 (owner):** test framework is JUnit 6 (Jupiter) in all modules, version managed only in `buddyai-bom` (`org.junit:junit-bom` import); Spring Boot's managed JUnit version must converge with it (enforcer `dependencyConvergence`).
