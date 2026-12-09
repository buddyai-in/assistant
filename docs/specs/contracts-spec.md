# buddyai-contracts API specification (P0, frozen)

- Status: Signed off by architect, 2026-12-09
- Implementer: dev-foundation (tasks CP-P0-03 .. CP-P0-09)
- Change control: any change to a public type here needs an ADR (CLAUDE.md)
- Related: ADR-001 (layout), ADR-002 (trust/privacy/tiers), ADR-003 (binding hash), ADR-005 (manifest, catalog), orchestrator-ports-spec.md

## 0. Conventions (apply to every type)

1. All value types are `public record`s (implicitly final) or `enum`s; hierarchies are `sealed interface`s. No setters, no mutable public state.
2. **Validation in compact constructors.** Null where not allowed → `NullPointerException` via `Objects.requireNonNull(x, "<field>")`. Any other invariant violation → `IllegalArgumentException` with a message naming the field. No partially valid instances can exist.
3. Collections are defensively copied with `List.copyOf` / `Set.copyOf` / `Map.copyOf` (rejects null elements). Where JSON order matters the constructor sorts (stated per type).
4. Nullable components are annotated `@org.jspecify.annotations.Nullable`; everything else is non-null. The module is `@NullMarked`.
5. Strings: "non-blank" means `!s.isBlank()`. Lengths are counted in UTF-16 `char`s (`String.length()`).
6. Time: `java.time.Instant`. Where the spec says *second precision*, the constructor rejects `getNano() != 0`.
7. JPMS module `in.buddyai.assistant.contracts`; `requires transitive in.buddyai.assistant.common; requires transitive com.fasterxml.jackson.annotation; requires static org.jspecify;`. Exports every package below. Additionally `opens in.buddyai.assistant.contracts.approval to tools.jackson.databind;` (the non-public `ApprovalBinding` `@JsonCreator`); no other `opens`.
8. **Jackson:** contracts declare Maven dependencies only on `buddyai-common`, `jackson-annotations` and `jspecify`; no direct dependency on `jackson-databind` (amended 2026-12-09). Databind *types* that `buddyai-common`'s public API already exposes (`JsonNode` via `CanonicalJson.toTree()`/`of(JsonNode)`, reached through common's `requires transitive tools.jackson.databind`) may be used read-only in contracts code, e.g. `ApprovalBinding.fromCanonicalJson`. Contracts must never construct or configure an `ObjectMapper`/`JsonMapper`, and no databind type may appear as a record component or in a public signature of contracts. Serialization is done with Jackson 3 (`tools.jackson.databind`) configured by `in.buddyai.assistant.common.json.BuddyJson.mapper()`:
   - record components map to camelCase properties of the same name;
   - enums serialize as their `name()` unless a `@JsonProperty` on the constant says otherwise (only `Platform`, `TosRisk`, `HealthCheckType`);
   - `Instant` as ISO-8601 string in UTC with `Z` (Jackson 3 default: dates not as timestamps);
   - `FAIL_ON_UNKNOWN_PROPERTIES = true`, `FAIL_ON_NULL_FOR_PRIMITIVES = true`, `STRICT_DUPLICATE_DETECTION = true`;
   - nullable fields are written as explicit `null` (`JsonInclude.Include.ALWAYS`) so round trips are exact; **exception — manifest types** (`CapabilityDeclaration`, `HealthCheckSpec`, `SecretRequirement`, `PluginManifest`, package `plugin`): their JSON form *is* the manifest JSON Schema (connector-spi-spec §2), so member names follow the schema and absent optionals are **omitted** (`JsonInclude.Include.NON_NULL` on the component), never written as `null` (the schema rejects explicit `null`). On read, an absent member maps to `null`. Round trips of schema-valid manifests stay exact;
   - deserialization goes through the canonical constructor (records), so invariants always run.
9. Every type has a Jackson round-trip test (`serialize → deserialize → equals`) and one test per invariant.

## 1. buddyai-common surface used by contracts

dev-foundation implements these first (CP-P0-03/04). Signatures are binding.

```java
package in.buddyai.assistant.common.json;
public final class Jcs {                       // RFC 8785
  public static String canonicalize(String json);          // parse + canonicalize; throws JcsException
  public static String canonicalize(tools.jackson.databind.JsonNode node);
  public static byte[] canonicalUtf8(String json);
}
public final class JcsException extends IllegalArgumentException { ... }
public record CanonicalJson(String value) {     // value is already canonical; ctor checks Jcs.canonicalize(value).equals(value)
  public static CanonicalJson of(String anyJson);           // canonicalizes
  public static CanonicalJson of(tools.jackson.databind.JsonNode node);
  public boolean isObject();
  public tools.jackson.databind.JsonNode toTree();          // fresh copy each call
  public byte[] utf8();
  // Jackson: @JsonValue @JsonRawValue on value(); @JsonCreator(DELEGATING) from JsonNode
}
public final class BuddyJson { public static tools.jackson.databind.json.JsonMapper mapper(); }

package in.buddyai.assistant.common.hash;
public record Sha256Digest(byte[] bytes) {      // exactly 32 bytes; equals/hashCode by content; bytes() returns a copy
  public static Sha256Digest parse(String text);            // "sha256:" + 64 lowercase hex
  public String toString();                                 // "sha256:<hex>"
  public boolean constantTimeEquals(Sha256Digest other);    // MessageDigest.isEqual
  // Jackson: string form
}
public final class Sha256 {
  public static Sha256Digest of(byte[] data);
  public static Sha256Digest ofCanonical(CanonicalJson json); // SHA-256 over json.utf8()
}

package in.buddyai.assistant.common.id;
public record Ulid(String value) implements Comparable<Ulid> { // ^[0-7][0-9A-HJKMNP-TV-Z]{25}$
  public static Ulid next(java.time.InstantSource clock, java.util.random.RandomGenerator rng); // monotonic within a ms
  public static Ulid parse(String s);
  public java.time.Instant timestamp();
  // Jackson: string
}

package in.buddyai.assistant.common.time;
// No custom Clock interface: inject java.time.InstantSource everywhere.
public final class MutableInstantSource implements java.time.InstantSource { ... } // test helper, in common test-jar
// The test-jar is managed in buddyai-bom (artifactId buddyai-common, <type>test-jar</type>, version ${project.version});
// consumers declare it with <type>test-jar</type> and <scope>test</scope> only.

package in.buddyai.assistant.common.result;
public sealed interface Result<T, E> { record Ok<T,E>(T value) ...; record Err<T,E>(E error) ...; }
```

