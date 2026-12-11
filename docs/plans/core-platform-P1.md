# Core Platform: P1 plan (Memory & audit)

- Author: tl-core-platform, 2026-12-09
- Phase gate (TEAM.md): chain verify, write-gating, storage conformance on SQLite + PostgreSQL
- Inputs: CLAUDE.md, TEAM.md, ADR-001..008 (incl. amendments), contracts-spec (§2, §7, §8 ruling 12), gate-P0.md (C1, C2, carry-overs)
- Engineers: dev-foundation, dev-memory, dev-audit; dev-qa for conformance and red-team work (XQ-P1-NN)
- Rules for every task: test first; the acceptance test runs in `mvn -B verify` on CI. Any storage task passes on **both** engines through `tests/buddyai-storage-conformance` (SQLite file in WAL mode with FTS5 and sqlite-vec; PostgreSQL 17 `pgvector/pgvector:pg17`). Time comes from an injected `Clock`/`InstantSource`. Audit and dedup use `observedAt`, never `occurredAt` (contracts-spec ruling 12). No stdout. No secrets in env, config or logs.

## Needs architect: all resolved (architect, 2026-12-09)

| # | Question | Ruling | Record |
|---|---|---|---|
| NA-1 | Shared storage runtime, migrations layout, separate audit file? | New module `core/buddyai-core-storage` (common only), used by core-audit, core-memory, core-app and tests. **One database**: audit is not a separate SQLite file, and audited writes commit in the same transaction as the change. Migrations in `db/migration/<module>/<dialect>/`, history table `flyway_history_<module>`, audit runs before memory, each module owns a fixed list of tables, no cross-module FKs. | ADR-006 §1–3, ADR-001 Am. 4, ADR-004 Am. 2 |
| NA-2 | Audit crypto | Subject = `owner`, `system` or a person entity; one subject per record. Header carries `keyId`, never a subject id. `KeyEncryptionKeyProvider` SPI in core-audit (provider does wrap/unwrap). **P1: test provider only**, no production KEK. GCM AAD = JCS `{eventId,eventType,keyId,seq,v}`. `NEVER_LOG` fields become a DEK-keyed HMAC plus marker. | ADR-007 §1–2 |
| NA-3 | Crypto-shredding vs backups and plaintext | Wrapped DEKs stay in the one DB. Forget = memory hard delete (vectors zeroed first) + DEK destroy + physical erasure. Backup retention 7 days = documented erasure window. Restore to latest only. *Owner to confirm.* | ADR-008 §1–2 |
| NA-4 | `visibility_scope` | `VisibilityScope { OWNER, HOUSEHOLD, EXTERNAL }` in **core-memory** (no contracts change). A chunk is visible iff `chunk.scope >= audience`. Default `OWNER`. Pre-filter by scope and max privacy in both arms. Audience is passed explicitly in P1 and derived by the orchestrator in P3. | ADR-006 §4, contracts-spec §12 ruling 14 |
| NA-5 | Cross-module audit API | `AuditLog.append(Tx, AuditEntry)` / `append(AuditEntry)` in core-audit `api`. `AuditEventType` enum with string codes, stored as TEXT with no CHECK. **No contracts change.** Broker events go over broker IPC to a core-app adapter in P2. | ADR-007 §3, contracts-spec §12 ruling 14 |
| NA-6 | Embedding model | `intfloat/multilingual-e5-small`, fp32 ONNX, **384-dim**, MIT; onnxruntime (MIT) + DJL tokenizers (Apache-2.0); fetched by script with a sha256 pin and not in any Maven artifact; `passage:`/`query:` prefixes. *Owner to confirm (about 470 MB disk, up to about 1 GB RAM).* | ADR-006 §5 |
| NA-7 | Anchors | Ed25519 (JDK). `AnchorSigner` and `AnchorSink` SPIs. Anchor after 100 appends or 10 min, plus at shutdown. P1: test signer + `DirectoryAnchorSink` (separate disk). P2: broker-held key. P4: device-agent sink. *Owner to confirm what the second device is.* | ADR-007 §4 |
| NA-8 | Lockdown | `LockdownSwitch` refuses all memory and audit writes; reads work. Incidents go to `integrity/incidents.jsonl` outside the DB. Boot = blocking tail verify from the latest anchor, plus a background full verify (at boot and every 24 h). Exit only by owner `TRUSTED_USER` acknowledgment after a clean full verify; no exit for unrecoverable tamper in P1. P2 policy denies TIER_1/2. | ADR-007 §5 |
| NA-9 | Litestream scope | Linux and macOS in P1; core-app supervises it in P3. Windows: `VACUUM INTO` snapshots (new CP-P1-42). PostgreSQL backup out of scope in P1. *Owner to confirm.* | ADR-008 §3 |
| NA-10 | Ranking parity | Tokenise in Java (NFKC, root lowercase, L/M/N/Co runs; no stemming, no diacritic stripping). FTS5 `unicode61 remove_diacritics 0 categories 'L* N* Co M*'`. PG `tsvector`/`tsquery` built from Java literals (parser bypassed). Identical **sets** always; identical order only on the unambiguous fixture. | ADR-006 §6, ADR-004 Am. 2 |

### Owner to confirm (P1 proceeds on these defaults)

1. **NA-3:** forgotten data may remain in backups for up to 7 days before it is gone everywhere.
2. **NA-6:** the local embedding model is `multilingual-e5-small` (Hindi and English). It needs about 470 MB of disk and up to about 1 GB of RAM.
3. **NA-7:** the "second device" holding audit anchors is your laptop or desktop running the device agent (from P4). Until then, a folder on another disk.
4. **NA-9:** Windows installs get a daily snapshot backup instead of continuous Litestream replication, and PostgreSQL installs handle their own backups in P1.
5. **ADR-001 Am. 4:** CLAUDE.md's dependency summary needs `core-storage` added (an owner edit).

Coordination (no ADR needed): CP-P1-20/21 create the `approvals` and `standing_approvals` stores that dev-approvals uses in P2. tl-security reviews the store API before CP-P1-20 merges.

## Plan

### Foundation support and P0 carry-overs

