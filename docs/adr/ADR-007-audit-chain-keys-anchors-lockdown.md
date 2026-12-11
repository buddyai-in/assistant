# ADR-007: Audit chain: record format, keys, append API, anchors and lockdown

- Status: Accepted
- Date: 2026-12-09
- Owner: architect
- Implements: dev-audit (CP-P1-24..34), dev-memory (CP-P1-23); P2 dev-secrets, dev-policy; P3 dev-orchestrator, dev-surfaces; P4 dev-edge
- Resolves: core-platform-P1 NA-2, NA-5, NA-7, NA-8. Details ADR-004 choice 7.

## Context

ADR-004 fixed a hash chain with per-record AES-256-GCM payloads under per-subject data keys wrapped by a broker-held master key. The secret broker arrives in P2 and the device agent in P4, but P1 has to ship the chain, its verifier, anchors and the lockdown behaviour now, without putting a key in env, config or a file (CLAUDE.md rule 5).

## Decision

### 1. Record header (binding input for `docs/specs/audit-spec.md`, CP-P1-24)

`hash = SHA-256(JCS(header))`. The header is a JSON object with exactly these members:

| Member | Value |
|---|---|
| `v` | `1` |
| `seq` | integer, 1-based, no gaps |
| `eventId` | ULID, unique |
| `eventType` | catalogue code string (§3) |
| `recordedAt` | integer epoch millis, from the injected `InstantSource` |
| `observedAt` | integer epoch millis, from the entry's provenance (contracts-spec ruling 12) |
| `keyId` | ULID of the data key that encrypted the payload |
| `payloadDigest` | `"sha256:<hex>"` over the stored payload bytes (`nonce ‖ ciphertext ‖ tag`) |
| `prevHash` | `"sha256:<hex>"` of the previous header; for `seq` 1, 64 zeros |

The header has **no subject id**. Only `keyId` is stored, and only `subject_keys` maps keys to subjects. After a forget that mapping row is gone (ADR-008).

### 2. Keys and cipher (NA-2)

- **Subject** = the person whose personal data a payload may contain. It is one of `owner`, `system` (no personal data), or the ULID of a person entity in memory. A record has exactly one subject. If an event concerns the owner and another person, the subject is the other person, so forgetting that person shreds it. If an event concerns several other people, the producer writes one record per person, or puts only memory ids in the payload.
- **DEK:** random AES-256 per subject, stored wrapped in `subject_keys(key_id, subject_id, kek_id, wrapped_dek, created_at)` in the same database. A subject gets a new `keyId` after 2^31 records under one DEK (the GCM random-nonce limit with margin).
- **Payload cipher:** AES-256-GCM, a random 96-bit nonce per record, a 128-bit tag. AAD = UTF-8 of JCS `{"eventId","eventType","keyId","seq","v":1}`.
- **KEK interface** (core-audit, `in.buddyai.assistant.core.audit.spi`):
  ```java
  public interface KeyEncryptionKeyProvider {
    String currentKekId();
    byte[] wrap(String kekId, byte[] dek, byte[] aad);     // aad = JCS {"keyId","subjectId","v":1}
    byte[] unwrap(String kekId, byte[] wrapped, byte[] aad);
  }
  ```
  The provider does the wrapping, so in P2 the KEK never leaves the broker.
- **P1 KEK source: none in production.** P1 ships only an in-memory test provider (test scope). No KEK from a file, env var or config, ever. Nothing in P1 runs outside tests, because core-app wiring is P3.
- **`NEVER_LOG` fields:** the producer names them by JSON Pointer. Before encryption, each one is replaced by `{"redacted":"NEVER_LOG","hmac":"hmac-sha256:<hex>"}`, keyed with `HKDF-SHA256(DEK, info="buddyai/audit/redact/v1")`. This refines ADR-002's "digest". A plain digest of an OTP or PIN can be brute-forced, and a DEK-keyed HMAC also stops being linkable once the subject is shredded.

### 3. Append API and event catalogue (NA-5) — no contracts change

Exported package `in.buddyai.assistant.core.audit.api`:

