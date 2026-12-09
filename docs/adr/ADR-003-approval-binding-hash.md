# ADR-003: Approval binding hash

- Status: Accepted
- Date: 2026-12-09
- Owner: architect
- Implements: dev-foundation (`ApprovalBinding`, JCS, golden vectors), dev-approvals (P2 protocol, P3 WebAuthn), dev-policy (consume path)

## Context

A TIER_2 action must run only with exactly the arguments, plugin code and policy the owner saw and signed. Threats: argument swap after approval (TOCTOU), replay of an old approval, plugin upgrade between approval and execution, and a compromised surface showing one thing and submitting another. The approval must therefore be bound to a hash the approver's own key signs, recomputed at execution.

## Decision

### Binding object (exact field list)

The binding is a JSON object with exactly these 7 members, no others:

| Member | JSON type | Content and encoding |
|---|---|---|
| `toolName` | string | Fully qualified tool name `<pluginId>/<mcpToolName>`, e.g. `buddyai-connector-email/send_message`. Regex `^[a-z0-9][a-z0-9.-]{0,63}/[A-Za-z0-9_.-]{1,64}$`. |
| `canonicalArgs` | object | The tool call arguments as a JSON object (not a string), after schema validation. Defaults are materialised by the policy engine before binding; the executor sends exactly these args. |
| `pluginHash` | string | `sha256:` + 64 lowercase hex chars; the pinned hash of the plugin/connector that will execute (ADR-005). |
| `approvalId` | string | ULID, 26 chars, Crockford base32, uppercase. |
| `nonce` | string | 32 bytes from `SecureRandom`, base64url **without** padding (43 chars). |
| `expiresAt` | string | UTC instant, format `uuuu-MM-dd'T'HH:mm:ss'Z'` (second precision, no fraction, literal `Z`). |
| `approverPolicy` | object | `{"policyId": string, "acceptedFactors": [string...], "stepUpRequired": boolean}`; `acceptedFactors` is a non-empty array of `ApproverFactor` names, sorted ascending, no duplicates. |

### Hash

```
bindingHash = SHA-256( UTF-8( JCS(binding) ) )
```

- JCS is RFC 8785 as implemented in `buddyai-common` (`Jcs.canonicalize`).
- Textual form: `sha256:` + lowercase hex. Raw 32 bytes are what the approver signs.
- No BOM, no trailing newline.

### Signing

- WebAuthn passkey: the 32 raw bytes of `bindingHash` are the WebAuthn `challenge`. The server verifies the assertion (rpId, origin, user-verification flag required, signature counter) and that `clientDataJSON.challenge == base64url(bindingHash)`.
- Native key (Secure Enclave / Android Keystore): ECDSA P-256 / SHA-256 signature over the 32 raw bytes, key registered at pairing.
- The approver UI must render the human summary **and** the full canonical args from the request it received, and must compute the hash locally (PWA: WebCrypto + a JS JCS port; native: platform JCS) and sign its own computed value, never a server-provided hash. Mismatch = refuse to sign.

### Lifecycle rules

1. **Creation:** policy creates the request with a fresh `approvalId` and `nonce`, `expiresAt = now + ttl` truncated to seconds. Default TTL 5 minutes, maximum 15 minutes.
2. **Single use, atomic consume:** a granted approval is consumed with one conditional update, e.g. `UPDATE approvals SET state='CONSUMED', consumed_at=:now WHERE approval_id=:id AND state='GRANTED' AND expires_at > :now`. Exactly 1 row affected, or execution fails closed. Same statement shape on SQLite (single writer queue) and PostgreSQL.
3. **Recompute at execution:** immediately before dispatch the executor rebuilds the binding from the stored request fields, the args it is about to send, and the *currently loaded* plugin's pinned hash, recomputes the hash, and compares in constant time with the granted hash. Any mismatch: fail closed, audit `APPROVAL_HASH_MISMATCH`, do not consume.
4. **Edits invalidate:** any change to args (including whitespace inside string values), tool, plugin version or policy yields a different hash. An edited proposal needs a **new** request (new `approvalId`, new `nonce`). Requests are never mutated.
5. **Expiry:** checked against the server clock at consume time. No grace period. Expired requests move to `EXPIRED`.
6. **Denial and withdrawal** are terminal.
7. **Order of checks at execution:** state GRANTED → not expired → signature valid for factor in `approverPolicy` → recomputed hash equal → atomic consume → dispatch.

### Standing approvals