| ID | Task | Owner | Depends on | Acceptance test | Status |
|---|---|---|---|---|---|
| CP-P1-01 | Gate-P0 C2: declare `buddyai-bom` as a `pom`-type dependency of `tests/buddyai-architecture-tests`. Carry-over P1-1: remove the stale V1 TODO in `JcsGoldenTest`. **Must merge before any other P1 PR.** | dev-foundation | none | `mvn -B verify -pl tests/buddyai-architecture-tests -am` green. `VersionAlignmentTest` and invoker ITs 10/10 pass. `grep TODO JcsGoldenTest.java` is empty. | Done |
| CP-P1-02 | New module `core/buddyai-core-storage` (ADR-006 §1, ADR-001 Am. 4). Storage libraries (jOOQ, Flyway 13.13.0, sqlite-jdbc, pg JDBC, HikariCP) as compile deps of core-storage; jOOQ in core-audit and core-memory. jOOQ codegen per module against that module's **SQLite** migrations, no Docker (ADR-004 choice 3). Enforcer (core-storage allowed only for audit, memory, app, tests; must-fail IT fixture) and ArchUnit rules updated. | dev-foundation | CP-P1-01, NA-1 | `mvn -B verify -pl core/buddyai-core-memory -am` generates jOOQ classes from a placeholder migration with Docker stopped. `VersionAlignmentTest` and enforcer ITs green. | Done |
| CP-P1-03 | BOM: onnxruntime (MIT) and `ai.djl.huggingface:tokenizers` (Apache-2.0). License check (no GPL). Native-load smoke test. `scripts/fetch-model.{sh,ps1}` for `multilingual-e5-small` fp32 ONNX + `tokenizer.json`, sha256-pinned (ADR-006 §5). Report any runner without a native tokenizer build. | dev-foundation | CP-P1-01, NA-6 | `OnnxRuntimeLoadTest` (creates an env, runs a 1-op model) green on the 4 CI runners. The enforcer license rule rejects a GPL fixture. | Done |
| CP-P1-04 | `scripts/fetch-litestream.sh` with a pinned sha256 per OS/arch (Linux, macOS only; no Windows build, ADR-008 §3), following the sqlite-vec pattern. Record the pinned Litestream version in ADR-008. | dev-foundation | CP-P1-01, NA-9 | `LitestreamLocatorTest`: right binary per OS/arch; a wrong hash fails closed. Runs on CI Linux and macOS. | Done |
| CP-P1-41 | Carry-over P1-3: spot-check that every invariant row in contracts-spec §2–9 has a named test. Report gaps to the architect. | tl-core-platform | none | Checklist appended to `gate-P1-report.md`. Missing tests are filed as tasks, and each new test is red before it is fixed. | Done |

Note on CP-P1-03 (dev-foundation, 2026-12-10): the DJL tokenizers 0.41.0 jar bundles natives for linux x86_64/aarch64, macOS aarch64 and Windows x86_64 only. **There is no darwin-x86_64 (Intel Mac) native**, so Intel Macs are unsupported for embeddings unless a fallback is chosen. Tests run with `ai.djl.offline=true` and `ENGINE_CACHE_DIR=target/djl` (core-memory surefire). **CP-P1-13 must set the same offline flag at runtime, with the engine cache under `~/.buddyai`**, so the app never downloads natives or writes to `~/.djl.ai`.

### Storage runtime (shared by memory and audit)

| ID | Task | Owner | Depends on | Acceptance test | Status |
|---|---|---|---|---|---|
| CP-P1-05 | In core-storage: `StorageProfile` and DataSource factory, one database (`~/.buddyai/data/buddyai.db` / one PG database; ADR-006 §2). SQLite: WAL, `synchronous=NORMAL`, `foreign_keys=ON`, `busy_timeout=5000`, `secure_delete=ON`, a small pool of read-only connections, sqlite-vec loaded only from the distribution path (move `SqliteVecLocator` from tests to main). PG: HikariCP, `READ COMMITTED`. | dev-memory | CP-P1-02 | Conformance `StorageRuntimeConformanceTest` (both engines): pragmas (incl. `secure_delete`) read back as expected; a write on a read connection throws; `vec_version()` / `vector` extension available. | Done |
| CP-P1-06 | `WriterQueue`. SQLite: one thread owns the only RW connection and runs units of work in `BEGIN IMMEDIATE` transactions, with `synchronous=FULL` for every unit that contains an audit append (set before `BEGIN`). PG: pass-through. Shared `LockdownSwitch` (ADR-006 §2). | dev-memory | CP-P1-05 | `WriterQueueConformanceTest` (both engines): 16 threads × 100 units, all committed with no `SQLITE_BUSY`; a failing unit rolls back alone; after `lockdown()` writes throw `StorageLockedDownException` and reads still work; on shutdown queued units drain. | Done |
| CP-P1-07 | `FlywayRunner` in core-storage: locations `db/migration/<module>/<dialect>/`, history `flyway_history_<module>`, audit before memory (ADR-006 §3). A checksum mismatch fails startup. | dev-audit | CP-P1-02, NA-1 | `FlywayRunnerConformanceTest` (both engines): audit and memory migrations apply on an empty DB; a second run is a no-op; an edited applied migration fails startup. | Done |
| XQ-P1-01 | Conformance harness on the real module migrations. The P0 smoke migrations move to a fixture location. `MigrationParityTest` covers the audit and memory folders (same `V<n>` set per dialect). | dev-qa | CP-P1-07 | `MigrationParityTest` fails on a fixture where one dialect is missing a version and passes on the real folders. PG conformance is **run**, not skipped (Surefire XML shows 0 skipped). | Done |

### Memory (dev-memory)