```java
public interface AuditLog {
  AuditReceipt append(Tx tx, AuditEntry entry);  // inside the caller's unit of work (atomic with the change)
  AuditReceipt append(AuditEntry entry);         // own unit of work
}
public record AuditEntry(AuditEventType type, SubjectRef subject, Instant observedAt,
                         @Nullable Ulid correlationId, CanonicalJson payload, Set<String> neverLogPointers) {}
public record AuditReceipt(long seq, Ulid eventId, Sha256Digest hash) {}
public sealed interface SubjectRef { /* owner(), system(), entity(Ulid) */ }
public enum AuditEventType { /* each constant has a stable code(), e.g. "memory.fact.written" */ }
```

- Payloads hold **metadata only**: ids, hashes, states, capability ids. No message bodies. The canonical payload is at most 16 KiB.
- `event_type` is stored as `TEXT` without a `CHECK`. Java rejects unknown types on append, so adding a type is a code change, not a migration. The P1 catalogue covers fact written, proposed, promoted and rejected; approval created, granted, denied, withdrawn, consumed and expired (the archive record carries the binding hash and final state); standing approval used, revoked and invalidated; subject forget requested and subject forgotten; integrity lockdown and acknowledged. dev-audit lists the codes in audit-spec.
- **Contracts stay unchanged.** In P1 every caller is a core module that may depend on core-audit (memory; security in P2). The secret broker (ADR-002 decision 6) runs out of process. It sends metadata over its IPC to core, and a core-app adapter appends `secret.*` events in P2. The broker never depends on core-audit or on an audit type in contracts. A contracts `AuditSink` would be added only if a non-core module had to append in process, and none is known.

### 4. Anchors (NA-7)

- **Algorithm:** Ed25519 (JDK `Signature.getInstance("Ed25519")`).
- **Anchor statement:** JCS `{"v":1,"installId","seq","hash","recordedAt","signerKeyId"}`. The signature covers its UTF-8 bytes. A copy is kept in `audit_anchors`.
- **SPIs** (core-audit `spi`): `AnchorSigner { String keyId(); PublicKey publicKey(); byte[] sign(byte[] statement); }` and `AnchorSink { void publish(SignedAnchor a); Optional<SignedAnchor> latest(); }`.
- **Schedule:** an anchor after 100 appends, or 10 minutes after the first unanchored append, whichever comes first; plus one at clean shutdown. No anchor without new appends.
- **Verification:** take the latest sink anchor with a valid signature. The local record at `anchor.seq` must exist and its hash must equal `anchor.hash`, and the local head must be at or after `anchor.seq`. Otherwise it is truncation or rollback. An anchor with an invalid signature is a forged-anchor incident.
- **P1 implementations:** a test signer (in-memory key) and `DirectoryAnchorSink`, which writes one file per anchor and fsyncs it. This directory is the P1 stand-in for the second device and should point at another disk or mount. On the same disk it catches accidental rollback, such as restoring an old copy, but not a local attacker. This limit is documented, not hidden.

### 5. Lockdown (NA-8)

- **Triggers:** verifier failure (hash, link, `seq` gap, payload digest); anchor mismatch, truncation or rollback; forged anchor; chain-head mismatch during append; a `subject_keys` unwrap failing its GCM tag check.
- **Effect:** `LockdownSwitch` (core-storage) is set. Every write unit, memory and audit alike, throws `StorageLockedDownException`; reads work. `IntegrityStatus` ∈ {`VERIFYING`, `OK`, `LOCKED_DOWN`} is exposed, with the open incident.
  - P2 policy: `LOCKED_DOWN` means deny `TIER_1` and `TIER_2`, and approvals cannot be granted or consumed; `TIER_0` reads are allowed.
  - `SAFETY_REFLEX` is unaffected (it runs in Home Assistant).
  - P3: a `CRITICAL` notification goes to the owner.