**JCS rules dev-foundation must implement (RFC 8785):**
- Parse with duplicate-key detection; duplicate keys → `JcsException`.
- Strings: escape only `"`, `\`, and U+0000..U+001F (`\b \t \n \f \r` short forms, others `\u00xx` lowercase hex). Everything else, including U+0080 and non-BMP, is emitted as raw UTF-8. Lone surrogates → `JcsException`.
- Object members sorted by key compared as **UTF-16 code unit** sequences (`String.compareTo` in Java does exactly this).
- Numbers: IEEE-754 double, ES6 `Number.prototype.toString` formatting. Implementation: take the shortest round-trip digits from `Double.toString` (JDK ≥ 19 guarantees shortest), then place the decimal point per ES6 (plain notation for 1e-6 ≤ |x| < 1e21, otherwise `d.ddde±n`). `-0` → `0`. NaN/Infinity impossible from JSON.
  - **Two-digit correction (accepted 2026-12-09):** `Double.toString` always emits at least two significant digits and then picks the closest such value (e.g. `Double.MIN_VALUE` → `4.9E-324`), whereas ES6 picks the fewest digits. So when the JDK digit string has exactly 2 significant digits, try the 1-digit candidates (closest to the 2-digit value first, i.e. round-half-up of the second digit, then the other neighbour; `9`→`10` carries into the exponent) and use the first one that parses back to the same double. Longer JDK outputs are already shortest and are used unchanged. Required test: `5e-324` canonicalizes to `5e-324` (ES6 `JSON.stringify(5e-324)`), not `4.9e-324`.
- I-JSON guard: integer literals with absolute value > 2^53−1 → `JcsException` (prevents silent precision loss in args).
- No whitespace; output UTF-8 without BOM.

## 2. Package `in.buddyai.assistant.contracts.trust`

```java
public enum TrustLevel { UNTRUSTED_EXTERNAL, VERIFIED_SYSTEM, TRUSTED_USER;
  public static TrustLevel min(TrustLevel a, TrustLevel b); }        // declaration order = ascending trust
public enum PrivacyClass { CLOUD_OK, LOCAL_ONLY, NEVER_LOG;
  public static PrivacyClass strictest(PrivacyClass a, PrivacyClass b);
  public boolean atLeastAsStrictAs(PrivacyClass other);
  public boolean mayLeaveHost() { return this == CLOUD_OK; } }

public record Provenance(String source, TrustLevel trust, PrivacyClass privacy,
                         @Nullable Ulid originEventId, Instant observedAt) {}
public record Taint(List<Provenance> sources) {
  public static Taint of(Provenance... p);
  public Taint union(Taint other);
  public TrustLevel minTrust();
  public PrivacyClass strictestPrivacy();
  public boolean containsUntrusted();  // any trust == UNTRUSTED_EXTERNAL
}
```

| Type | Invariants |
|---|---|
| `Provenance.source` | matches `^(surface|connector|plugin|ha|frigate|cron|webhook|core|llm):[A-Za-z0-9._/-]{1,128}$` |
| `Provenance` | `privacy` non-null; `observedAt` non-null |
| `Taint.sources` | non-empty; duplicates removed; sorted by `(source, originEventId?.value ?? "", observedAt)` |

## 3. Package `in.buddyai.assistant.contracts.risk`

```java
public enum RiskTier { TIER_0_READ, TIER_1_REVERSIBLE, TIER_2_EXTERNAL_OR_PHYSICAL, SAFETY_REFLEX;
  public boolean isPlannerTier();                    // false only for SAFETY_REFLEX
  public static RiskTier max(RiskTier a, RiskTier b); // throws IllegalArgumentException if either is SAFETY_REFLEX
  public boolean atLeast(RiskTier other);            // same SAFETY_REFLEX rule
}
```

## 4. Package `in.buddyai.assistant.contracts.capability`

```java
public record CapabilityId(String value) {          // closed set: ctor rejects IDs not in CapabilityCatalog
  public static final CapabilityId MESSAGING_READ = new CapabilityId("messaging.read");
  // ... one constant per catalog row (19 total) ...
  // Jackson: string
}
public enum CapabilityFlag { REQUIRES_BRIEF, STANDING_ONLY, STEP_UP, NO_STANDING, SYSTEM,
                             UNTRUSTED_TRIGGER_UNDER_STANDING }
public record CapabilityDescriptor(CapabilityId id, @Nullable RiskTier floorTier, @Nullable PrivacyClass privacyFloor,
                                   Set<CapabilityFlag> flags, @Nullable CapabilityId degradesTo,
                                   boolean notifyFallback) {}
