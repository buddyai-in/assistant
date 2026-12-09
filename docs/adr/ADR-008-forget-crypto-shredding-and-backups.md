# ADR-008: Forget, crypto-shredding and backups

- Status: Accepted (retention window and Windows fallback pending owner confirmation, see end)
- Date: 2026-12-09
- Owner: architect
- Implements: dev-audit (CP-P1-35..38, CP-P1-42), dev-memory (CP-P1-36 tables), dev-foundation (CP-P1-04), dev-qa (XQ-P1-05)
- Resolves: core-platform-P1 NA-3, NA-9

## Context

Crypto-shredding destroys a subject's data key, but the wrapped key lives in the same database that Litestream replicates, so an old replica brings it back. Memory chunks and FTS tables are plaintext, because FTS cannot index ciphertext. Litestream has no official Windows build, and `lite` is also the default on Windows.

## Decision

### 1. Forget (P1 scope)

- A forget targets a **person entity**. Forgetting the owner or `system` is not in P1.
- `forget_requests` is a resumable state machine: `REQUESTED → MEMORY_DELETED → KEYS_DESTROYED → ERASED → DONE`. Each step is idempotent, and a crash after any step resumes.
  1. **Memory:** hard delete of every row with the subject's `subject_id`: chunks, FTS rows, vectors, entities, relations, facts, fact versions, proposals, working state. Before a vector row is deleted, its embedding is first overwritten with zeros, because vec0 may keep deleted vectors in chunk blobs. Embeddings count as personal data.
  2. **Audit:** in one unit, delete every `subject_keys` row of the subject and append `subject.forgotten` under the `system` key. Its payload holds only the destroyed `keyId`s. Old records stay in the chain, and the chain still verifies (the hash covers the ciphertext digest), but their payloads can no longer be decrypted.
  3. **Physical erasure:** `secure_delete=ON` is already set on every SQLite connection (ADR-006). Then FTS5 `optimize`, then `wal_checkpoint(TRUNCATE)`. On PostgreSQL, `VACUUM` the affected tables.
- Done means a canary string is absent from the SQLite main file, WAL and SHM, and from a PostgreSQL `pg_dump`.

### 2. Backups and the erasure window (NA-3)

- Wrapped DEKs stay in the one database (ADR-006). Moving them to a separate unreplicated file was rejected. Memory plaintext is replicated anyway, so a separate key file would not close the window. It would only make audit payloads unreadable after a disk loss.
- **Retention:** Litestream snapshots and WAL segments, and Windows snapshots, are kept for **7 days** by default (`backup.retentionDays`, 1–30).
- **Documented guarantee:** a forget is complete on the live system when the request reaches `DONE`. Copies in backups disappear when the configured retention expires. The window equals the retention.
- **Restore is "latest" only.** BuddyAI tooling (P3 CLI) exposes no point-in-time restore, because restoring to a time before a forget would bring the data back. A restore that lands behind the latest anchor triggers lockdown, and the owner acknowledges it (ADR-007 §5).
- The CP-P1-37 checkpoint must also work while Litestream holds its read lock. dev-audit tests this in CP-P1-38 and records in audit-spec who checkpoints.
- XQ-P1-05 asserts the canary **is** present in replicas inside the window and absent after it (fake clock and retention enforcement), and reports both.

### 3. Backup scope per platform (NA-9)

| Platform / profile | P1 backup |
|---|---|
| `lite` on Linux, macOS | Litestream, pinned binary (CP-P1-04), file replica in a configured directory (another disk recommended), retention as above |
| `lite` on Windows | **No Litestream.** `SnapshotBackup` (core-storage) runs `VACUUM INTO` to a timestamped file in the backup directory and prunes by age (same retention). `VACUUM INTO` writes no free pages, so forgotten data is not carried over. A daily schedule is wired in P3. Tested on the Windows CI runner. |
| `standard`/`full` (PostgreSQL) | **Out of scope in P1.** The owner's own `pg_dump`/pgBackRest is documented as their responsibility, including that it extends the forget window. |

- core-app supervises the Litestream child process in P3. P1 delivers the config generator, the fetch script and `LitestreamRestoreIT` only.

## Consequences

- For up to 7 days, forgotten data still exists in backups. The owner accepts this window, and docs state it.
- If the latest Litestream state is lost, no older restore point can be chosen.
- Windows users get daily snapshots, not continuous replication (data loss of up to a day).

## P2+ follow-ups

- P3 (dev-orchestrator): supervise Litestream; daily `SnapshotBackup` schedule; enforce retention; `buddy restore` (latest only).
- P8 (dev-qa / distribution): revisit Windows Litestream if an official build appears; PostgreSQL backup guidance in the install docs.

## Owner to confirm (P1 proceeds on these defaults)

1. Forgotten data may remain in backups for up to 7 days before it is gone everywhere.
2. Windows installs get a daily snapshot backup instead of continuous Litestream replication, and PostgreSQL installs back themselves up in P1.

## Amendment 1 (2026-12-10): checkpoint ownership under Litestream (audit-spec §7)

**Accepted with clarifications.** The rule this amendment sets for audit-spec §7:

- **Routine checkpoints:** BuddyAI issues no explicit `wal_checkpoint` except the forget step below. SQLite's default PASSIVE autocheckpoint stays on (ADR-006 pragmas are unchanged). It is safe under Litestream because Litestream's read lock stops a checkpoint from passing frames it has not copied. Litestream runs its own checkpoints.
- **Forced checkpoint (forget step 3, CP-P1-37):** `PRAGMA wal_checkpoint(TRUNCATE)` reports busy in its result row and does not throw. Success means the row is `busy = 0` and `log = 0`. Any other result is a failure.
- **Retry:** the service retries with bounded backoff within one budget, 30 s by default. When the budget runs out, the request stays in `KEYS_DESTROYED` and the normal resume path tries again at the next boot or resume tick. It never moves to `ERASED` or `DONE` without a successful checkpoint. A request stuck for more than 24 h is exposed as a pending forget (P3 shows it to the owner). It is not an integrity incident.
- **Litestream side effect:** a TRUNCATE that wins against Litestream may make Litestream start a new generation (a new snapshot). This is accepted. CP-P1-38 records whether it happens, and the snapshot is subject to the same retention window.
- **No Litestream** (Windows `SnapshotBackup`, tests): the same code path runs and is expected to succeed on the first try.
- CP-P1-38 may change only the budget and backoff numbers without a new ruling. Any other change to this section goes to the architect.

## Amendment 2 (2026-12-10): pinned Litestream version

Accepted by the architect with conditions: (a) CP-P1-38 soak must pass on v0.5.20 before the P1 gate, or the pin rolls back to v0.5.19 (hash-file swap plus an edit here); (b) the pin is re-reviewed before Litestream leaves test-only use in P3.

- Pinned release: **Litestream v0.5.20** (GitHub `benbjohnson/litestream`), archives for linux-x86_64, linux-arm64, darwin-x86_64 and darwin-arm64. No Windows build is pinned (section 3). This release fixes WAL reset continuity across checkpoints (#1616), which matters for the forget checkpoint (Amendment 1).
- sha256 values live in `tests/buddyai-storage-conformance/litestream.sha256`, fetched by `scripts/fetch-litestream.sh`, checked again by `LitestreamLocator` (fails closed). The hashes were computed from our own download and equal the upstream `checksums.txt`.
- The release is dated 2026-12-08, so it is very new. A version bump needs new hashes and a change to this file.