- **Recording:** one JCS line per incident in `~/.buddyai/data/integrity/incidents.jsonl`, appended and fsynced, **outside** the database, because the database is suspect and read-only. Fields: `v, incidentId, detectedAt, kind, firstBadSeq?, detail`.
- **Boot verify:** a blocking **tail verify** from the latest valid anchor to the head (status `VERIFYING`, writes refused, budget ≤ 2 s at the anchor interval above). Then a **full streamed verify** runs in the background, at boot and every 24 h, while writes continue. A failure from either sets lockdown.
- **Exit always needs the owner.** An open incident keeps the system locked across restarts, even if a later verify passes (for example, after a restore). `IntegrityGuard.acknowledge(incidentId, Provenance)` accepts only `TRUSTED_USER` provenance. It works only if a fresh full verify passes, and either the anchor check passes or the incident is a rollback or truncation the owner accepts. It closes the incident line, appends an `integrity.acknowledged` event and writes a new anchor. If the chain itself stays broken (mid-chain tamper with no clean backup), there is **no exit in P1**.

## Consequences

- P1 cannot run in production. That is intended: core-app does not exist until P3, and the broker-backed KEK and signer come in P2.
- Lockdown is strict: a lagging replica restore needs an owner acknowledgment.
- Records that mention several people get split, or carry ids instead of data.

## P2+ follow-ups (named owners)

- **P2, dev-secrets with dev-audit:** a broker-backed `KeyEncryptionKeyProvider` and `AnchorSigner`. Keys are non-exportable; wrap, unwrap and sign are broker operations. The adapter lives in core-app, so core-audit gains no secret-client dependency. KEK rotation re-wraps DEKs. The broker's `secret.*` audit events go over the broker IPC.
- **P2, dev-policy:** `IntegrityStatus` gates tiers as in §5.
- **P3, dev-orchestrator / dev-surfaces:** wire `IntegrityGuard` at boot. core-app refuses to start without a broker-backed KEK provider and signer. Acknowledge UI/CLI with step-up. `CRITICAL` lockdown notification. ADR "seal and start a new chain epoch" for unrecoverable tamper.
- **P4, dev-edge:** a device-agent `AnchorSink` on the paired second device (publish and latest over the mesh), replacing the directory sink. The signer's public key is pinned on that device at pairing.

## Owner to confirm (P1 proceeds on this default)

1. The "second device" that holds the audit anchors is your laptop or desktop running the device agent, once pairing exists in P4. Until then, P1 uses a folder that should be on a different disk.

## Amendment 1 (2026-12-10): rulings on audit-spec CP-P1-24

Review of `docs/specs/audit-spec.md` and `audit-golden.json` on branch `core-platform/CP-P1-24-26-28-audit-primitives`. All golden vectors were recomputed independently (JCS, header hashes and links, HKDF key, HMAC, AES-GCM decrypt, payload digest) and match. These rulings bind the spec; where the spec differs, this amendment wins.

1. **Event-type codes: accepted** as listed in audit-spec §3. Grammar: lowercase dot-separated segments, each `[a-z][a-z0-9_]*`. Codes are stable once released and are never reused.
   - **Gap fixed:** ADR-003 requires auditing `APPROVAL_HASH_MISMATCH` on the consume path. Code `approval.hash_mismatch` is reserved now and listed in audit-spec §3. The constant is added with the P2 consume path (dev-policy), not in P1.
2. **Incident `kind` codes: accepted** (`HASH_MISMATCH`, `LINK_BREAK`, `SEQ_GAP`, `PAYLOAD_DIGEST_MISMATCH`, `ANCHOR_MISMATCH`, `ANCHOR_ROLLBACK`, `ANCHOR_FORGED`, `HEAD_MISMATCH`, `UNWRAP_TAG_FAILURE`). `ANCHOR_ROLLBACK` covers truncation.
3. **`CLOSED` line: accepted with a different shape.** A closing line is not an incident and must not reuse `detectedAt`. It has exactly `{"v":1,"incidentId","kind":"CLOSED","closedAt","ackSeq"}`, where `closedAt` is epoch millis and `ackSeq` is the `seq` of the `integrity.acknowledged` record. Reading rules:
   - An incident is open until a `CLOSED` line with its `incidentId` follows it.
   - A line that does not parse, or has an unknown `kind` or `v`, counts as an open incident (fail closed). A torn last line after a crash therefore keeps lockdown on until the owner acknowledges it.