public final class CapabilityCatalog {
  public static CapabilityDescriptor get(CapabilityId id);
  public static List<CapabilityDescriptor> all();     // ordered as in ADR-005
  public static boolean contains(String id);
}
```

Catalog content is exactly the table in ADR-005. Invariants: `floorTier`/`privacyFloor` null **iff** `SYSTEM` flag; `floorTier != SAFETY_REFLEX`; `degradesTo` only `messaging.send → messaging.assisted_send`; `notifyFallback` true for every TIER_1/TIER_2 capability; `UNTRUSTED_TRIGGER_UNDER_STANDING` set nowhere (pending ADR-002 open question). `CapabilityId` regex `^[a-z]+\.[a-z_]+$` checked before catalog lookup.

## 5. Package `in.buddyai.assistant.contracts.tool`

```java
public record ToolName(String pluginId, String tool) {   // JSON: single string "<pluginId>/<tool>"
  public static ToolName parse(String s);
  public String toString();
}
public record ToolSchema(String name, String description, CanonicalJson inputSchema,
                         @Nullable CanonicalJson outputSchema) {}
public record ToolCallProposal(Ulid proposalId, Ulid triggerEventId, ToolName toolName, CapabilityId capability,
                               CanonicalJson args, Taint taint, String rationale, String idempotencyKey,
                               Instant proposedAt) {}
public enum ToolCallStatus { SUCCEEDED, FAILED, AMBIGUOUS, UNAVAILABLE, UNSUPPORTED,
                             DENIED_BY_POLICY, APPROVAL_REQUIRED, APPROVAL_EXPIRED;
  public boolean sideEffectExcluded(); }  // true for UNAVAILABLE, UNSUPPORTED, DENIED_BY_POLICY, APPROVAL_REQUIRED, APPROVAL_EXPIRED
public record ToolCallResult(Ulid proposalId, ToolCallStatus status, @Nullable CanonicalJson output,
                             @Nullable Provenance outputProvenance, @Nullable String errorCode,
                             @Nullable String errorMessage, Instant completedAt) {}
```

| Type | Invariants |
|---|---|
| `ToolName.pluginId` | `^[a-z0-9][a-z0-9.-]{0,63}$` |
| `ToolName.tool`, `ToolSchema.name` | `^[A-Za-z0-9_.-]{1,64}$` |
| `ToolSchema.description` | non-blank, ≤ 4096 |
| `ToolSchema.inputSchema` | JSON object; `outputSchema` object if present |
| `ToolCallProposal.args` | JSON object, ≤ 256 KiB UTF-8 |
| `ToolCallProposal.capability` | descriptor has no `SYSTEM` flag |
| `ToolCallProposal.rationale` | ≤ 2000 (may be empty) |
| `ToolCallProposal.idempotencyKey` | `^[A-Za-z0-9._:-]{1,128}$` |
| `ToolCallProposal` | **has no tier field**: the tier is computed by policy, never claimed by the LLM |
| `ToolCallResult` | `SUCCEEDED` ⇒ `output` and `outputProvenance` non-null, `errorCode` and `errorMessage` null. Any other status ⇒ `errorCode` non-null, matching `^[A-Z][A-Z0-9_]{1,63}$`. `errorMessage` ≤ 1000. |

## 6. Package `in.buddyai.assistant.contracts.plugin`

```java
public enum Platform { @JsonProperty("any") ANY, @JsonProperty("linux") LINUX, @JsonProperty("windows") WINDOWS,
                       @JsonProperty("macos") MACOS, @JsonProperty("android") ANDROID, @JsonProperty("ios") IOS }
public enum TosRisk { @JsonProperty("none") NONE, @JsonProperty("gray") GRAY, @JsonProperty("violates") VIOLATES }
public enum HealthCheckType { @JsonProperty("tool") TOOL, @JsonProperty("none") NONE }

public record CapabilityDeclaration(CapabilityId capability, String tool, String description,
                                    CanonicalJson inputSchema, CanonicalJson outputSchema,
                                    @Nullable RiskTier tier, @Nullable PrivacyClass privacy) {
  public RiskTier effectiveTier();          // max(catalog floor, tier)
  public PrivacyClass effectivePrivacy();   // strictest(catalog floor, privacy)
}
public record SecretRequirement(String name, String description) {}
public record HealthCheckSpec(HealthCheckType type, @Nullable String tool, int intervalSeconds, int timeoutSeconds) {}
public record PluginManifest(String id, String version, String vendor, String license, Set<Platform> platforms,
                             List<CapabilityDeclaration> capabilities, List<SecretRequirement> requiredSecrets,
                             List<String> requiredPermissions, List<String> egressDomains, TosRisk tosRisk,
                             CanonicalJson configSchema, HealthCheckSpec healthCheck) {}
