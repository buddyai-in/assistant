# Audit design spec (CP-P1-24)

Implements ADR-007 (chain, keys, anchors, lockdown) and ADR-008 §1-2 (forget, backups). Where this text and an ADR differ, the ADR wins; report the difference to the architect.
Owner: dev-audit. Module: `core/buddyai-core-audit`, package root `in.buddyai.assistant.core.audit`.
Golden vectors: `core/buddyai-core-audit/src/test/resources/golden/audit-golden.json`.

**Architect sign-off (ADR-004 choice 7): PENDING.** Not yet recorded. The reviewer adds name and date here:
`Signed off by: ______  Date: ______`

All hashing over JSON uses RFC 8785 JCS (`buddyai-common` `Jcs`/`CanonicalJson`, CLAUDE.md rule 3). Digest text form is `sha256:<64 lowercase hex>` (`Sha256Digest`). Integers are JSON integers (epoch millis fit in 2^53).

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
- **KEK wrap AAD:** JCS `{"keyId","subjectId","v":1}`. SPI `KeyEncryptionKeyProvider` (package `...core.audit.spi`) exactly as in ADR-007 §2. P1 ships only an in-memory test provider (test scope). No KEK from file, env or config.
- **`NEVER_LOG` redaction** (before encryption). The producer names fields as RFC 6901 JSON Pointers. Each named value is replaced by `{"redacted":"NEVER_LOG","hmac":"hmac-sha256:<hex>"}`.
  - `redactKey = HKDF-SHA256(IKM = DEK, salt = 32 zero bytes, info = UTF-8 "buddyai/audit/redact/v1", L = 32)` (RFC 5869: `PRK = HMAC(salt, IKM)`, `T(1) = HMAC(PRK, info ‖ 0x01)`).
  - `hmac = HMAC-SHA256(redactKey, UTF-8(JCS(original value)))`.
  - A pointer that matches nothing is ignored. A pointer to the document root is rejected.

## 3. Event-type codes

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

`secret.*` events arrive in P2 through a core-app adapter and are added then.

## 4. Anchor statement (ADR-007 §4)

- Statement: JCS `{"v":1,"installId","seq","hash","recordedAt","signerKeyId"}`; `installId` and `signerKeyId` are ULIDs, `hash` is the head `hash` at `seq`.
- Signature: Ed25519 (JDK `Signature.getInstance("Ed25519")`) over the statement's UTF-8 bytes. `SignedAnchor` carries statement bytes and signature. A copy goes in `audit_anchors`.
- SPIs `AnchorSigner { keyId(); publicKey(); sign(byte[]) }` and `AnchorSink { publish(SignedAnchor); latest() }`.
- Schedule: after 100 appends, or 10 minutes after the first unanchored append, whichever first; one at clean shutdown; never without new appends.
- Verify: take the latest sink anchor with a valid signature. The local record at `anchor.seq` must exist with `hash == anchor.hash`, and the head must be at or after `anchor.seq`. Otherwise: truncation or rollback. A bad signature: forged anchor.
- P1 sink: `DirectoryAnchorSink`, one fsynced file per anchor, ideally on another disk. Limit (documented): on the same disk it catches accidental rollback, not a local attacker.

## 5. Lockdown and incident file (ADR-007 §5)

- Triggers and `kind` codes: `HASH_MISMATCH`, `LINK_BREAK`, `SEQ_GAP`, `PAYLOAD_DIGEST_MISMATCH`, `ANCHOR_MISMATCH`, `ANCHOR_ROLLBACK` (also truncation), `ANCHOR_FORGED`, `HEAD_MISMATCH` (during append), `UNWRAP_TAG_FAILURE`.
- Effect: `LockdownSwitch` (core-storage) makes every write unit throw `StorageLockedDownException`; reads work. `IntegrityStatus` is `VERIFYING`, `OK` or `LOCKED_DOWN`.
- Incident file: `~/.buddyai/data/integrity/incidents.jsonl`, one JCS line per incident, appended and fsynced, outside the database. Members: `v` (1), `incidentId` (ULID), `detectedAt` (epoch millis), `kind`, `firstBadSeq` (integer, optional), `detail` (string, no personal data). A closing line for an incident repeats the `incidentId` with `kind` `CLOSED`.
- Boot: blocking tail verify from the latest valid anchor to head (writes refused, budget 2 s); background full streamed verify at boot and every 24 h.
- Exit needs the owner: `IntegrityGuard.acknowledge(incidentId, Provenance)` accepts `TRUSTED_USER` only, needs a fresh passing full verify, closes the incident, appends `integrity.acknowledged` and writes a new anchor. An open incident survives restarts. A broken chain has no exit in P1.

## 6. Forget order (ADR-008 §1)

`forget_requests` state machine: `REQUESTED -> MEMORY_DELETED -> KEYS_DESTROYED -> ERASED -> DONE`; each step idempotent, resumable after a crash.
1. Memory hard delete (vectors zeroed first).
2. Audit, **one unit**: delete all `subject_keys` rows of the subject, append `subject.forgotten` under the `system` key with only the destroyed `keyId`s. Old records stay; payloads then throw `KeyDestroyedException`; the chain still verifies.
3. Physical erasure: `secure_delete=ON`, FTS5 `optimize`, `wal_checkpoint(TRUNCATE)` (PostgreSQL: `VACUUM` affected tables).
Forgetting `owner` or `system` is not in P1.

## 7. Checkpoint owner under Litestream (ADR-008 §2)

Litestream takes over WAL checkpointing on the replicated database (it holds a long read lock and runs its own checkpoints), so routine checkpoints belong to Litestream, not to BuddyAI.

The forget service (CP-P1-37) owns the one forced checkpoint, in step 3. `wal_checkpoint(TRUNCATE)` may return busy while Litestream reads, so the service retries with bounded backoff and keeps the request in `KEYS_DESTROYED` (not `ERASED`) until a checkpoint reports success. It never reports `DONE` early. CP-P1-38 tests this against a live Litestream and may amend this section; any change goes to the architect.

## 8. Golden vectors

`audit-golden.json` groups: `headerVectors` (header, canonical, hash, chain links), `aadVectors`, `kekWrapAadVectors`, `anchorStatementVectors`, `incidentLineVectors`, `redactionVectors` (DEK, derived key, pointer, replacement), `payloadVectors` (DEK, fixed nonce, AAD, stored bytes, digest). Each vector has `name`, `input` (JSON), `canonical` (its JCS string). `AuditGoldenFileTest` checks each parses and is JCS. `AuditHashGoldenTest` (CP-P1-26) and `PayloadCipherTest` (CP-P1-28) check the derived values.