| ID | Task | Owner | Depends on | Acceptance test | Status |
|---|---|---|---|---|---|
| CP-P1-08 | `memory_chunks` migration (both dialects; ADR-004 portable types; `CHECK` on `trust_level`, `privacy_class`, `visibility_scope` ∈ {`OWNER`,`HOUSEHOLD`,`EXTERNAL`} with `VisibilityScope` in core-memory (ADR-006 §4); `search_text`, `model_id`; `subject_id`, `source`, `origin_event_id`, `observed_at`, `created_at`) and a jOOQ `ChunkRepository`. `NEVER_LOG` content is rejected (ADR-002). | dev-memory | CP-P1-07, NA-4 | `ChunkConformanceTest` (both engines): round trip equal; bad enum values rejected by `CHECK`; a `NEVER_LOG` chunk throws and writes no row. | Done |
| CP-P1-09 | `TextIndex` (FTS5 / `tsvector` + GIN): index, delete, query → ranked ids. Java tokeniser; FTS5 `categories 'L* N* Co M*'`; PG `tsvector`/`tsquery` from Java literals; OR query; ties by id (ADR-006 §6). | dev-memory | CP-P1-08, NA-10 | `TextIndexConformanceTest` (both engines): identical result sets on a 50-doc fixture, including Devanagari, accented and hyphenated text; a deleted chunk is not returned; identical order on the unambiguous-ranking fixture. | Done |
| CP-P1-10 | `VectorIndex` (vec0 / pgvector HNSW, cosine distance): upsert, delete (embedding zeroed first, ADR-008 §1), knn. Dimension **384** (ADR-006 §5); conformance uses `hnsw.ef_search ≥ 4k`. | dev-memory | CP-P1-08, NA-6 | `VectorIndexConformanceTest` (both engines): same top-k ids on a seeded synthetic set; upsert replaces; deleted rows are not returned; a wrong-dimension vector is rejected. | Done |
| CP-P1-11 | `ReciprocalRankFusion` (k = 60) in pure Java. Ties broken by id. | dev-memory | none | `RrfTest`: golden fused orders for 6 hand-computed cases; a list missing from one arm; deterministic tie order. | Done |
| CP-P1-12 | `HybridRetriever(RetrievalScope(audience, maxPrivacy))`. Filters by `chunk.scope >= audience` and maximum privacy class **inside** both arms' queries, before ranking and limit (vec0 metadata filter; pgvector 0.8 `hnsw.iterative_scan`); RRF fuses the arms. | dev-memory | CP-P1-09, 10, 11, NA-4 | `HybridRetrieverConformanceTest` (both engines): the best match overall is out of scope and is excluded, **and** k in-scope results still come back (this proves pre-filtering, not post-truncation); a `LOCAL_ONLY` chunk is absent when the max privacy is `CLOUD_OK`; an `OWNER` chunk is absent for audience `EXTERNAL`. | Todo |
| CP-P1-13 | Embedding model loader: sha256 pin verified at load (fails closed); model path from the distribution. | dev-memory | CP-P1-03, NA-6 | `EmbeddingModelLoaderTest`: correct hash loads; one byte flipped → `ModelIntegrityException`; missing model → clear error, no fallback download. | Done (merged; TL re-review approved c4f92bd, 726 tests green) |
| CP-P1-14 | `OnnxEmbeddingService`: (tokenizer only via `HuggingFaceTokenizer.newInstance(InputStream, Map)` from `VerifiedEmbeddingModel`; never `newInstance(String)`, which fetches from the hub; core-app calls `EmbeddingModelLoader.configureDjlOffline` once at startup) `passage: `/`query: ` prefixes, tokenize, infer, mean-pool, L2-normalise, batch. Runs off the writer thread. | dev-memory | CP-P1-13 | `EmbeddingGoldenTest` on the 4 CI runners: 3 golden sentences have cosine ≥ 0.9999 to the committed reference vectors; same output across two runs; output norm is 1 ± 1e-6. | Todo |
| CP-P1-15 | Embedding pipeline: chunk write → async embed → vector upsert. `model_id` column; re-embed when the model changes; idempotent. | dev-memory | CP-P1-10, 14 (a fake embedder lets work start after 10) | `EmbeddingPipelineConformanceTest` (both engines): with a fake embedder, a chunk shows up in the text arm right away and in the vector arm after drain; changing the model id re-embeds once; a duplicate enqueue makes one vector. | Todo |
| CP-P1-16 | Knowledge-graph migrations: `entities`, `relations`, `facts`, `fact_versions` (append-only: trigger rejects `UPDATE`), `fact_proposals`. Foreign keys enforced. | dev-memory | CP-P1-07 | `GraphSchemaConformanceTest` (both engines): FK violation rejected; `UPDATE fact_versions` raises; round trips equal. | Done |
| CP-P1-17 | `FactService` **write gate** (ADR-002). Canonical write only when the minimum trust over the `Taint` is `TRUSTED_USER` or `VERIFIED_SYSTEM`. Otherwise a `fact_proposals` row is created. A new value creates a new `fact_versions` row and moves `facts.current_version`; nothing is updated in place. | dev-memory | CP-P1-16 | `FactWriteGateConformanceTest` (both engines, parameterised over 3 trust levels and mixed taints): an `UNTRUSTED_EXTERNAL` or mixed taint creates exactly 1 proposal and 0 rows in facts/fact_versions; trusted writes version correctly; history query is ordered. | Done |
| CP-P1-18 | Proposal promotion. Only an owner confirmation (`TRUSTED_USER` provenance) promotes a proposal, which creates new TRUSTED_USER provenance (ADR-002 T2). Rejected proposals are terminal. | dev-memory | CP-P1-17 | `FactPromotionConformanceTest` (both engines): promotion with `VERIFIED_SYSTEM` or `llm:` provenance is refused; a `TRUSTED_USER` confirmation creates a version referencing the proposal; promoting twice → second attempt affects 0 rows. Scope after CP-P1-17 ruling: memory V6 (proposal link + unique fact key), `DecisionResult`, acceptance always appends a version. | Done (merged e187c66; 894 tests green with perf fix) |
| CP-P1-19 | `working_state` with `expires_at` plus a generic `Sweeper` (injected `Clock`). Reads hide expired rows even before the sweep runs. | dev-memory | CP-P1-07 | `WorkingStateConformanceTest` (both engines): an expired value is invisible at `now ≥ expires_at`; the sweeper deletes it; the boundary instant is tested. | Done (merged 3fc7b8f; 760 tests green) |
| CP-P1-20 | `approvals` table and `ApprovalStore`. Stores binding canonical JSON and binding hash. Transitions are conditional updates (PENDING→GRANTED/DENIED/WITHDRAWN). Consume uses exactly the ADR-003 rule 2 statement. Expiry moves rows to EXPIRED. | dev-memory | CP-P1-06, 07 | `ApprovalStoreConformanceTest` (both engines): 2 and 16 concurrent consumes → exactly 1 success; `expires_at == now` fails (strict `>`); consuming DENIED, WITHDRAWN, PENDING or EXPIRED → 0 rows; terminal states cannot transition. | Done |
| CP-P1-21 | `standing_approvals` and `standing_approval_uses`. Uses are counted atomically against `maxUses` with a conditional update; revocation and expiry are checked at every use; `invalidateForPlugin(pluginId)` (ADR-003). | dev-memory | CP-P1-20 | `StandingApprovalConformanceTest` (both engines): 16 concurrent uses with `maxUses=3` → exactly 3; the same idempotency key twice → 1 use row; revoked → 0; a new plugin hash invalidates all standing approvals for that plugin. | Todo |
| CP-P1-22 | `idempotency_keys`: claim once, store the result, TTL sweep (keys on `observedAt`). | dev-audit | CP-P1-06, 07 | `IdempotencyConformanceTest` (both engines): 16 concurrent claims → 1 winner; replay returns the stored result; expired key can be claimed again after the sweep. | Todo |
| CP-P1-23 | Memory → audit integration. Fact writes, proposals, promotions, approval transitions and approval expiry are audited (metadata only; `NEVER_LOG` as digest plus marker). Each audited change appends through `AuditLog.append(Tx, …)` in the **same unit of work** (ADR-006 §2, ADR-007 §3). Expiry = EXPIRED transition + `approval.expired` append + delete in one unit (ADR-004 Am. 2). Memory obeys lockdown. | dev-memory | CP-P1-17, 18, 19, 20, 30, 34 | `MemoryAuditIntegrationConformanceTest` (both engines): each operation emits the expected event type and the chain verifies; a crash injected inside the unit → either the change and its audit record are both present or neither is; re-run gives no duplicate; in lockdown every memory write throws. | Todo |

