# Connector SPI specification (P0 draft, frozen for spikes)

- Status: Signed off by architect, 2026-12-09 (draft: Java SPI may gain methods in P3 via ADR; the manifest schema is frozen)
- Module: `spi/buddyai-connector-spi`, package `in.buddyai.assistant.connector.spi`
- Implementers: dev-foundation (schema resource + interfaces, CP-P0-12), dev-llm-mcp (SDK, router, P3), dev-qa (TCK, P4)
- Related: ADR-002, ADR-005, contracts-spec §4, §6

## 1. Model

A connector is an MCP server (STDIO or Streamable HTTP) built with `buddyai-connector-sdk-java` (or any language, if it passes the TCK). It ships `buddyai-manifest.json`. The MCP host reads the manifest, validates it against the schema below and against `PluginManifest` invariants, computes `pluginHash` (ADR-005), and registers each declared capability with the capability router. The planner sees capabilities, not vendor tool names.

STDIO connectors write **only** JSON-RPC frames to stdout; all logs go to stderr (CLAUDE.md rule 4). Secrets come only from `buddyai-secret-client` (scoped, short-lived tokens via the broker's Unix domain socket).

## 2. Manifest JSON Schema (draft 2020-12)

Resource path in the jar: `in/buddyai/assistant/connector/spi/buddyai-manifest.schema.json`.

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "$id": "https://buddyai.in/schemas/buddyai-manifest/1.json",
  "title": "BuddyAI connector / plugin manifest",
  "type": "object",
  "additionalProperties": false,
  "required": ["id", "version", "vendor", "license", "platforms", "capabilities",
               "requiredSecrets", "requiredPermissions", "egressDomains", "tosRisk",
               "configSchema", "healthCheck"],
  "properties": {
    "id":      { "type": "string", "pattern": "^[a-z0-9][a-z0-9.-]{0,63}$" },
    "version": { "type": "string",
                 "pattern": "^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)(?:-((?:0|[1-9]\\d*|\\d*[a-zA-Z-][0-9a-zA-Z-]*)(?:\\.(?:0|[1-9]\\d*|\\d*[a-zA-Z-][0-9a-zA-Z-]*))*))?(?:\\+([0-9a-zA-Z-]+(?:\\.[0-9a-zA-Z-]+)*))?$" },
    "vendor":  { "type": "string", "minLength": 1, "maxLength": 128 },
    "license": { "type": "string", "minLength": 1, "maxLength": 128,
                 "description": "SPDX license expression" },
    "platforms": {
      "type": "array", "minItems": 1, "uniqueItems": true,
      "items": { "enum": ["any", "linux", "windows", "macos", "android", "ios"] },
      "if": { "contains": { "const": "any" } },
      "then": { "maxItems": 1 }
    },
    "capabilities": {
      "type": "array", "minItems": 1,
      "items": { "$ref": "#/$defs/capability" }
    },
    "requiredSecrets": {
      "type": "array", "uniqueItems": true,
      "items": {
        "type": "object", "additionalProperties": false,
        "required": ["name", "description"],
        "properties": {
          "name":        { "type": "string", "pattern": "^[a-z][a-z0-9_]{0,63}$" },
          "description": { "type": "string", "minLength": 1, "maxLength": 512 }
        }
      }
    },
    "requiredPermissions": {
      "type": "array", "uniqueItems": true,
      "items": { "$ref": "#/$defs/permission" }
    },
    "egressDomains": {
      "type": "array", "uniqueItems": true,
      "items": { "type": "string", "pattern": "^(\\*\\.)?([a-z0-9-]{1,63}\\.)+[a-z]{2,63}$" }
    },
    "tosRisk": { "enum": ["none", "gray", "violates"] },
    "configSchema": {
      "type": "object",
      "description": "JSON Schema 2020-12 for this connector's section of buddyai.yaml. Must not contain secret values; secrets are referenced by requiredSecrets[].name."
    },
    "healthCheck": {
      "type": "object", "additionalProperties": false,
      "required": ["type", "intervalSeconds", "timeoutSeconds"],
      "properties": {
        "type":            { "enum": ["tool", "none"] },
        "tool":            { "type": "string", "pattern": "^[A-Za-z0-9_.-]{1,64}$" },
        "intervalSeconds": { "type": "integer", "minimum": 10, "maximum": 3600 },
        "timeoutSeconds":  { "type": "integer", "minimum": 1, "maximum": 60 }
      },
      "if":   { "properties": { "type": { "const": "tool" } } },
      "then": { "required": ["tool"] },
      "else": { "not": { "required": ["tool"] } }
    }
  },
  "$defs": {
    "capabilityId": {
      "enum": ["messaging.read", "messaging.draft", "messaging.send", "messaging.assisted_send",
               "call.place", "call.agent", "call.screen",
               "home.light", "home.climate", "home.lock", "home.alarm",
               "vision.person_event", "device.files", "device.status", "device.clipboard", "device.exec",
               "presence.detect", "notify.push"]
    },
    "capability": {
      "type": "object", "additionalProperties": false,
      "required": ["id", "tool", "description", "inputSchema", "outputSchema"],
      "properties": {
        "id":           { "$ref": "#/$defs/capabilityId" },
        "tool":         { "type": "string", "pattern": "^[A-Za-z0-9_.-]{1,64}$" },
        "description":  { "type": "string", "minLength": 1, "maxLength": 4096 },
        "inputSchema":  { "type": "object" },
        "outputSchema": { "type": "object" },
        "tier":         { "enum": ["TIER_0_READ", "TIER_1_REVERSIBLE", "TIER_2_EXTERNAL_OR_PHYSICAL"] },
        "privacy":      { "enum": ["CLOUD_OK", "LOCAL_ONLY", "NEVER_LOG"] }
      }
    },
    "permission": {
      "type": "string",
      "pattern": "^(network\\.egress|network\\.lan|fs\\.read|fs\\.write|process\\.spawn|device\\.camera|device\\.microphone|device\\.clipboard|device\\.notifications|device\\.location|telephony\\.media)(:[A-Za-z0-9._/~*-]{1,256})?$"
    }
  }
}
```

`approve.strong` is intentionally absent from `capabilityId`: it is a `SYSTEM` capability, provided via `ApprovalChannelPort`, never by a manifest (owner decision 2026-12-09).

**Checks beyond the schema** (done by `PluginManifest` constructor and the MCP host at load; failure = connector not mounted, audited):
1. `capabilities[].tool` unique within the manifest; `healthCheck.tool` (if any) equals one of the declared `capabilities[].tool` values (a TIER_0 read tool is recommended).
2. Tier floor: `tier` ≥ catalog floor (ADR-005). Below floor → load error `MANIFEST_TIER_BELOW_FLOOR`.
3. Privacy floor: `privacy` at least as strict as the catalog floor → else `MANIFEST_PRIVACY_BELOW_FLOOR`.
4. The live MCP `tools/list` must contain every declared tool with byte-identical description and schemas after JCS; extra undeclared tools → load error `MANIFEST_UNDECLARED_TOOL`.
5. `tosRisk = violates` → mounted disabled unless `connectors.<id>.allowTosViolation: true`.
6. `platforms` must include the host platform or `any`.
7. Any `network.egress` permission requires a non-empty `egressDomains`; the egress proxy allows only those domains.

## 3. Permission vocabulary

| Permission | Optional qualifier | Meaning |
|---|---|---|
| `network.egress` | — | Outbound internet via the egress proxy, limited to `egressDomains` |
| `network.lan` | `host:port` or CIDR | Local network access (HA, MQTT, cameras) |
| `fs.read` / `fs.write` | path (may start with `~`) | File access limited to the path |
| `process.spawn` | executable name | Start a helper process (e.g. `signal-cli`) |
| `device.camera` / `device.microphone` / `device.clipboard` / `device.notifications` / `device.location` | — | Edge device access |
| `telephony.media` | — | Real-time call media streams |

Extending the vocabulary requires architect approval (schema change).

## 4. Tier floor rules (summary of ADR-005)

- Effective tier = max(catalog floor, manifest `tier`, policy escalation). Connectors may raise, never lower; lower is a load error.
- `SAFETY_REFLEX` is not representable in a manifest.
- `STEP_UP` and `NO_STANDING` capabilities (`home.lock`, `home.alarm`) can never be executed under a standing approval regardless of manifest content.
- `call.screen` (`STANDING_ONLY`) executes only under a standing approval.
- `call.agent` (`REQUIRES_BRIEF`) requires the approved args to contain a brief object (schema owned by dev-voice, P6).

## 5. Java SPI (draft)

```java
package in.buddyai.assistant.connector.spi;

