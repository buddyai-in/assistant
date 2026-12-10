# Audit design spec (CP-P1-24)

Implements ADR-007 (chain, keys, anchors, lockdown) and ADR-008 §1-2 (forget, backups). Where this text and an ADR differ, the ADR wins; report the difference to the architect.
Owner: dev-audit. Module: `core/buddyai-core-audit`, package root `in.buddyai.assistant.core.audit`.
Golden vectors: `core/buddyai-core-audit/src/test/resources/golden/audit-golden.json`.

**Architect sign-off (ADR-004 choice 7):** `Signed off by: architect (ADR-007 Amendment 1, ADR-008 Amendment 1)  Date: 2026-12-10`

Rulings in ADR-007 Amendments 1 and 2 and ADR-008 Amendment 1 bind this spec; where the spec differs, the amendment wins.

All hashing over JSON uses RFC 8785 JCS (`buddyai-common` `Jcs`/`CanonicalJson`, CLAUDE.md rule 3). Digest text form is `sha256:<64 lowercase hex>` (`Sha256Digest`); `hmac-sha256:<hex>` values are lowercase hex too. Uppercase hex is rejected when parsing. Integers are JSON integers (epoch millis fit in 2^53).

## 1. Record header (ADR-007 §1)

`hash = SHA-256(UTF-8(JCS(header)))`. The header has exactly these 9 members, no others:

| Member | Type | Rule |
|---|---|---|
| `v` | integer | `1` |
| `seq` | integer | 1-based, no gaps |
| `eventId` | string | ULID, unique |
| `eventType` | string | catalogue code (§3) |
| `recordedAt` | integer | epoch millis, injected `InstantSource` |
| `observedAt` | integer | epoch millis, entry provenance |
| `keyId` | string | ULID of the data key |
| `payloadDigest` | string | `sha256:` over the stored payload bytes `nonce(12) ‖ ciphertext ‖ tag(16)` |
| `prevHash` | string | `hash` of the previous header |

- **Genesis:** for `seq` 1, `prevHash` is `sha256:` followed by 64 zeros. For `seq` > 1 it must not be all zeros.
- **No subject id** appears in the header or anywhere in `audit_events`. Only `subject_keys` maps `keyId` to subject; the row is deleted on forget.
- The hash covers the ciphertext digest, not the plaintext. Destroying a key therefore never breaks the chain.

## 2. Keys, cipher, AAD (ADR-007 §2)

- **Subject:** `owner`, `system`, or the ULID of a person entity. One subject per record. If an event concerns the owner and one other person, the subject is that person.
- **DEK:** random AES-256 per subject, stored wrapped in `subject_keys(key_id, subject_id, kek_id, wrapped_dek, created_at)`. A new `keyId` is issued after 2^31 records under one DEK.
- **Payload cipher:** AES-256-GCM, fresh random 96-bit nonce per record, 128-bit tag. Stored bytes: `nonce ‖ ciphertext ‖ tag`.
- **Payload AAD:** UTF-8 of JCS `{"eventId","eventType","keyId","seq","v":1}` (members sorted by JCS). A swapped AAD or modified ciphertext fails with `AEADBadTagException`.
- **Plaintext:** JCS bytes of the payload object, at most **16 KiB** after redaction. Metadata only (ids, hashes, states); no message bodies.
- **Correlation id (ADR-007 Amendment 2):** `AuditEntry.correlationId` (`@Nullable Ulid`) is stored only inside the encrypted payload, never in the header or a column. The payload must be a JSON object without a top-level `correlationId` member, else `IllegalArgumentException` and nothing is written. Order: redact, then add `"correlationId":"<ULID>"` when not null (absent when null), then JCS, the 16 KiB check, and encryption.
- **KEK wrap AAD:** JCS `{"keyId","subjectId","v":1}`. SPI `KeyEncryptionKeyProvider` (package `...core.audit.spi`) exactly as in ADR-007 §2. P1 ships only an in-memory test provider (test scope). No KEK from file, env or config.
- **`NEVER_LOG` redaction** (before encryption). The producer names fields as RFC 6901 JSON Pointers. Each named value is replaced by `{"redacted":"NEVER_LOG","hmac":"hmac-sha256:<hex>"}`.
  - `redactKey = HKDF-SHA256(IKM = DEK, salt = 32 zero bytes (RFC 5869 section 2.2: an absent salt is HashLen zero bytes, so "no salt" and this are the same), info = UTF-8 "buddyai/audit/redact/v1", L = 32)` (RFC 5869: `PRK = HMAC(salt, IKM)`, `T(1) = HMAC(PRK, info ‖ 0x01)`).
  - `hmac = HMAC-SHA256(redactKey, UTF-8(JCS(original value)))`.
  - Rejected with `IllegalArgumentException` (nothing is written): a pointer that matches nothing (a typo or renamed field would leave the value in clear), the root pointer, a `-` array token, a pointer not starting with `/`, and two pointers where one is a prefix of the other (`/a` and `/a/b`; redaction order would change the HMAC). Producers pass pointers only for fields present in that payload. Redaction first resolves all pointers against the original document, then replaces.