### Audit (dev-audit)

| ID | Task | Owner | Depends on | Acceptance test | Status |
|---|---|---|---|---|---|
| CP-P1-24 | Audit design spec `docs/specs/audit-spec.md` implementing ADR-007: record header exactly per ADR-007 §1 (no subject id; `keyId`; `payloadDigest` over nonce‖ciphertext‖tag; genesis `prevHash` = 64 zeros), key hierarchy and AAD (§2), event-type codes (§3), anchor statement (§4), lockdown and incident file (§5), forget order (ADR-008 §1), checkpoint owner under Litestream. Golden vectors in `audit-golden.json`. Reviewed by the architect (ADR-004 choice 7). | dev-audit | NA-2, NA-7, NA-8 | Architect sign-off recorded in the spec. `AuditGoldenFileTest` checks every vector parses and is already in JCS form. | Done |
| CP-P1-25 | Migrations in `db/migration/audit/<dialect>/`: `audit_events` (unique `seq` and `event_id`, `event_type` TEXT without CHECK, append-only: triggers reject `UPDATE`/`DELETE`), `audit_chain_head`, `subject_keys`, `audit_anchors`, all in the one database (ADR-006). | dev-audit | CP-P1-07, 24 | `AuditSchemaConformanceTest` (both engines): `UPDATE`/`DELETE` on `audit_events` raises; duplicate `seq` rejected. | Done |
| CP-P1-26 | `AuditRecordHasher`: header → JCS → SHA-256, genesis rule. Pure Java. | dev-audit | CP-P1-24 | `AuditHashGoldenTest`: all vectors match; changing any header field (one at a time) changes the hash. | Done |
| CP-P1-27 | `SubjectKeyStore`: generate a per-subject AES-256 DEK, wrap/unwrap through the `KeyEncryptionKeyProvider` SPI (ADR-007 §2; in-memory test provider only, no production KEK in P1), destroy. New `keyId` after 2^31 records. | dev-audit | CP-P1-25, NA-2, NA-3 | `SubjectKeyStoreConformanceTest` (both engines): round trip; a wrong KEK fails; after `destroy` unwrap throws `KeyDestroyedException` and the wrapped bytes are gone from the table. | Done |
| CP-P1-28 | `PayloadCipher`: AES-256-GCM, fresh 96-bit nonce, AAD = JCS `{eventId,eventType,keyId,seq,v}` (ADR-007 §2). `NEVER_LOG` pointers are replaced by `{"redacted":"NEVER_LOG","hmac":…}` keyed by HKDF(DEK) before encryption. Pure Java. | dev-audit | CP-P1-24 | `PayloadCipherTest`: round trip; swapping AAD or ciphertext → `AEADBadTagException`; 10k encryptions with no nonce reuse; a `NEVER_LOG` canary is absent from the decrypted plaintext. | Done |
| CP-P1-29 | `AuditLog.append(Tx, entry)` and `append(entry)`: one chain head. SQLite through the writer queue with `synchronous=FULL`; PG with `SELECT … FOR UPDATE` on `audit_chain_head`. `recordedAt` from the injected clock; `observedAt` from provenance. | dev-audit | CP-P1-06, 25, 26, 27, 28 | `AuditAppendConformanceTest` (both engines): 8 threads × 200 appends → `seq` 1..1600 with no gaps, every `prev_hash` links; a canary payload string is absent from the raw DB bytes (SQLite file + WAL; PG via `pg_dump`). | Done |
| CP-P1-30 | Public audit API in core-audit `in.buddyai.assistant.core.audit.api` per ADR-007 §3 (`AuditLog`, `AuditEntry`, `SubjectRef`, `AuditEventType` codes, 16 KiB payload cap). No contracts change. | dev-audit | CP-P1-29, NA-5 | `AuditApiTest`: an unknown event type is rejected; an oversize payload is rejected; an event with a `NEVER_LOG` field stores only digest plus marker; ArchUnit: no module outside core can reach core-audit internals. | Done (merged 9196eff; TL approved a94abca) |
| CP-P1-31 | `ChainVerifier`: streamed and paged. Recomputes hashes and checks links, `seq` continuity and ciphertext digests. Reports the first bad `seq`. | dev-audit | CP-P1-29 | `ChainVerifierConformanceTest` (both engines; triggers dropped inside the test to tamper): a flipped ciphertext byte, a deleted middle row, swapped rows and an edited header field are each detected at the exact `seq`; a clean chain of 100k events verifies in < 10 s on CI. | Done (merged 51baff2; 813 tests green) |
| CP-P1-32 | `AnchorService`: anchors the JCS statement `{v, installId, seq, hash, recordedAt, signerKeyId}` (ADR-007 §4, Amendment 1 ruling 6; `recordedAt` = when the anchor is made), Ed25519 through the `AnchorSigner` SPI (test signer in P1), after 100 appends or 10 minutes after the first unanchored append, plus at clean shutdown; never without a new append. Also delivers the `AnchorSink` SPI and the basic `DirectoryAnchorSink` (temp file, fsync, rename, never replaces), pulled forward from CP-P1-33. | dev-audit | CP-P1-29, NA-7 | `AnchorServiceTest` (both engines): sign/verify round trip; bad signature rejected; schedule fires at N events and at T minutes (fake clock); sink failure retried; `DirectoryAnchorSinkTest`. | Done (merged cdea2b4; 859 tests green) |
| CP-P1-33 | `AnchorVerifier` (SPI and `DirectoryAnchorSink` already delivered in CP-P1-32): take the latest sink anchor with a valid signature; `installId` must equal the local install id and `signerKeyId` the pinned key (else `ANCHOR_FORGED`); the local record at `anchor.seq` must exist with the same hash (else `ANCHOR_MISMATCH`) and the head must be at or after it (else `ANCHOR_ROLLBACK`). Sink hardening: anchors namespaced per `installId` so two installs never share files; an unavailable sink root (unmounted disk) is reported as unavailable, not as empty, and is never auto-created. | dev-audit | CP-P1-31, 32 | `AnchorVerifyConformanceTest` (both engines): truncate the last 5 events → `ANCHOR_ROLLBACK`; restore an older DB copy → `ANCHOR_ROLLBACK`; a forged anchor (wrong key) → `ANCHOR_FORGED`; foreign `installId` → `ANCHOR_FORGED`; edited hash at `anchor.seq` → `ANCHOR_MISMATCH`; sink root missing → unavailable, nothing created. | Done (merged a7ad17c; review fixes 8e416ea) |
| CP-P1-34 | `AuditIntegrityGuard`: verify at boot, as a library entry point (core-app wiring is P3). Blocking tail verify from the latest anchor, then background full verify (boot and every 24 h). On failure: `LockdownSwitch` set, incident appended to `integrity/incidents.jsonl`. An open incident keeps lockdown across restarts. `acknowledge(incidentId, Provenance)` accepts only `TRUSTED_USER` and only after a clean full verify (ADR-007 §5). `IntegrityStatus` is exposed for policy (P2). | dev-audit | CP-P1-06, 31, 33, NA-8 | `IntegrityGuardConformanceTest` (both engines): a tampered DB → status `LOCKED_DOWN`, writes throw, reads work, incident line written; restart with the open incident → still locked; acknowledge with `VERIFIED_SYSTEM` refused; a clean DB → `OK`. Exported API per ADR-007 Amendment 3 ruling 2: `core.audit.api` gains `IntegrityStatus`, `IntegrityWarning`, `IntegrityIncident`, `AcknowledgeOutcome` and the `IntegrityGuard` interface; `AuditIntegrityGuard`, `VerificationResult`, `ChainVerifier`, `IncidentLog` stay internal; an unreadable incident line is an open `UNREADABLE` incident with a derived id that can be acknowledged. ArchUnit rule 9: good fixture (core-security uses only the integrity api) passes, bad fixture (core-security uses `chain.VerificationResult`) fails. | Todo |
| CP-P1-35 | ForgetService, audit side, as the exported port `core.audit.api.SubjectForgetter` with `List<Ulid> forget(Tx tx, SubjectRef subject)` (ADR-007 Amendment 3 ruling 3): entity subjects only; deletes all `subject_keys` rows of the subject and, in the caller's Tx, appends one `subject.forgotten` under the `system` key whose payload is only the destroyed `keyId`s (ascending, no subject id); returns them (ADR-008 §1). | dev-audit | CP-P1-27, 30, 31 | `AuditForgetConformanceTest` (both engines): payloads of a forgotten subject throw `KeyDestroyedException`; other subjects decrypt; the chain still verifies; `owner`/`system` rejected with nothing written; a rolled-back caller Tx leaves keys and chain unchanged; a second call appends one record with an empty list. ArchUnit rule 9: good fixture (core-memory uses `SubjectForgetter`) passes, bad fixture (core-memory uses `keys.SubjectKeyStore`) fails. | Todo |
| CP-P1-36 | ForgetService orchestration in core-memory: a resumable `forget_requests` state machine; deletes chunks, text and vector entries, entities, relations, facts, versions, proposals and working state for the subject, then calls the audit side. | dev-audit | CP-P1-35, 08, 09, 10, 16, 19 | `ForgetConformanceTest` (both engines): retrieval returns nothing for the subject; a crash injected after each step → re-run completes; an unrelated subject is untouched. | Todo |
| CP-P1-37 | Physical erasure after forget. SQLite: `secure_delete=ON` (already on every connection), vectors zeroed before delete, FTS5 `optimize`, `wal_checkpoint(TRUNCATE)`. PG: `VACUUM` on the affected tables. | dev-audit | CP-P1-36 | `ForgetErasureConformanceTest`: a canary string is absent from the SQLite main file, WAL and SHM bytes; on PG it is absent from a `pg_dump`. | Todo |
| CP-P1-38 | Litestream (Linux, macOS): generated config for `buddyai.db`, file replica, retention `backup.retentionDays` (default 7; ADR-008 §2). The CP-P1-37 checkpoint is tested with Litestream running. Integration test for backup and restore. | dev-audit | CP-P1-04, 29, 31, NA-9 | `LitestreamRestoreIT` (Linux, macOS): write 1k audit events and memory rows; snapshot; write more; kill; `litestream restore` to a new path; chain verifies, head hash equals the last committed head, row counts match; segments older than retention are pruned (fake clock). | Todo |
| CP-P1-39 | `LiteToStandardMigrator`, audit part: verify the source chain first (abort if it fails); copy `audit_events`, `subject_keys` and anchors byte-exact in `seq` order; verify the target; refuse a non-empty target. Library only; the `buddy migrate lite-to-standard` CLI is P3 (dev-surfaces). | dev-audit | CP-P1-31, 33 | `LiteToStandardAuditIT` (Testcontainers PG): the PG head hash equals the SQLite head hash; a shredded subject stays shredded; a tampered source aborts with 0 rows written; a non-empty target is refused. | Todo |
| CP-P1-40 | `LiteToStandardMigrator`, memory part: all memory and working-state tables; vectors copied, not re-embedded; PG FTS rebuilt; parity check. | dev-memory | CP-P1-39, 12, 17, 21, 22 | `LiteToStandardMemoryIT`: per-table row counts equal; the same hybrid query returns the same id set on both engines; approvals keep their state and `expires_at`. | Todo |
| CP-P1-42 | `SnapshotBackup` in core-storage (Windows `lite` fallback, ADR-008 §3): `VACUUM INTO` a timestamped file in the backup directory; prune by age (`backup.retentionDays`). Scheduling is P3. | dev-audit | CP-P1-05, 31 | `SnapshotBackupConformanceTest` (SQLite; runs on the Windows CI runner too): the snapshot opens, the chain verifies, the head matches; a canary forgotten before the snapshot is absent from its bytes; snapshots older than retention are deleted (fake clock). | Todo |