- Time-boxed: `validFrom`/`expiresAt`, default 7 days, maximum 90 days.
- Template-bound: bound to one `toolName`, one `pluginHash`, an `argsConstraint` (JSON Schema 2020-12 the args must satisfy) and an `approverPolicy`. Optional `maxUses`.
- Signed once over its own binding: `SHA-256(JCS({standingApprovalId, toolName, argsConstraint, pluginHash, validFrom, expiresAt, maxUses, approverPolicy}))` with the same encodings as above (`maxUses` is an integer or `null`).
- Revocable at any time; revocation is checked at every use.
- Each use records a row in `standing_approval_uses` keyed by the proposal's idempotency key; uses are counted atomically against `maxUses`.
- A plugin upgrade (new `pluginHash`) invalidates all standing approvals for that plugin.
- `home.lock` / `home.alarm` (step-up) are never satisfiable by standing approvals.

## Worked example

Input (see contracts-spec vector **V4** for the exact canonical string and hash):

```json
{
  "toolName": "buddyai-connector-email/send_message",
  "canonicalArgs": {
    "to": ["alice@example.com"],
    "subject": "Lunch on Friday?",
    "body": "Hi Alice, are we still on for 12:30? – J",
    "draftId": "01JF8Z5Q4N3XKJ2M7V9T6RWBCE"
  },
  "pluginHash": "sha256:e9163c0e59856859af5443317d4465aa57b3bea6ef6b47b76011e321865063e7",
  "approvalId": "01JF8Z5Q4N3XKJ2M7V9T6RWBCD",
  "nonce": "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8",
  "expiresAt": "2026-12-09T10:20:00Z",
  "approverPolicy": {
    "policyId": "owner-strong",
    "acceptedFactors": ["NATIVE_DEVICE_KEY", "WEBAUTHN_PASSKEY"],
    "stepUpRequired": false
  }
}
```

- `bindingHash` = `sha256:bb2767776268fc2c92c5d00fd69e21dd4d865150eee791d66083b271681aeb9e`
- Changing only `subject` to `"Lunch on Saturday?"` gives `sha256:72127ae8da51f0fbdabdcf6ed3d9bfa688842ab2caedf5944e785810183f1fdf` (V5).
- Changing only the nonce (bytes 1..32) gives `sha256:a5794d42a45e793ee6821607dc2f351710750f496612cb439f762724d9e3a849` (V6).

(`nonce` here is bytes 0x00..0x1f; `pluginHash` is SHA-256 of an arbitrary example string. Both are test values only.)

## Consequences

- Approver devices need a JCS implementation; the PWA and native apps must pass the same golden vectors.
- Floats in args are canonicalised with ES6 number rules; connectors should prefer strings or integers for money and IDs.
- Re-approval is needed after any edit or plugin upgrade, which is intended friction.
- Second-precision `expiresAt` keeps the encoding unambiguous across languages.

## Alternatives considered

- **Hash over a Java-serialised or Jackson-default string.** Rejected: not stable across languages and library versions (CLAUDE.md rule 3).
- **HMAC with a server key instead of approver signature.** Rejected: a compromised server could mint approvals.
- **Embedding args as a canonical string inside the binding.** Rejected: double escaping, harder for approver UIs; JCS handles nested objects.
- **Epoch-millis `expiresAt`.** Viable; rejected for readability on approver screens and in audit.
- **Server sends the hash for the device to sign.** Rejected: the device must compute what it signs.

## Choices made (owner review)

1. `toolName` format `<pluginId>/<mcpToolName>`.
2. Hash strings use the `sha256:<hex>` prefix form everywhere in JSON.
3. Nonce = 32 bytes, base64url without padding.
4. `expiresAt` at second precision; default TTL 5 min, max 15 min.
5. `approverPolicy` shape `{policyId, acceptedFactors, stepUpRequired}`; factors `WEBAUTHN_PASSKEY`, `NATIVE_DEVICE_KEY`.
6. Standing approvals: default 7 days, max 90 days, optional `maxUses`, own signed binding.
7. No version/domain-separation member in the binding (kept to the approved 7 fields). If the owner wants future-proofing, add `"v":1` before CP-P0-07 starts, because it changes golden vectors V4–V7.
8. JCS is implemented in-house in `buddyai-common` (number formatting from JDK ≥ 19 shortest `Double.toString`, re-laid out per ES6), not via a third-party library; integer literals beyond ±(2^53−1) are rejected so args never lose precision silently. Golden vectors in contracts-spec §10.