```

Invariants (mirror the JSON Schema in connector-spi-spec.md; the record re-checks them so Java-built manifests are equally strict):

| Field | Rule |
|---|---|
| `id` | `^[a-z0-9][a-z0-9.-]{0,63}$` |
| `version` | SemVer 2.0.0 |
| `vendor` | non-blank ≤ 128 |
| `license` | non-blank SPDX expression ≤ 128 (syntax not validated in P0) |
| `platforms` | non-empty; if it contains `ANY` it contains nothing else |
| `capabilities` | non-empty; tool names unique (per-entry floor/SYSTEM rules are checked by `CapabilityDeclaration` itself, see below) |
| `CapabilityDeclaration` (constructor) | `capability` has no `SYSTEM` flag; `tier` (if set) not `SAFETY_REFLEX` and ≥ catalog floor (message names `MANIFEST_TIER_BELOW_FLOOR`); `privacy` (if set) at least as strict as catalog floor (`MANIFEST_PRIVACY_BELOW_FLOOR`); `tool` `^[A-Za-z0-9_.-]{1,64}$`; `inputSchema`, `outputSchema` JSON objects. Checking here (not only in `PluginManifest`) means no under-floor declaration can exist at all. |
| `CapabilityDeclaration` JSON | component `capability` is serialized as member **`id`** (manifest schema); `tier`/`privacy` omitted when null (§0.8 manifest exception) |
| `requiredPermissions` + `egressDomains` | any permission `network.egress` or `network.egress:<q>` ⇒ `egressDomains` non-empty (connector-spi-spec §2 check 7, enforced in the record too) |
| `HealthCheckSpec` JSON | `tool` omitted when null (§0.8 manifest exception) |
| `requiredSecrets[].name` | `^[a-z][a-z0-9_]{0,63}$`, unique |
| `requiredPermissions` | each from the vocabulary in connector-spi-spec §3; unique; stored sorted |
| `egressDomains` | each `^(\*\.)?([a-z0-9-]{1,63}\.)+[a-z]{2,63}$`; no bare `*`; unique; stored sorted |
| `configSchema` | JSON object |
| `HealthCheckSpec` | `TOOL` ⇒ `tool` non-null and equals a declared tool; `NONE` ⇒ `tool` null; `intervalSeconds` 10..3600; `timeoutSeconds` 1..60 and < `intervalSeconds` |
| `CapabilityDeclaration.description` | non-blank ≤ 4096 |

## 7. Package `in.buddyai.assistant.contracts.approval`

```java
public enum ApproverFactor { NATIVE_DEVICE_KEY, WEBAUTHN_PASSKEY }   // keep declaration order alphabetical
public enum ApprovalOutcome { APPROVED, DENIED }
public enum ApprovalState { PENDING, GRANTED, CONSUMED, DENIED, EXPIRED, WITHDRAWN }

public record ApproverPolicy(String policyId, List<ApproverFactor> acceptedFactors, boolean stepUpRequired) {}

public record ApprovalBinding(ToolName toolName, CanonicalJson canonicalArgs, Sha256Digest pluginHash,
                              Ulid approvalId, String nonce, Instant expiresAt, ApproverPolicy approverPolicy) {
  public static final int BINDING_VERSION = 1;   // emitted as "v":1; verifiers accept only known versions
  public CanonicalJson canonicalJson();   // exact 8-member object of ADR-003 (includes "v":1)
  public Sha256Digest hash();             // Sha256.ofCanonical(canonicalJson())
  @JsonProperty("v") public int version(); // always BINDING_VERSION; emitted as member "v" in the Jackson form
  public static ApprovalBinding fromCanonicalJson(CanonicalJson json); // verifier entry point, see table
  // Jackson: @JsonCreator (non-public) takes "v" plus the 7 components; missing or unsupported "v" → rejected
}

public record ApprovalRequest(Ulid approvalId, Ulid proposalId, CapabilityId capability, RiskTier tier,
                              ApprovalBinding binding, Sha256Digest bindingHash, String humanSummary,
                              Taint taint, Instant createdAt) {}

public record ApprovalGrant(Ulid approvalId, Sha256Digest bindingHash, ApproverFactor factor,
                            String credentialId, String signature,
                            @Nullable String authenticatorData, @Nullable String clientDataJson,
                            Instant signedAt) {}

public record StandingApproval(Ulid standingApprovalId, ToolName toolName, CapabilityId capability,
                               CanonicalJson argsConstraint, Sha256Digest pluginHash,
                               Instant validFrom, Instant expiresAt, @Nullable Integer maxUses,
                               ApproverPolicy approverPolicy, Sha256Digest bindingHash, ApprovalGrant grant) {
  public CanonicalJson bindingCanonicalJson();  // 9-member object of ADR-003 (includes "v":1)
}
```

| Type | Invariants |
|---|---|
| `ApproverPolicy.policyId` | `^[a-z0-9][a-z0-9-]{0,63}$` |
| `ApproverPolicy.acceptedFactors` | non-empty; duplicates rejected; constructor sorts by `name()` (String order) |
| `ApprovalBinding.canonicalArgs` | JSON object |
| `ApprovalBinding.nonce` | `^[A-Za-z0-9_-]{43}$` and base64url-decodes to exactly 32 bytes |
| `ApprovalBinding.expiresAt` | second precision |
| `ApprovalBinding.canonicalJson()` member encodings | `v` → JSON integer `1` (`ApprovalBinding.BINDING_VERSION`); `toolName` → `ToolName.toString()`; `canonicalArgs` → embedded object; `pluginHash` → `"sha256:<hex>"`; `approvalId` → ULID string; `expiresAt` → `DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'").withZone(UTC)`; `approverPolicy` → `{"acceptedFactors":[...],"policyId":...,"stepUpRequired":...}` |
| `ApprovalBinding` `v` (Jackson form) | serialization writes `"v":1`; deserialization requires `v` present and a JSON integer equal to `BINDING_VERSION` (`1.0`, `"1"`, `2`, absent → rejected). The Jackson form is a transport form, not the hashed form; only `canonicalJson()` is hashed. |
| `ApprovalBinding.fromCanonicalJson` | the only way verifiers (executor consume path, tests, future approver-side Java) rebuild a binding from bytes they received. Rejects: non-object; missing/unknown `v`; member count ≠ 8 or any of the 7 other members missing; `approverPolicy` not exactly `{policyId, acceptedFactors, stepUpRequired}` with array/boolean types; unknown factor names; any component invariant. **And** rejects input that is not byte-identical to the rebuilt `canonicalJson()` (e.g. `expiresAt` with fractional seconds or offset, unsorted `acceptedFactors`), so a verifier can never silently normalise what the approver signed. |
| `ApprovalRequest` | `approvalId.equals(binding.approvalId())`; `bindingHash.constantTimeEquals(binding.hash())` (recomputed); `tier == TIER_2_EXTERNAL_OR_PHYSICAL`; `capability` floor is TIER_2 or tier was escalated (no check beyond tier); `createdAt < binding.expiresAt` and `binding.expiresAt − createdAt ≤ 15 min`; `humanSummary` non-blank ≤ 500; if capability has `STEP_UP` then `binding.approverPolicy.stepUpRequired` is true |
| `ApprovalGrant` | `credentialId`, `signature` base64url without padding, non-empty; `WEBAUTHN_PASSKEY` ⇒ `authenticatorData` and `clientDataJson` non-null base64url; `NATIVE_DEVICE_KEY` ⇒ both null |
| `StandingApproval` | `argsConstraint` JSON object; `validFrom`, `expiresAt` second precision; `validFrom < expiresAt ≤ validFrom + 90 days`; `maxUses` null or ≥ 1; capability flags contain neither `NO_STANDING` nor `STEP_UP` nor `SYSTEM`; `bindingCanonicalJson()` contains `"v":1` and the other 8 members of ADR-003; `bindingHash` equals SHA-256 of `bindingCanonicalJson()`; `grant.approvalId == standingApprovalId`; `grant.bindingHash == bindingHash` |