## 3. Event-type codes

Grammar: lowercase dot-separated segments, each `[a-z][a-z0-9_]*`. Enforced by `AuditHeader`. Codes are stable once released and never reused.

Stored as `TEXT`, no `CHECK`. Java rejects unknown codes on append. Codes are stable once released.

| Constant | Code |
|---|---|
| FACT_WRITTEN | `memory.fact.written` |
| FACT_PROPOSED | `memory.fact.proposed` |
| FACT_PROMOTED | `memory.fact.promoted` |
| FACT_REJECTED | `memory.fact.rejected` |
| APPROVAL_CREATED | `approval.created` |
| APPROVAL_GRANTED | `approval.granted` |
| APPROVAL_DENIED | `approval.denied` |
| APPROVAL_WITHDRAWN | `approval.withdrawn` |
| APPROVAL_CONSUMED | `approval.consumed` (archive record carries binding hash and final state) |
| APPROVAL_EXPIRED | `approval.expired` |
| STANDING_APPROVAL_USED | `standing_approval.used` |
| STANDING_APPROVAL_REVOKED | `standing_approval.revoked` |
| STANDING_APPROVAL_INVALIDATED | `standing_approval.invalidated` |
| SUBJECT_FORGET_REQUESTED | `subject.forget_requested` |
| SUBJECT_FORGOTTEN | `subject.forgotten` (system key; payload = destroyed `keyId`s only) |
| INTEGRITY_LOCKDOWN | `integrity.lockdown` |
| INTEGRITY_ACKNOWLEDGED | `integrity.acknowledged` |
| (reserved) | `approval.hash_mismatch`: ADR-003 requires auditing a consume-path hash mismatch. The constant is added with the P2 consume path (dev-policy), not in P1. |

`secret.*` events arrive in P2 through a core-app adapter and are added then.

## 4. Anchor statement (ADR-007 §4)

- Statement: JCS `{"v":1,"installId","seq","hash","recordedAt","signerKeyId"}`; `installId` and `signerKeyId` are ULIDs, `hash` is the head `hash` at `seq`.
- Signature: Ed25519 (JDK `Signature.getInstance("Ed25519")`) over the statement's UTF-8 bytes. `SignedAnchor` carries statement bytes and signature. A copy goes in `audit_anchors`.
- SPIs `AnchorSigner { keyId(); publicKey(); sign(byte[]) }` and `AnchorSink { publish(SignedAnchor); latest() }`.
- Schedule: after 100 appends, or 10 minutes after the first unanchored append, whichever first; one at clean shutdown; never without new appends.
- Verify: take the latest sink anchor with a valid signature. Its `installId` must equal the local install id and its `signerKeyId` the pinned signer's `keyId`; a mismatch is `ANCHOR_FORGED`. The local record at `anchor.seq` must exist with `hash == anchor.hash`, and the head must be at or after `anchor.seq`. Otherwise: truncation or rollback. A bad signature: forged anchor.
- P1 sink: `DirectoryAnchorSink`, one fsynced file per anchor, ideally on another disk. Limit (documented): on the same disk it catches accidental rollback, not a local attacker.

## 5. Lockdown and incident file (ADR-007 §5)

- Triggers and `kind` codes: `HASH_MISMATCH`, `LINK_BREAK`, `SEQ_GAP`, `PAYLOAD_DIGEST_MISMATCH`, `ANCHOR_MISMATCH`, `ANCHOR_ROLLBACK` (also truncation), `ANCHOR_FORGED`, `HEAD_MISMATCH` (during append), `UNWRAP_TAG_FAILURE`.
- Effect: `LockdownSwitch` (core-storage) makes every write unit throw `StorageLockedDownException`; reads work. `IntegrityStatus` is `VERIFYING`, `OK` or `LOCKED_DOWN`.
- Incident file: `~/.buddyai/data/integrity/incidents.jsonl`, one JCS line per entry, appended and fsynced, outside the database.
  - Incident line members: `v` (1), `incidentId` (ULID), `detectedAt` (epoch millis), `kind`, `firstBadSeq` (integer, optional), `detail` (string, no personal data).
  - `CLOSED` line, exactly `{"v":1,"incidentId","kind":"CLOSED","closedAt","ackSeq"}`: `closedAt` is epoch millis, `ackSeq` the `seq` of the `integrity.acknowledged` record. It is not an incident and has no `detectedAt`.
  - Read rules: an incident is open until a `CLOSED` line with its `incidentId` follows it. A line that does not parse, or has an unknown `kind` or `v`, counts as an open incident (fail closed). A torn last line after a crash therefore keeps lockdown on until the owner acknowledges.