/** Implemented by each connector; the SDK adapts it to an MCP server. */
public interface Connector extends AutoCloseable {
  PluginManifest manifest();                                   // must equal buddyai-manifest.json
  void start(ConnectorContext context) throws ConnectorException;
  HealthStatus health();                                       // fast, no side effects
  InvocationOutcome invoke(Invocation invocation);             // never throws for business failures
  @Override void close();
}

public record Invocation(ToolName toolName, CapabilityId capability, CanonicalJson args,
                         String idempotencyKey, @Nullable Ulid approvalId, Instant deadline) {}

public sealed interface InvocationOutcome {
  record Succeeded(CanonicalJson output, PrivacyClass privacy) implements InvocationOutcome {}
  /** Side effect certainly NOT performed: router may degrade. */
  record Unavailable(String code, String message) implements InvocationOutcome {}
  record Unsupported(String code, String message) implements InvocationOutcome {}
  /** Side effect not performed, request invalid or provider rejected it. No degradation. */
  record Failed(String code, String message) implements InvocationOutcome {}
  /** Side effect may have happened. Never retried, never degraded; owner is notified. */
  record Ambiguous(String code, String message) implements InvocationOutcome {}
}

public record HealthStatus(State state, @Nullable String detail, Instant checkedAt) {
  public enum State { HEALTHY, DEGRADED, UNHEALTHY }
}

