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

## Amendment 1 (2026-12-09)

Recorded after the team-lead review of CP-P0-02 (merged). Versions below are the ones actually pinned in `bom/pom.xml`; choice 8's version lines are superseded by this table.

| Item | ADR said | Actual | Risk | Ruling |
|---|---|---|---|---|
| jOOQ | 3.20.x | 3.21.10 | Low | Accepted. |
| Flyway (`flyway-core` + database modules) | 11.x | 13.13.0 | Medium | Accepted for P0 after XQ-P0-03 (conditions (a), (b) proven); condition (c) is a P3 check, see "Result". |
| sqlite-jdbc | 3.5x | 3.55.0.0 | Low | Accepted. |
| PostgreSQL JDBC | — | 42.7.15 | Low | Accepted. |
| HikariCP | — | 7.1.0 | Low | Accepted. |
| JUnit (choice 9) | JUnit 6 | 6.1.3 | Low | Accepted. |
| Testcontainers | — | 2.0.5 | Low | Accepted. |

**Flyway 13 condition.** Spring Boot 4.2 expects Flyway 12.11 and Flyway 13's SQLite support is unverified. XQ-P0-03 (in progress) must prove, on Flyway 13.13.0: (a) the `db/migration/sqlite/` and `db/migration/postgresql/` migrations apply on both engines; (b) the SQLite smoke tests (WAL, FTS5, sqlite-vec) pass after migration; (c) core-app's Boot 4.2 Flyway auto-configuration starts against 13.13.0 (or core-app drives Flyway explicitly and that path is tested). Per the ADR-001 Amendment 1 rule, the version comes from `buddyai-bom` for the whole reactor.

**Fallback.** If any of (a)–(c) fails, `buddyai-bom` pins Flyway to the Boot-managed line (12.11.x, latest patch) for the whole reactor, and this amendment is updated with the result. No module may override the Flyway version locally. P0 gate item 6 is not signed off until XQ-P0-03 records which line is in use.

**Result (recorded by the architect at the P0 gate, 2026-12-09).** XQ-P0-03 passed on Flyway 13.13.0 from `buddyai-bom`: (a) `db/migration/sqlite/` and `db/migration/postgresql/` apply on SQLite and on PostgreSQL 17 + pgvector (`migrationApplies` on both engines, `MigrationParityTest` 3/3); (b) the SQLite smoke tests pass after migration (WAL + sqlite-vec loaded, FTS5 ranked match, vector KNN, single-use conditional UPDATE). Evidence: `tests/buddyai-storage-conformance`, 16 tests, 0 failures, 0 skipped, re-run by the architect with `mvn -B verify` on JDK 25 (macOS arm64, Docker available). **The line in use is Flyway 13.13.0; the 12.11.x fallback was not taken.**

Condition (c), core-app's Boot 4.2 Flyway auto-configuration against 13.13.0, cannot be tested in P0 because `buddyai-core-app` is a skeleton with no Boot context. It is carried as a **P3 check** (first phase in which core-app gets a Boot context with a datasource): a core-app context test must start with Flyway auto-configuration (or with core-app driving Flyway explicitly, and that path tested) on both SQLite and PostgreSQL. If it fails, the fallback above applies (12.11.x in `buddyai-bom` for the whole reactor, the conformance suite re-run, and this amendment updated). Until then no module may depend on Boot's Flyway auto-configuration. P1 memory/audit migrations run on 13.13.0 through the conformance harness, which drives Flyway directly.

## Amendment 2 (2026-12-09)

Recorded with ADR-006, ADR-007 and ADR-008 (core-platform-P1 NA-1..10).

- **One database per install.** SQLite `~/.buddyai/data/buddyai.db` holds memory and audit together, so an audited change and its audit record commit in one transaction. `synchronous=FULL` applies to every unit that contains an audit append. `secure_delete=ON` is set on every connection. Migrations live in `db/migration/<module>/<dialect>/` with one Flyway history table per module (ADR-006 §2–3).
- **Ranking.** "Hybrid retrieval … ranking is engine-independent" now means RRF fusion is engine-independent. The text arm is tokenised in Java with no stemming, and conformance asserts identical result sets, plus identical order only on unambiguous fixtures (ADR-006 §6).
- **Choice 7** (audit cipher) is detailed in ADR-007 §1–2. The P1 KEK provider is test-only, and the broker-backed provider comes in P2.
- **Memory tiers table, Audit row.** The header carries `keyId`, not a subject id (ADR-007 §1). Crypto-shredding and the backup window are defined in ADR-008.
- **Working-state row.** "approvals move to EXPIRED first, then are archived to audit" is done in one unit of work: the EXPIRED transition, the `approval.expired` audit append and the row delete commit together.