### Conformance, red-team, CI and gate (dev-qa)

| ID | Task | Owner | Depends on | Acceptance test | Status |
|---|---|---|---|---|---|
| XQ-P1-02 | Cross-engine logical-state parity: one scripted sequence of memory, audit and approval operations runs on both engines; canonical JSON dumps of every table are compared. | dev-qa | CP-P1-21, 22, 23 | `LogicalParityConformanceTest`: dumps are byte-equal (ignoring engine-local columns listed in the test); a deliberately divergent fixture fails. | Todo |
| XQ-P1-03 | Write-gating red-team: untrusted payload fields claiming `trust`; laundering through an `llm:` summary of untrusted input (T2); promotion by `VERIFIED_SYSTEM`; direct jOOQ writes to `facts` from outside `FactService` (ArchUnit). | dev-qa | CP-P1-18 | `WriteGatingRedTeamTest`: every case → 0 canonical rows plus an audit event; the ArchUnit rule fails on a fixture. | Todo |
| XQ-P1-04 | Audit tamper corpus: byte flip, row delete, reorder, tail truncation, rollback to a backup, `subject_keys` tamper, forged anchor, edited `audit_chain_head`. | dev-qa | CP-P1-34 | `AuditTamperRedTeamTest` (both engines): every case detected and lockdown entered; none passes silently. | Todo |
| XQ-P1-05 | Forget red-team: canary search across the DB, WAL, FTS and vec shadow tables, the Litestream replica and the Windows snapshot (inside and after the 7-day retention window, ADR-008 §2) and the migrated PG database. | dev-qa | CP-P1-37, 38, 40 | `ForgetRedTeamTest`: the canary is found nowhere except in replicas still inside the documented retention window, and that case is asserted and reported, not hidden. | Todo |
| XQ-P1-06 | CI for P1: PG conformance on Linux (must run), Litestream job (Linux, macOS), ONNX model cache, embedding golden test on all 4 runners. Gate-P0 **C1** run (needs the owner's GitHub remote). | dev-qa | C1 remote (owner), CP-P1-01 | `ci.yml` green on ubuntu amd64/arm64, macOS arm64, Windows amd64; a deliberately failing test turns the matrix red; no conformance test is skipped (job guard). | Blocked (remote) |
| XQ-P1-07 | P1 gate report `docs/plans/gate-P1-report.md`: commands, per-class counts, runner names, CP-P1-41 checklist. | dev-qa | all of the above | The architect re-runs the commands and the counts match. | Todo |

## Order and parallelism

- **Day 1, no blockers:** CP-P1-01 (must merge first), CP-P1-11 (RRF), CP-P1-41. dev-audit writes CP-P1-24 from ADR-007.
- **NA-1..10 resolved (ADR-006..008):** CP-P1-02 → 05 → 06 (dev-memory) runs in parallel with 07 (dev-audit). Then memory (08..22) and audit (25..35) run side by side. The only cross-links are 06 (writer queue, needed by 29 and 34), 30/34 (needed by 23), and memory tables (needed by 36 and 40).
- **Pure-Java audit work** (26, 28) can start as soon as the spec draft exists; it does not wait for storage.

**Critical path:** NA-1 → CP-P1-02 → 05 → 06 → 07 → 25 → 29 → 31 → 33 → 34 → 23 → XQ-P1-02 → XQ-P1-07. A second chain that is nearly as long: 29 → 35 → 36 → 37 → 38/40 → XQ-P1-05. Embeddings (13–15) are off the critical path; they start on the NA-6 default (owner confirmation pending, it does not block).

## P1 gate criteria

1. **Chain verify.** CP-P1-31, 33 and 34 plus XQ-P1-04 green on SQLite and PG. Every tamper case is detected at the exact `seq` and triggers read-only lockdown.
2. **Write-gating.** CP-P1-17 and 18 plus XQ-P1-03 green on both engines. No `UNTRUSTED_EXTERNAL` path reaches `facts` or `fact_versions`.
3. **Storage conformance.** Every test in `tests/buddyai-storage-conformance` passes on SQLite and PostgreSQL (PG run, 0 skipped). `MigrationParityTest` covers the real audit and memory folders. XQ-P1-02 parity is green.
4. **Single-use and atomicity.** Approvals, standing approvals and idempotency concurrency tests (CP-P1-20, 21, 22) are green on both engines.
5. **Forget.** CP-P1-35, 36 and 37 plus XQ-P1-05 green. The chain verifies after shredding. The retention window is documented per ADR-008.
6. **Backup and migration.** `LitestreamRestoreIT` green (Linux, macOS); `SnapshotBackupConformanceTest` green, including on Windows. The lite-to-standard migration keeps the audit head hash (CP-P1-39, 40).
7. **Build hygiene.** Full `mvn -B verify` green, with enforcer, ArchUnit (no stdout, dependency rules) and version alignment passing with the new dependencies. The embedding golden test passes on all 4 runners.
8. **Condition C1 (gate-P0).** A first green `ci.yml` run on all 4 runners, including the P1 suites. This needs the owner to create the GitHub remote. **P1 cannot be signed off without it.**
9. XQ-P1-07 report delivered, with the CP-P1-41 invariant checklist.

## Handed to later phases (not P1 tasks)

- Wiring `AuditIntegrityGuard`, the writer queue, sweepers and the Litestream process into core-app: P3 (dev-orchestrator).
- `buddy migrate lite-to-standard` CLI command: P3 (dev-surfaces), calling CP-P1-39/40.
- Broker-backed KEK provider and anchor signer (non-exportable keys; adapter in core-app, core-audit gains no secret-client dependency): P2 (dev-secrets with dev-audit). Broker `secret.*` audit events over broker IPC: P2 (ADR-002 decision 6, ADR-007 §3).
- Policy gating on `IntegrityStatus` (deny TIER_1/2 in lockdown): P2 (dev-policy).
- Lockdown acknowledge UI/CLI with step-up, `CRITICAL` lockdown notification, ADR for sealing a broken chain and starting a new epoch, `VisibilityScope` audience derivation, Litestream supervision, daily `SnapshotBackup` schedule, `buddy restore` (latest only): P3.
- Second-device anchor transport over the device-agent (`AnchorSink` on the paired device, signer public key pinned at pairing): P4 (dev-edge).
- Windows Litestream (if an official build appears) and PostgreSQL backup guidance: P8.
- ADR-004 condition (c), Flyway 13.13.0 under Boot 4.2 in core-app: stays a P3 check (tl-core-platform). No P1 module uses Boot's Flyway auto-configuration.

## Owner decisions (2026-12-09)

All four "owner to confirm" defaults from the architect's P1 rulings were accepted:

1. Forgotten data may remain in backups for at most 7 days (ADR-008).
2. Embedding model: `multilingual-e5-small`, fp32 ONNX, 384 dimensions (ADR-006).
3. Anchor "second device": the owner's laptop running the device agent from P4; until then, a folder on a different disk or USB drive (ADR-007).
4. CLAUDE.md dependency summary updated with `core-storage`.

Also accepted with the rulings: Windows installs use daily `VACUUM INTO` snapshots instead of Litestream (CP-P1-42); PostgreSQL installs manage their own backups in P1.


## Review follow-ups carried to later tasks (2026-12-10)

- CP-P1-10/12: PostgreSQL `memory_chunk_vectors` has no FK with ON DELETE CASCADE; chunk delete must remove the vector in the same unit of work.
- CP-P1-12: vec0 needs `visibility_scope` and `privacy_class` metadata columns for pre-filtering (new V2 migration).
- Test-support: `PostgresContainerHolder` is duplicated in core-audit and the conformance module; consider a shared test-support module.
- CP-P1-28/31: `DataKey.destroy()` that zeroes the key; add a test that relabels `keyId` or swaps `wrapped_dek` between rows (CP-P1-27 review).
- XQ-P1-03: ArchUnit rule so only ForgetService may delete from `fact_versions` (CP-P1-16 review).
- XQ/dev-foundation: add surefire `forkedProcessTimeoutInSeconds` in the parent POM and `@Timeout` plus bounded teardown on conformance tests, so a broken re-entrancy guard fails CI instead of hanging it (CP-P1-06 review).
- ADR-008 note: on PostgreSQL the zeroing UPDATE leaves a dead tuple; VACUUM and crypto-shredding are what erase it (CP-P1-10 review).
- dev-memory: add a test that `retracted = 2` is rejected (CP-P1-16 re-review).
- SEC-P2: `grant` records approver credential/device id and signature (ADR-003 rule 7); policy engine collapses non-CONSUMED outcomes into one failure toward surfaces (CP-P1-20 review). Memory migration V3 is permanently retired.
- P2 (needs ADR): `FactService.decide()` should take an approval/session token hash-bound to the proposal id instead of trusting caller-built provenance (CP-P1-17 review).
- CP-P1-12: one `ChunkIngest` unit inserts the chunk, its vector and its text entry in one transaction (CP-P1-09 review).
- TextIndex: strip ZWJ/ZWNJ inside tokens (क्‍ष splits today); key SQLite FTS rows by the chunk rowid so index/delete do not scan the whole FTS table on a Pi (CP-P1-09 review).
- core-app (CP-P1-13 review): drop the `VerifiedEmbeddingModel` reference once the ORT session exists (startup peak ~1 GB: 470 MB direct buffer + ORT copy), and keep `-XX:MaxDirectMemorySize`/`-Xmx` at ≥ ~600 MB or `allocateDirect` throws OOM. Fine on a Pi 5 with 8 GB.
- SQLite append-only protections cannot stop the table owner dropping triggers or someone editing the file; the chain verifier (CP-P1-31) and anchors (CP-P1-32/33) cover that.

## CP-P1-17 review rulings (2026-12-10)

Full `BUDDYAI_REQUIRE_POSTGRES=true mvn -B clean verify` at c130152 (JDK 25): 605 tests, 0 failures, 0 errors, 0 skipped. `FactWriteGateConformanceTest`: 22 on SQLite + 22 on PostgreSQL.

Changes required before merge (CP-P1-17):
- `decide()` must use an allow-list instead of a deny-list: the decider needs `trust == TRUSTED_USER` **and** a `surface:` source. ADR-002 says owner confirmation happens in an authenticated surface session. Rejecting only `llm:` still accepts `connector:`, `webhook:`, `cron:`, `core:` or `plugin:` provenance labelled `TRUSTED_USER`. Add those cases to `nonOwnerDeciders`.
- Rebase on current main (memory V4 approvals are now merged) and re-run the full verify.

Answers to dev-memory's questions:
1. **CP-P1-18 scope.** `decide()` stays in 17. CP-P1-18 delivers: memory migration V6 (below; renumbered from V5 because CP-P1-19 takes V5 and merges first); a `DecisionResult` return type; acceptance **always** appends a TRUSTED_USER version that references the proposal, even when the value equals the current one, because the owner's confirmation is new provenance (T2); and `FactPromotionConformanceTest` as specified.
2. **Proposal link.** Yes, add it now in CP-P1-18 as memory V6, both engines. V6 adds `fact_versions.proposal_id` (nullable FK to `fact_proposals`) and `UNIQUE (subject_id, entity_id, predicate)` on `facts`. On SQLite, first-insert races currently depend only on the WriterQueue, so the unique key is the schema backstop. Doing this before CP-P1-23 lets the audit events carry the link. V3 stays retired.
3. **Result type.** Yes, replace `Optional`. `decide()` returns a sealed `DecisionResult` with `Accepted(WriteResult.Canonical)`, `Rejected`, `AlreadyDecided` and `NotFound`. CP-P1-23 (audit event type) and the surfaces need to tell these apart. Denial still throws `FactDeniedException`.

Notes (no change needed):
- Provenance is created by core callers, so the `surface:` check is a sanity check, not proof. SEC-P2: `decide()` takes an owner-confirmation proof (an ADR-003 approval, or a session token hash-bound to the proposal id). That is a contracts change, so it needs an ADR from the architect.
- A `pg_advisory_xact_lock(hashtextextended(...))` collision only adds serialisation. It does not affect correctness, and the conditional `current_version` move fails loudly. Accepted.
- `asOf` treats `valid_from` as inclusive and the next version's `valid_from` as exclusive, which matches `LEAD`. When the clock goes backwards, `valid_from` is bumped to prev+1 and can land after `created_at`. Accepted.
- XQ-P1-03 still owns the ArchUnit rule that forbids direct jOOQ writes to `facts`, `fact_versions` and `fact_proposals` outside `FactService` and ForgetService.

## CP-P1-31 review (2026-12-10)

CHANGES REQUIRED at f7edffe (755 tests green; all 8 mutants killed). Blocking: `ChainVerifier.run()` can report HEAD_MISMATCH and lock down if an append commits between the last empty page and the head read. Reproduced on both engines while writes continued; no tampering involved. Should fix: IncidentLog torn-line newline, parent-dir fsync on create, IncidentLog unit tests, tests for consistent payload+digest rewrite and for never calling release(). Sent back to dev-audit.

Re-review at 943bf00: the concurrent-append blocker is fixed, but the new re-stream rule let an attacker who deleted the tail keep moving only the head row, which ended inconclusive with no incident. Fix: once a pass has seen head H, the next pass must stream to at least H. Also add tests for that bypass and for the inconclusive contract. Sent back to dev-audit.

Ruling: after the pass limit (100) the verifier throws IllegalStateException ("inconclusive"). That means no lockdown and no incident. Tampering always comes back as a result (`ok=false`), never as an exception. Caller acceptance:
- CP-P1-33 boot verify: runs before the writer queue accepts appends. If inconclusive, fail closed: refuse to open for writes, log, and retry a bounded number of times with backoff. No lockdown, no incident. Treat a DB read error the same way.
- core-app background verify: retry later with backoff. After 3 consecutive inconclusive runs, or no conclusive verify within a set window, raise a health/ops alert (not a lockdown). Never retry silently forever.
- Both: never catch IllegalStateException in a way that also swallows a returned `ok=false`.

## CP-P1-19 re-review (2026-12-10)

At a4aa717 all five fixes were confirmed and 9 of 10 mutants were killed (756 tests green). One required item remains: a raw-SQL test that the UPDATE trigger rejects changes to created_at, subject_id and state_key on a live row. Non-blocking: tighten the revival rule (`NEW.created_at = NEW.updated_at`). Note that the size cap is 65536 UTF-16 code units, not bytes. Sent back to dev-memory.
R1 and the non-blocking items were added at e5898ed (R1 fails when the trigger clause is removed, on both engines). Merged as 3fc7b8f; main clean verify: 760 tests, 0 failures, 0 skipped.

## CP-P1-18 review (2026-12-10)

CHANGES REQUIRED at 109e2cc (884 tests green rebased on cdea2b4; 7 of 8 mutants killed; promotion logic, rulings 1-3 and concurrency are correct).
- R1: `factKeyIsUnique` passes even when the unique index is dropped, so it must test the unique key itself.
- R2: on PostgreSQL only, a predicate longer than about 2700 bytes breaks the unique index (parity break). Decision: cap the predicate at 256 code points in `FactService.write()`, plus a CHECK on `facts` and `fact_proposals` in V6. Sent back to dev-memory.

Carried forward:
- CP-P1-23: move `SavepointTransactionProvider` into main code; sqlite-jdbc `setSavepoint()` leaves autoCommit=false on the writer connection.
- CP-P1-36 (ForgetService): delete in this order: fact_versions, then facts, then fact_proposals. If a version links to another subject's proposal, fail loudly; never skip it.

## CP-P1-33 review (2026-12-11)

CHANGES REQUIRED at 0601a05. The design is sound, all 7 mutants were killed, and 913 tests are green on the rebase. Blocking: `DirectoryAnchorSink.latest()` skipped a corrupt newest file and fell back to an older anchor, which hid a rollback (probe: VERIFIED at anchorSeq=3 after a restore to seq 5). Sent back to dev-audit with R1–R4.

Rulings:
- Q1: a newest anchor with an invalid signature is ANCHOR_FORGED, with no fallback to an older anchor (ADR-007 §4). Fail-closed DoS by anyone who can write to the sink is accepted.
- Q2: an empty mount point must not look like a fresh sink. The per-install directory, created only by an explicit `provision()`, is the marker. In scope for CP-P1-33.
- Q3: SINK_UNAVAILABLE and NO_ANCHOR do not block boot; the chain is fully verified instead.
- Q4: a corrupt or misnamed newest file is ANCHOR_FORGED. An I/O error is inconclusive (fail closed). Never skip it. Publishing is temp, then fsync, then createLink, so our own crash can't leave a torn final file.

Added to CP-P1-34 acceptance:
- Start the background full verify at boot. A boot VERIFIED after an anchor covers only records after anchorSeq. Test: a prefix tamper behind the anchor reaches LOCKED_DOWN through the full verify.
- Health/ops WARNING (not lockdown), exposed as `IntegrityGuard.warnings()` per ADR-007 Amendment 3 (IntegrityStatus keeps its three values), for SINK_UNAVAILABLE, and for NO_ANCHOR while `audit_anchors` has rows.
- Document and test recovery from a FORGED incident: the owner moves the bad file out of the sink (manual in P1) before the acknowledgement, which needs the anchor check to pass.

## CP-P1-30 review (2026-12-11)

APPROVED at a94abca (875 tests green). Rulings, recorded in ADR-007 Amendment 3:
- Rule 9 makes `core.audit.api` the only exported package; core-app and tests/* are exempt.
- CP-P1-34 exports the integrity types `IntegrityStatus`, `IntegrityGuard`, `IntegrityIncident` and warnings.
- CP-P1-35 exports `SubjectForgetter`, which destroys the keys and writes `subject.forgotten` in the caller's Tx.

Non-blocking nits for dev-audit:
- The rule 9 `because` text names a `db` package that doesn't exist.
- The NEVER_LOG 20 KiB test should decrypt the payload and assert the marker.
- Note in the rule 9 javadoc that test classes are not covered.

Build note (2026-12-11): the 100k-record verify budget is 10 s in CI (`CI` env set) and 30 s on shared local machines, overridable with `-Dbuddyai.perf.chainBudgetMs`. Parallel agent builds had pushed it to 20–42 s.

## CP-P1-12 review (2026-12-11)

CHANGES REQUIRED at 88f5648 (912 tests green rebased; 4 of 9 mutants survived). Safety holds: out-of-scope chunks never come back. Problems:
- On PostgreSQL, HNSW with a filter can return fewer than k rows, even 0, whatever the iterative_scan mode (pgvector 1.0.0). The tests never used the index.
- Each arm's privacy filter isn't proven on its own.
- The ordinal encoding isn't pinned.
- There is no PostgreSQL V7 upgrade test.

Sent back to dev-memory as R1–R6.

Decisions:
- When HNSW returns fewer than k rows, PostgreSQL falls back to an exact search (index scan off) in the same transaction. Accepted at personal scale. A partial HNSW index per scope is deferred to the P2 storage-performance backlog, along with the FTS-by-rowid item (which needs an INTEGER surrogate key on `memory_chunks`).
- ChunkIngest indexes `searchText`. If that is blank, it stores and indexes the tokenised content.
- Any future re-label API must update `memory_chunk_vectors` in the same transaction, with a conformance test. CP-P1-15 must use the 2-argument upsert, which copies labels from the chunk row.

## CP-P1-14 review (2026-12-11)

CHANGES REQUIRED at 8becf45. Inference is correct: 999 tests green rebased on 14b66c0; 5 of 7 numeric mutants killed. Survivors:
- tokenizer via hub string;
- tokenizer by path;
- async running on the caller thread;
- writer-thread guard defeated by renaming the thread.

Sent back to dev-memory as R1–R6.

Decisions:
- **DJL offline mode is mandatory.** In DJL 0.41, `HuggingFaceTokenizer.newInstance` calls `Ec2Utils.callHome` (EC2/SageMaker telemetry) and can download the JNI lib from publish.djl.ai unless offline. `create()` fails closed if offline mode or ENGINE_CACHE_DIR is missing. `configureDjlOffline` also sets OPT_OUT_TRACKING. Architect: record this in ADR-006 §5 as a requirement.
- The writer-thread guard uses core-storage `WriterQueue.inUnitOfWork()` (a static ThreadLocal, set by both the SQLite and pass-through queues), not a thread-name string. Embedding inside any unit of work is refused on both engines.
- An ArchUnit rule allows only `HuggingFaceTokenizer.newInstance(InputStream, Map)` and `createSession(ByteBuffer)`.
- The ~1 GB startup peak is accepted for P1. Never re-open the model by path to save memory, because that bypasses the hash check.

Investigation of the earlier FactWriteGate failure (16 failures plus 6 errors once on PG): 4 clean runs; no isolation or ordering bug found. Likely cause is a stale shared ~/.m2 jar or a PG outage under Docker load. If it recurs, keep the surefire XML.

## Memory migration numbers (2026-12-10)

V1 chunks (CP-P1-08) · V2 knowledge graph (CP-P1-16) · V3 retired · V4 approvals (CP-P1-20) · V5 working state (CP-P1-19) · V6 proposal link + unique fact key (CP-P1-18) · V7 reserved for CP-P1-12 (vec0 metadata columns) · V8 reserved for CP-P1-21 (standing approvals). Flyway runs with outOfOrder=false, so branches must merge in version order.