4. **HKDF salt = 32 zero bytes: accepted.** RFC 5869 §2.2 defines an absent salt as HashLen zero bytes, so this is the same as "no salt". The spec states that equivalence.
5. **`NEVER_LOG` pointer that matches nothing: rejected, not ignored.** A missed pointer usually means a typo or a renamed field, and the value then sits in clear in the payload. `append` throws `IllegalArgumentException` and nothing is written. Also rejected: the root pointer, the `-` array token, and two pointers where one is a prefix of the other (the order of redaction would change the HMAC). Producers pass pointers only for fields present in that payload.
6. **Anchor verification** also checks that the statement's `installId` equals the local install id and that `signerKeyId` equals the pinned signer's `keyId`. A mismatch is `ANCHOR_FORGED`.
7. **Acknowledge condition** is the full rule from §5, not a shortened one: a fresh full verify passes, **and** either the anchor check passes or the incident is `ANCHOR_ROLLBACK` and the owner accepts it.
8. **Text encodings:** `sha256:` and `hmac-sha256:` values are lowercase hex only. Uppercase is rejected when parsing.

### Sign-off line for audit-spec (paste once required changes R1–R9 in the review are merged)

`Signed off by: architect (ADR-007 Amendment 1, ADR-008 Amendment 1)  Date: 2026-12-10`

## Amendment 2 (2026-12-10): `correlationId` lives in the encrypted payload

Raised by dev-audit on CP-P1-29: §3 lists `correlationId` on `AuditEntry`, but audit-spec has no header member or column for it.

**Ruling: option (a).** The correlation id is stored only inside the encrypted payload. The header, the `audit_events` columns, the migrations and the golden vectors do not change. A header or column (option b) and dropping it (option c) are rejected.