- Boot: blocking tail verify from the latest valid anchor to head (writes refused, budget 2 s); background full streamed verify at boot and every 24 h.
- Exit needs the owner: `IntegrityGuard.acknowledge(incidentId, Provenance)` accepts `TRUSTED_USER` only, needs a fresh passing full verify **and** either a passing anchor check or an `ANCHOR_ROLLBACK` incident that the owner accepts; it then closes the incident (writes the `CLOSED` line), appends `integrity.acknowledged` and writes a new anchor. An open incident survives restarts. A broken chain has no exit in P1.

## 6. Forget order (ADR-008 §1)

`forget_requests` state machine: `REQUESTED -> MEMORY_DELETED -> KEYS_DESTROYED -> ERASED -> DONE`; each step idempotent, resumable after a crash.
1. Memory hard delete (vectors zeroed first).
2. Audit, **one unit**: delete all `subject_keys` rows of the subject, append `subject.forgotten` under the `system` key with only the destroyed `keyId`s. Old records stay; payloads then throw `KeyDestroyedException`; the chain still verifies.
3. Physical erasure: `secure_delete=ON`, FTS5 `optimize`, `wal_checkpoint(TRUNCATE)` (PostgreSQL: `VACUUM` affected tables).
Forgetting `owner` or `system` is not in P1.

## 7. Checkpoint owner under Litestream (ADR-008 Amendment 1)

- **Routine checkpoints:** BuddyAI issues no explicit `wal_checkpoint` except the forget step below. SQLite's default PASSIVE autocheckpoint stays on (ADR-006 pragmas unchanged); it is safe under Litestream, whose read lock stops a checkpoint passing frames not yet copied. Litestream runs its own checkpoints.
- **Forced checkpoint (forget step 3, CP-P1-37):** `PRAGMA wal_checkpoint(TRUNCATE)` reports busy in its result row and does not throw. Success means `busy = 0` and `log = 0`; any other result is a failure.
- **Retry:** bounded backoff within one budget, 30 s by default. When it runs out, the request stays in `KEYS_DESTROYED` and the normal resume path retries at the next boot or resume tick. It never moves to `ERASED` or `DONE` without a successful checkpoint. A request stuck for more than 24 h is exposed as a pending forget (P3 shows it to the owner); it is not an integrity incident.
- **Litestream side effect:** a TRUNCATE that wins may make Litestream start a new generation (new snapshot). Accepted; CP-P1-38 records whether it happens, and the snapshot follows the same retention window.
- **No Litestream** (Windows `SnapshotBackup`, tests): same code path, expected to succeed first try.
- CP-P1-38 may change only the budget and backoff numbers without a new ruling.

## 8. Golden vectors

`audit-golden.json` groups: `headerVectors` (header, canonical, hash, chain links), `aadVectors`, `kekWrapAadVectors`, `anchorStatementVectors`, `incidentLineVectors` (incident and `CLOSED` lines), `redactionVectors` (DEK, derived key, pointer, replacement), `payloadVectors` (DEK, fixed nonce, AAD, stored bytes, digest). Each vector has `name`, `input` (JSON), `canonical` (its JCS string). `AuditGoldenFileTest` checks each parses and is JCS. `AuditHashGoldenTest` (CP-P1-26) and `PayloadCipherTest` (CP-P1-28) check the derived values.

Every ULID in a vector (`eventId`, `keyId`, `subjectId`, `installId`, `signerKeyId`, `incidentId`, `factId`, and any added later) must be valid Crockford base32 as `Ulid.parse` accepts it: 26 characters from `0123456789ABCDEFGHJKMNPQRSTVWXYZ` (no `I`, `L`, `O`, `U`), first character `0`-`7`. Anchor vectors carry the statement bytes only, no signature: Ed25519 signing is deterministic, but the test signing key is not a spec artifact, so signature tests generate a key at test time and check sign/verify round trips over the vector's `canonical` bytes. If a fixed signature vector is added later, its private key seed must be in the vector as hex so the value can be regenerated.

## Change log

### Amendment (2026-12-10): golden vector correction
- `anchorStatementVectors[anchor]`: `installId` `01J9ZK3Q8M5W2R7T4V6X8Y0I6J` (invalid, contains `I`; reported by dev-audit) replaced with `01J9ZK3Q8M5W2R7T4V6X8Y0H6J` in `input` and `canonical`. SHA-256 of the new canonical statement (informational, not stored in the vector): `e327be034ac394e528661a258b0e487a1305da2327900902fc0e2f4845115a97`, matched by Python `hashlib`, `shasum -a 256` and `openssl dgst -sha256`.
- No other vector depends on it: the anchor vector holds no signature, and no header, AAD or payload vector contains `installId`. All other ULIDs in the file were checked and are valid; all `canonical` strings re-checked as JCS of `input`; the three header `hash` values re-checked unchanged.