public interface ConnectorContext {
  CanonicalJson config();                 // validated against manifest.configSchema; never contains secrets
  SecretAccess secrets();                 // thin view over buddyai-secret-client, limited to requiredSecrets
  InboundEventSink events();              // for MessageReceived / CallEvent etc.
  java.time.InstantSource clock();
  System.Logger logger();                 // routed to stderr / file, never stdout
}

public interface SecretAccess {
  /** Short-lived scoped token/secret handle; callers must not log or persist it. */
  SecretLease lease(String secretName, java.time.Duration maxTtl) throws ConnectorException;
}
public interface SecretLease extends AutoCloseable { char[] value(); Instant expiresAt(); @Override void close(); }

public interface InboundEventSink {
  /** Only MessageReceived and CallEvent (UNTRUSTED_EXTERNAL) or HaStateChanged / FrigateDetection
   *  (VERIFIED_SYSTEM, home connectors only). The SDK stamps provenance; connectors cannot set trust. */
  void emit(Event event);
}

public class ConnectorException extends Exception { public ConnectorException(String code, String message) {...} }
```

Rules:
- `invoke` must be idempotent per `idempotencyKey`: a repeated key returns the first outcome without repeating the side effect (connectors persist keys locally or rely on provider idempotency).
- `invoke` must respect `deadline`; on timeout before the side effect → `Unavailable`; after a request was sent → `Ambiguous`.
- Outcome `code` values: `^[A-Z][A-Z0-9_]{1,63}$`. Messages must not contain secrets or message content classified above the capability's privacy.
- OTP redaction (messaging) happens inside the connector before any `Succeeded` output or `MessageReceived` leaves it.
- `SecretLease.value()` returns `char[]` so it can be zeroed on `close()`.

## 6. Degradation contract

The capability router (core-capability-router, P3) executes this algorithm for a proposal on capability *C*:

1. Candidates = enabled connectors declaring *C*, whose `platforms` match, whose `tosRisk` is allowed, whose health is not `UNHEALTHY`. Order: owner preference in `buddyai.yaml`, then `HEALTHY` before `DEGRADED`.
2. Invoke the first candidate (with approval checks per ADR-003). On `Unavailable`/`Unsupported`, try the next candidate for the same *C* (a different `pluginHash` needs its own approval if TIER_2).
3. If none succeeds and `CapabilityCatalog.get(C).degradesTo()` is set (only `messaging.send → messaging.assisted_send`), propose the degraded capability as a **new proposal** (new approval if TIER_2).
4. If still unsuccessful and `notifyFallback` is true, send a `Notification` with `copyText` (copy-ready text built from the approved args) via `NotificationPort`. This is TIER_0 and needs no approval. Privacy of the notification = effective privacy of *C*.
5. `Failed` stops the chain and notifies the owner of the failure. `Ambiguous` stops the chain, never retries, and notifies the owner to check manually.

Every step is audited with the outcome code.

## 7. TCK checks (P4, listed so P0 spikes align)

Manifest schema + floors; `tools/list` vs manifest equality; stdout contains only JSON-RPC frames; egress probe to an undeclared domain fails; idempotency (same key twice = one side effect); health within `timeoutSeconds`; no secrets in stderr logs (canary secret); OTP redaction for messaging.