Signature *verification* is not done in contracts (it is dev-approvals' work in P2/P3); contracts only check shapes and hash equality.

## 8. Package `in.buddyai.assistant.contracts.event`

```java
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
  @JsonSubTypes.Type(value = UserMessage.class,       name = "user_message"),
  @JsonSubTypes.Type(value = WebhookReceived.class,   name = "webhook_received"),
  @JsonSubTypes.Type(value = HaStateChanged.class,    name = "ha_state_changed"),
  @JsonSubTypes.Type(value = FrigateDetection.class,  name = "frigate_detection"),
  @JsonSubTypes.Type(value = CronFired.class,         name = "cron_fired"),
  @JsonSubTypes.Type(value = ApprovalDecision.class,  name = "approval_decision"),
  @JsonSubTypes.Type(value = MessageReceived.class,   name = "message_received"),
  @JsonSubTypes.Type(value = CallEvent.class,         name = "call_event") })
public sealed interface Event permits UserMessage, WebhookReceived, HaStateChanged, FrigateDetection,
                                      CronFired, ApprovalDecision, MessageReceived, CallEvent {
  Ulid eventId(); Instant occurredAt(); Provenance provenance();
}

public record UserMessage(Ulid eventId, Instant occurredAt, Provenance provenance,
                          String sessionId, String surfaceId, String text) implements Event {}
public record WebhookReceived(Ulid eventId, Instant occurredAt, Provenance provenance,
                              String webhookId, boolean signatureVerified, CanonicalJson payload) implements Event {}
public record HaStateChanged(Ulid eventId, Instant occurredAt, Provenance provenance, String entityId,
                             @Nullable String oldState, String newState, CanonicalJson attributes) implements Event {}
public record FrigateDetection(Ulid eventId, Instant occurredAt, Provenance provenance, String frigateEventId,
                               String camera, String label, double score, List<String> zones,
                               @Nullable String snapshotRef) implements Event {}
public record CronFired(Ulid eventId, Instant occurredAt, Provenance provenance,
                        String jobId, Instant scheduledFor) implements Event {}
public record ApprovalDecision(Ulid eventId, Instant occurredAt, Provenance provenance, Ulid approvalId,
                               ApprovalOutcome outcome, @Nullable ApprovalGrant grant) implements Event {}
public record AttachmentRef(String ref, String mediaType, long sizeBytes) {}
public record MessageReceived(Ulid eventId, Instant occurredAt, Provenance provenance, String connectorId,
                              String conversationId, String senderId, @Nullable String senderDisplayName,
                              String text, List<AttachmentRef> attachments) implements Event {}
public enum CallEventKind { INBOUND_RINGING, OUTBOUND_STARTED, ANSWERED, TRANSCRIPT_SEGMENT, TAKEN_OVER, ENDED }
public record CallEvent(Ulid eventId, Instant occurredAt, Provenance provenance, String connectorId, String callId,
                        CallEventKind kind, @Nullable String remoteParty, @Nullable String transcriptText)
                        implements Event {}
```

| Event | Trust rule | Privacy rule | Other invariants |
|---|---|---|---|
| UserMessage | `TRUSTED_USER` | any | `text` non-blank ≤ 65 536; `sessionId`, `surfaceId` non-blank ≤ 128 |
| WebhookReceived | `signatureVerified == false` ⇒ `UNTRUSTED_EXTERNAL`; `true` ⇒ `VERIFIED_SYSTEM` or `UNTRUSTED_EXTERNAL` | any | `webhookId` `^[a-z0-9-]{1,64}$`; payload ≤ 1 MiB |
| HaStateChanged | `VERIFIED_SYSTEM` | any | `entityId` `^[a-z_]+\.[a-z0-9_]+$`; `attributes` JSON object |
| FrigateDetection | `VERIFIED_SYSTEM` | ≥ `LOCAL_ONLY` | `score` in [0,1] and finite; `camera`, `label` non-blank; `zones` copied |
| CronFired | `VERIFIED_SYSTEM` | any | `jobId` non-blank ≤ 128 |
| ApprovalDecision | `TRUSTED_USER` | any | `APPROVED` ⇔ `grant != null`; `grant.approvalId == approvalId` |
| MessageReceived | `UNTRUSTED_EXTERNAL` | ≥ `LOCAL_ONLY` | `text` ≤ 65 536 (may be empty if attachments non-empty); `provenance.source` == `"connector:" + connectorId` |
| CallEvent | `UNTRUSTED_EXTERNAL` | ≥ `LOCAL_ONLY` | `transcriptText != null` ⇔ `kind == TRANSCRIPT_SEGMENT`; `provenance.source` == `"connector:" + connectorId` |

**String bounds for event fields not covered above (decided 2026-12-09; every string in an event is bounded because most come from untrusted sources):**

| Field | Rule |
|---|---|
| `MessageReceived.connectorId`, `CallEvent.connectorId` | manifest id regex `^[a-z0-9][a-z0-9.-]{0,63}$` (the connector's `PluginManifest.id`) |
| `MessageReceived.conversationId`, `MessageReceived.senderId`, `CallEvent.callId` | non-blank ≤ 256 |
| `MessageReceived.senderDisplayName`, `CallEvent.remoteParty` | null or ≤ 256 |
| `CallEvent.transcriptText` | null or ≤ 65 536 |
| `FrigateDetection.frigateEventId` | non-blank ≤ 128 |
| `FrigateDetection.camera`, `FrigateDetection.label` | non-blank ≤ 64 |
| `FrigateDetection.zones` | ≤ 32 entries, each non-blank ≤ 64 |
| `FrigateDetection.snapshotRef` | null or non-blank ≤ 512 (opaque local ref, like `AttachmentRef.ref`) |
| `HaStateChanged.oldState`, `newState` | null (old only) or ≤ 255 (Home Assistant's own state length limit) |

**Event time fields (ruling 12 in §12).** `occurredAt` is when the event happened according to its source (for connectors: the time the external system or sender asserts, e.g. TDLib `message.date`, signal-cli `envelope.timestamp`); if the source gives no time, `occurredAt = provenance.observedAt`. `provenance.observedAt` is when BuddyAI received the event, read from the connector's injected `InstantSource`. For `UNTRUSTED_EXTERNAL` events `occurredAt` is untrusted data: ordering, deduplication windows, TTLs, rate limits and audit use `observedAt`; `occurredAt` is for display and for reasoning about the message only. No invariant ties the two (clock skew and delayed delivery make `occurredAt > observedAt` possible).

All events: `provenance.originEventId` is null or equals `eventId`. `AttachmentRef.sizeBytes` ≥ 0; `mediaType` matches `^[a-z]+/[A-Za-z0-9.+-]+$`; `ref` is an opaque local reference (never a URL with credentials) ≤ 512.

## 9. Package `in.buddyai.assistant.contracts.port`

Interfaces and their records are specified in `docs/specs/orchestrator-ports-spec.md` and belong to this module.

## 10. Golden test vectors (must pass on Linux, macOS, Windows)

Tests live in `buddyai-common` (V1–V3, SHA-256 basics) and `buddyai-contracts` (V4–V7). Store each **input** as a test resource file in UTF-8 and compare canonical output byte-for-byte; never rely on platform default charset or line endings. The repository `.gitattributes` contains `*.json -text` (no EOL conversion of golden files on any OS; present since CP-P0-03) and `*.java text eol=lf`.

Expected values were computed by the architect with a reference JCS (Node.js: ES6 `JSON.stringify` for primitives, keys sorted by UTF-16 code units) and hashed with three independent tools that agreed: `shasum -a 256`, `openssl dgst -sha256`, Python `hashlib.sha256`. V1 and V2 also match the published RFC 8785 examples.

V4–V7 were recomputed on 2026-12-09 after the owner added the binding version member `"v":1` (ADR-003). Procedure: the canonical bytes were produced by a reference canonicaliser (Python `json.dumps(sort_keys=True, ensure_ascii=False, separators=(',',':'))`, valid here because all keys are ASCII and there are no non-integer numbers), which first reproduced the previous V4–V7 hashes exactly before `v` was added; the new byte files were then hashed independently with Python `hashlib.sha256`, `shasum -a 256` and `openssl dgst -sha256`, and all three agreed for every vector. V1–V3 are unchanged. If a Java result disagrees, the Java side is wrong until proven otherwise; re-verify with `printf '%s' '<canonical>' | openssl dgst -sha256` on a file written with exact bytes.

**SHA-256 sanity**
- `""` → `e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855`
- `"abc"` → `ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad`

**V1 — RFC 8785 §3.2.2 sample (numbers, escapes, literals)**
Input (exactly the RFC 8785 §3.2.2 sample, pure ASCII, one line, no trailing newline; every backslash is a literal JSON escape character in the file). Test resource `golden/v1-input.json` may hold `€` as raw UTF-8 instead of its escape; both forms were verified to give the canonical bytes and hash below:
```
{"numbers":[333333333.33333329,1E30,4.50,2e-3,0.000000000000000000000000001],"string":"\u20ac$\u000F\u000aA'\u0042\u0022\u005c\\\"\/","literals":[null,true,false]}
```
Canonical (118 bytes UTF-8; `€` is raw U+20AC):
```
{"literals":[null,true,false],"numbers":[333333333.3333333,1e+30,4.5,0.002,1e-27],"string":"€$\u000f\nA'B\"\\\\\"/"}
```
UTF-8 hex: `7b226c69746572616c73223a5b6e756c6c2c747275652c66616c73655d2c226e756d62657273223a5b3333333333333333332e333333333333332c31652b33302c342e352c302e3030322c31652d32375d2c22737472696e67223a22e282ac245c75303030665c6e4127425c225c5c5c5c5c222f227d`
SHA-256: `2d5e01a318d0f0879ab568c4be289c8b1f64ef8921a53c6277d5e069978baacb`

**V2 — RFC 8785 §3.2.3 key sorting (UTF-16 order, non-BMP key)**
Input:
```
{"€":"Euro Sign","\r":"Carriage Return","דּ":"Hebrew Letter Dalet With Dagesh","1":"One","😀":"Emoji: Grinning Face","\u0080":"Control","ö":"Latin Small Letter O With Diaeresis"}
```
Expected key order: `\r`, `1`, U+0080, `ö`, `€`, U+1F600, U+FB33. Canonical contains raw U+0080 (invisible), so compare against the hex (180 bytes):
`7b225c72223a2243617272696167652052657475726e222c2231223a224f6e65222c22c280223a22436f6e74726f6c222c22c3b6223a224c6174696e20536d616c6c204c6574746572204f205769746820446961657265736973222c22e282ac223a224575726f205369676e222c22f09f9880223a22456d6f6a693a204772696e6e696e672046616365222c22efacb3223a22486562726577204c65747465722044616c6574205769746820446167657368227d`
SHA-256: `5e321556d22018a9656991a9e94f77ec175fa193e52a2429d312f8419ec8b08c`

**V3 — empty containers, number boundaries**
Input:
```
{"b":[],"a":{},"c":{"z":0,"y":-0,"x":1e21,"w":1e20,"v":1e-7,"u":0.000001,"t":-1.5,"s":9007199254740991}}
```
Canonical (121 bytes):
```
{"a":{},"b":[],"c":{"s":9007199254740991,"t":-1.5,"u":0.000001,"v":1e-7,"w":100000000000000000000,"x":1e+21,"y":0,"z":0}}
```
SHA-256: `5a5d978dc1ed6c868518422943a12043a7f472cbceb0b1ba8f09cd0a7346b142`

**V4 — approval binding (ADR-003 worked example)**
Build with `ApprovalBinding` from: v `1` (implicit, `BINDING_VERSION`); toolName `buddyai-connector-email/send_message`; args `{"to":["alice@example.com"],"subject":"Lunch on Friday?","body":"Hi Alice, are we still on for 12:30? – J","draftId":"01JF8Z5Q4N3XKJ2M7V9T6RWBCE"}`; pluginHash `sha256:e9163c0e59856859af5443317d4465aa57b3bea6ef6b47b76011e321865063e7`; approvalId `01JF8Z5Q4N3XKJ2M7V9T6RWBCD`; nonce = base64url(bytes 0x00..0x1f) = `AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8`; expiresAt `2026-12-09T10:20:00Z`; approverPolicy `owner-strong`, factors `[WEBAUTHN_PASSKEY, NATIVE_DEVICE_KEY]` (constructor must sort), stepUp false.
Canonical (567 bytes; `–` is raw U+2013; `"v":1` sorts last because `v` > `toolName`):
```
{"approvalId":"01JF8Z5Q4N3XKJ2M7V9T6RWBCD","approverPolicy":{"acceptedFactors":["NATIVE_DEVICE_KEY","WEBAUTHN_PASSKEY"],"policyId":"owner-strong","stepUpRequired":false},"canonicalArgs":{"body":"Hi Alice, are we still on for 12:30? – J","draftId":"01JF8Z5Q4N3XKJ2M7V9T6RWBCE","subject":"Lunch on Friday?","to":["alice@example.com"]},"expiresAt":"2026-12-09T10:20:00Z","nonce":"AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8","pluginHash":"sha256:e9163c0e59856859af5443317d4465aa57b3bea6ef6b47b76011e321865063e7","toolName":"buddyai-connector-email/send_message","v":1}
```
`hash()` → `sha256:e5853e9e19d087042c8de626d3b934de77aca5eacf4a7784f48d70473757af6f`

**V5 — V4 with `subject` = `"Lunch on Saturday?"`** (569 bytes) → `sha256:a7883fe4134e242ab43136467d6c5114975178b67778ed181f9806ef81b3b6b9`. Test asserts V5 ≠ V4.

**V6 — V4 with nonce = base64url(bytes 0x01..0x20) = `AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA`** (567 bytes) → `sha256:3e5eba026b11d7d881070d441e3c797d70a6b2eb1ce639e63f90601df8231ab7`. Test asserts V6 ≠ V4.

**V7 — standing approval binding**
Fields: v `1`; standingApprovalId `01JF8Z7A2B3C4D5E6F7G8H9J0K`; toolName `buddyai-connector-voice/screen_call`; argsConstraint `{"type":"object","properties":{"mode":{"const":"screen"}},"required":["mode"],"additionalProperties":false}`; pluginHash as V4; validFrom `2026-12-09T00:00:00Z`; expiresAt `2026-12-16T00:00:00Z`; maxUses `null`; approverPolicy as V4.
Canonical (530 bytes; `"v":1` sorts between `toolName` and `validFrom`):
```
{"approverPolicy":{"acceptedFactors":["NATIVE_DEVICE_KEY","WEBAUTHN_PASSKEY"],"policyId":"owner-strong","stepUpRequired":false},"argsConstraint":{"additionalProperties":false,"properties":{"mode":{"const":"screen"}},"required":["mode"],"type":"object"},"expiresAt":"2026-12-16T00:00:00Z","maxUses":null,"pluginHash":"sha256:e9163c0e59856859af5443317d4465aa57b3bea6ef6b47b76011e321865063e7","standingApprovalId":"01JF8Z7A2B3C4D5E6F7G8H9J0K","toolName":"buddyai-connector-voice/screen_call","v":1,"validFrom":"2026-12-09T00:00:00Z"}
```
SHA-256: `sha256:c3b743eda0090b173d01a8c30e971dee8a0736210f09c3f51a750f5e637f748d`
(Test the canonical string and hash via `bindingCanonicalJson()`. Constructing a full `StandingApproval` for `call.screen` is allowed: it has `STANDING_ONLY`, not `NO_STANDING`.)

**Negative vectors (must throw `JcsException`)**
- `{"a":1,"a":2}` (duplicate key)
- `{"a":"\ud800"}` (lone surrogate)
- `{"a":9007199254740992}` (|int| > 2^53−1)
- `{"a":1}x` (trailing garbage)

## 11. Choices made (owner review)

1. Jackson 3 (`tools.jackson`) for databind; contracts depend only on `jackson-annotations`.
2. Nullability with JSpecify annotations.
3. JCS implemented in-house in `buddyai-common` on top of `Double.toString` (JDK ≥ 19 shortest repr), not a third-party JCS library; integers beyond ±(2^53−1) rejected.
4. `CanonicalJson` (immutable canonical string) is the only JSON carrier in contracts; `JsonNode` never appears in a record (it is mutable).
5. `ToolCallProposal` carries no tier; policy computes it.
6. `ToolCallStatus` distinguishes `UNAVAILABLE`/`UNSUPPORTED` (safe to degrade) from `FAILED`/`AMBIGUOUS`.
7. `AttachmentRef` added to `MessageReceived` (opaque local refs).
8. `UserMessage` is always `TRUSTED_USER`.
9. **Decided 2026-12-09 (owner):** approval and standing-approval bindings carry `"v":1`; V4–V7 recomputed (§10). Previous hashes without `v` (e.g. V4 `bb2767…aeb9e`) are obsolete and must not appear in tests.

## 12. Implementation review rulings (CP-P0-03..09, architect, 2026-12-09)

Divergences reported by dev-foundation and how the spec now reads:

1. §10 V1 input line was corrupted (escapes decoded, invalid JSON). Replaced with the exact RFC 8785 §3.2.2 sample; re-verified with the reference JCS: canonical bytes, hex and SHA-256 unchanged (`2d5e01a3…978baacb`) for both the ASCII form and the raw-`€` test resource.
2. `ApprovalBinding` Jackson form with mandatory `v`, and `fromCanonicalJson` as verifier entry point: accepted, plus a byte-identity requirement (§7 table). No protocol change (ADR-003 already defines `v`).
3. Manifest types follow the manifest schema: `capability` ↔ `id`, absent optionals omitted (§0.8 exception).
4. `network.egress` ⇒ non-empty `egressDomains` in the record, and tier/privacy floor checks in the `CapabilityDeclaration` constructor: confirmed (§6).
5. Deep-link "owner's own host" rule moved out of contracts to the orchestrator (orchestrator-ports-spec §2/§3).
6. Event string bounds set (§8).
7. `buddyai-plugin-api` P0 marker class `PluginApi.VERSION`: accepted (ADR-001 Amendment 2).
8. JCS two-digit correction for ES6 shortest numbers: accepted (§1).
9. `buddyai-common` test-jar managed in the BOM (§1) and `.gitattributes` (§10): accepted.
10. `ApprovalBinding` uses `tools.jackson.databind.JsonNode` internally (`fromJson`, `fromCanonicalJson`): accepted; §0.7/§0.8 amended (read-only use of databind types exposed by common's API; no direct databind dependency, no mapper, not in public signatures). Moving the parsing into common was rejected: it would add binding-specific code to common for no safety gain.
11. `messaging.assisted_send` "degrades to notify-with-copy" (ADR-005) is represented by `degradesTo = null` plus `notifyFallback = true`; notify-with-copy is the orchestrator's final fallback, not a capability, so it never appears in `degradesTo`. Catalog content is correct; documented in ADR-005.
12. **Event time fields (CN-P0-01 open question, P0 gate).** `occurredAt` = source-asserted event time (TDLib `message.date`, signal-cli `envelope.timestamp`), `provenance.observedAt` = receipt time from the injected `InstantSource`. The CN-P0-01 and CN-P0-02 mappings are correct. Security-relevant time decisions use `observedAt` only; see the paragraph before "All events" in §8. No type or invariant change.
13. **§10 V1 re-check at the P0 gate.** The gate report (XQ-P0-04) said the V1 input was still corrupted; it was read before ruling 1 landed or from a stale copy. The input line in the fence, taken byte-for-byte, parses as strict JSON (Python `json.loads`) and canonicalizes to the stated 118 bytes, hex and SHA-256 `2d5e01a3…978baacb`, identical to `golden/v1-input.json`. The TODO in `JcsGoldenTest.v1_rfc8785_numbers_escapes_literals` is stale and is removed in P1 (gate-P0 carry-over).
14. **P1 storage rulings (core-platform-P1 NA-4, NA-5; architect, 2026-12-09). No contracts change.**
    - `VisibilityScope { OWNER, HOUSEHOLD, EXTERNAL }` lives in core-memory, not in contracts (ADR-006 §4). It moves here, by ADR, only if code outside core needs it.
    - The audit append API (`AuditLog`, `AuditEntry`, `AuditEventType`) lives in core-audit's `api` package (ADR-007 §3). No `AuditSink` port or `AuditEvent` record is added to `contracts.port`. The secret broker's audit events reach core over its own IPC in P2, and a core-app adapter appends them.