Reasons:
- **Forget.** A correlation id links a trigger, its plan, its approval and its execution, and those records often have different subjects (owner and another person). A cleartext id would keep a forgotten person's records linkable to the owner's records after their key is destroyed. Inside the payload, the link goes away with the key. This is the same reason the header has no subject id (§1).
- **Querying.** The audit chain is evidence, not the index. The P3 activity log decrypts the payloads it shows anyway, so it groups by correlation id after decrypting, over a bounded time or `seq` window. Live lookups by correlation id (the orchestrator's plan and approval state) use the orchestrator's own operational tables, not the audit log.
- **Needed in P3.** Dropping it would make P3 add it back later with a migration.

Binding rules (audit-spec §2 is updated to match):
1. `AuditEntry` has the component `@Nullable Ulid correlationId` (`in.buddyai.assistant.common.id.Ulid`), as §3 already shows. `null` means the event has no flow.
2. The payload must be a JSON object. The producer's payload must not contain a top-level member `correlationId`; if it does, `append` throws `IllegalArgumentException` and nothing is written.
3. Order in `append`: redact `NEVER_LOG` pointers against the producer's payload; then, if `correlationId` is not null, add the top-level member `"correlationId":"<ULID>"`; then JCS, check the 16 KiB limit, and encrypt. A pointer cannot target `/correlationId`, because it would match nothing and is rejected under Amendment 1 ruling 5.
4. When `correlationId` is null, the member is absent (not `null`).
5. Decrypting a record gives back the correlation id from the payload. A record whose key is destroyed has none.

## Amendment 3 (2026-12-11): the exported API surface of core-audit

Raised by the tl-core-platform review of CP-P1-30 (branch `core-platform/CP-P1-30-audit-api`, a94abca), which adds ArchUnit rule 9 `rule9AuditInternalsOnlyViaApi` in `tests/buddyai-architecture-tests`. §3 names one exported package but does not say who may use the others, where the §5 integrity types live, or how core-memory reaches the audit side of a forget (ADR-008 §1 step 2). This amendment settles all three. Where §3 or §5 differ, this amendment wins.

### Ruling 1: `core.audit.api` is the only exported package (rule 9)

- Classes outside `in.buddyai.assistant.core.audit..`, `in.buddyai.assistant.core.app..` and `in.buddyai.assistant.tests..` may depend only on `in.buddyai.assistant.core.audit.api` (and its subpackages, of which there are none). `chain`, `keys`, `crypto`, `anchor`, `spi` and the jOOQ `db` package are internal.
- **Exempt:** core-app, because the P2 broker-backed `KeyEncryptionKeyProvider` and `AnchorSigner` adapters and the P4 mesh `AnchorSink` adapter live there and implement `spi` types; and `tests/*`, because conformance and red-team tests tamper with internals on purpose.
- **Not exempt:** every other module, core-security and core-memory included. ADR-001 lets them depend on the core-audit *artifact*; rule 9 narrows that to the *package*. It is stricter than ADR-001, and both apply.
- Rule 9 is ArchUnit-only. maven-enforcer works per artifact and cannot express it.
- Adding a type to `core.audit.api`, or a new exported package, is an architect decision recorded as an amendment here, the same as for `buddyai-contracts`.
- Consequence: an exception thrown across the boundary must be an `api` type or a JDK, common, contracts or core-storage type. `KeyDestroyedException` and `KeyUnwrapException` stay in `keys` because no caller outside core-audit sees them in P1. When a read API arrives (the P3 activity log), its exceptions move to or are declared in `api` in that amendment.

**Accepted as the TL ruled.**

### Ruling 2: integrity types in `api` (CP-P1-34)

Nothing is re-exported now. CP-P1-34 adds to `core.audit.api`:

```java
public enum IntegrityStatus { VERIFYING, OK, LOCKED_DOWN }

public enum IntegrityWarning { SINK_UNAVAILABLE, NO_ANCHOR, VERIFY_INCONCLUSIVE }

public record IntegrityIncident(String incidentId, String kind,
                                @Nullable Long firstBadSeq, @Nullable Instant detectedAt) {}

public enum AcknowledgeOutcome {
  ACKNOWLEDGED, NOT_FOUND, ALREADY_CLOSED, REFUSED_PROVENANCE,
  VERIFY_FAILED, ANCHOR_CHECK_FAILED, INCONCLUSIVE
}

public interface IntegrityGuard {
  IntegrityStatus status();
  List<IntegrityIncident> openIncidents();     // in file order; empty when none is open
  Set<IntegrityWarning> warnings();            // health/ops only, never lockdown
  AcknowledgeOutcome acknowledge(String incidentId, Provenance provenance);
}
```

Internal (not exported): `AuditIntegrityGuard` (the implementation, plus its boot and schedule entry points, which only core-app calls), `VerificationResult`, `ChainVerifier`, `IncidentLog`, `AnchorVerifier` and its result type.

Adjustments to the TL ruling, with reasons:

1. **`warnings()` is added; `IntegrityStatus` stays three values.** The CP-P1-33 review put a health/ops WARNING "in IntegrityStatus" for `SINK_UNAVAILABLE` and for `NO_ANCHOR` while `audit_anchors` has rows. A fourth status value would make policy (P2) handle a state that must not change tier gating. Warnings go in a separate set. `VERIFY_INCONCLUSIVE` covers the CP-P1-31 ruling: 3 consecutive inconclusive background verifies, or no conclusive verify inside the window.
2. **`incidentId` and `kind` are strings, `detectedAt` is nullable.** Amendment 1 ruling 3 says a line that does not parse, or has an unknown `kind` or `v`, is an open incident. Such a line has no trustworthy id, kind or time, but the owner must still be able to acknowledge it. Rule: a well-formed line's `incidentId` is its ULID string and `kind` its code. An unreadable line at 1-based line number `n` is reported as `incidentId = "line-<n>-<first 16 hex of SHA-256 of the raw line bytes>"`, `kind = "UNREADABLE"`, `firstBadSeq` and `detectedAt` null. Its `CLOSED` line carries that id. The id is derived, so no write happens on read and it is the same across restarts. dev-audit adds `UNREADABLE` to audit-spec's incident kinds as a reader-only kind (never written as a `kind`).
3. **`acknowledge` returns `AcknowledgeOutcome` and does not throw** for the expected refusals, so the P3 UI can tell the owner why. `REFUSED_PROVENANCE` is anything other than `TRUSTED_USER`. `VERIFY_FAILED` means the fresh full verify found tampering, which also records a new incident. `INCONCLUSIVE` means the verifier hit its pass limit (CP-P1-31 ruling); nothing changes and the owner retries. Calling `acknowledge` on an `ANCHOR_ROLLBACK` incident is the owner's acceptance of the rollback (Amendment 1 ruling 7). Status returns to `OK` only when no incident is open.
4. **P2 policy reads `VERIFYING` as not `OK`.** It denies `TIER_1` and `TIER_2` exactly as for `LOCKED_DOWN` (fail closed). §5 only named `LOCKED_DOWN`.

CP-P1-34 acceptance adds a rule 9 **good** fixture: a class in `core.security` that uses only `IntegrityGuard`, `IntegrityStatus` and `IntegrityIncident` passes rule 9, and a **bad** fixture where the same class uses `chain.VerificationResult` fails it.

### Ruling 3: the forget port `SubjectForgetter` (CP-P1-35)

```java
package in.buddyai.assistant.core.audit.api;

public interface SubjectForgetter {
  /** Destroys every data key of the subject and records subject.forgotten, in the caller's unit. */
  List<Ulid> forget(Tx tx, SubjectRef subject);
}
```

It is not a bare key destroyer. ADR-008 §1 step 2 requires the key deletion and the `subject.forgotten` record in one unit, and a separate "destroy keys" call would let a caller commit one without the other. Behaviour:

- Accepts only `SubjectRef.Entity` in P1. `owner()` and `system()` throw `IllegalArgumentException` and nothing is written (ADR-008 §1).
- Deletes every `subject_keys` row of the subject.
- Appends exactly one `subject.forgotten` record under the `system` key. The payload is `{"keyIds":[...]}`: the destroyed key ids in ascending order, nothing else. It carries **no subject id**: putting the entity ULID next to the key ids would re-link the shredded records to the person, which §1 and Amendment 2 avoid. No `correlationId` either.
- Returns the destroyed key ids. When the subject has no keys left, it still appends the record with an empty list. That only happens on a second, separate forget request, never on a resume (next point).
- Runs in the caller's `Tx`, which must be `Durability.FULL`, like `AuditLog.append(Tx, …)`. CP-P1-36 commits it together with the `forget_requests` transition to `KEYS_DESTROYED`. A crash before that commit rolls back all three, and the resume runs it once more. A crash after it finds `KEYS_DESTROYED` and skips it. So forget resumes with no duplicate event.
- Under lockdown it throws `StorageLockedDownException` like any write.

**Accepted as the TL ruled**, with the payload shape, the empty-list case and "no subject id" made explicit.

CP-P1-35 acceptance adds a rule 9 **good** fixture (a `core.memory` class uses `SubjectForgetter`) and a **bad** fixture (a `core.memory` class uses `keys.SubjectKeyStore`).

### Ruling 4: core-security uses `append(entry)` only (note for tl-security)

`AuditLog.append(Tx, …)` takes `in.buddyai.assistant.core.storage.Tx`, and core-security may not depend on core-storage (ADR-001 Amendment 4, ADR-006). core-security can therefore only call `append(entry)`, which runs in its own unit. If P2 needs a state change and its audit record to be atomic (approval granted, consumed, expired), the state change belongs in a core-memory service that owns those tables (memory V4) and appends with `append(tx, …)` in its own unit. core-security calls that service. No `Tx` abstraction is added to `api` for this. **Accepted as the TL ruled.**

### Consequences

- Rule 9 now lists the full surface. Any new export goes through this ADR.
- The integrity and forget types are exported only once CP-P1-34 and CP-P1-35 merge. Until then, callers outside core-audit have nothing to use, which is correct: P1 has none.
