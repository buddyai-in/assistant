# ADR-005: Connector manifest and capability catalog

- Status: Accepted
- Date: 2026-12-09
- Owner: architect
- Implements: dev-foundation (`PluginManifest`, `CapabilityId`, `CapabilityCatalog` in contracts; manifest JSON Schema resource in connector-spi), dev-llm-mcp (capability router, P3), dev-qa (TCK, P4)

## Context

Connectors (messaging, voice, home, LLM, device agent) and Skill-Builder generated plugins all expose tools to the orchestrator through MCP. Policy needs a declarative, verifiable description of what each one does, which secrets and egress it needs, how risky each tool is, and whether it violates a vendor's terms. The planner should reason in stable capability IDs, not vendor tool names, so that a capability can degrade to another provider.

## Decision

### One manifest format

Connectors and generated plugins share one manifest document (`buddyai-manifest.json`), modelled as `PluginManifest` in contracts and validated by the JSON Schema in `docs/specs/connector-spi-spec.md` (shipped as a resource in `buddyai-connector-spi`). Fields:

`id, version, vendor, license, platforms, capabilities[], requiredSecrets[], requiredPermissions[], egressDomains[], tosRisk, configSchema, healthCheck`

Each `capabilities[]` entry binds one capability ID to one MCP tool with input/output JSON Schema, a description, and an optional declared tier and privacy.

### Capability catalog (closed set, in contracts)

| Capability | Tier floor | Privacy floor | Flags |
|---|---|---|---|
| `messaging.read` | TIER_0_READ | LOCAL_ONLY | |
| `messaging.draft` | TIER_1_REVERSIBLE | LOCAL_ONLY | |
| `messaging.send` | TIER_2 | LOCAL_ONLY | degrades to `messaging.assisted_send` |
| `messaging.assisted_send` | TIER_2 | LOCAL_ONLY | degrades to notify-with-copy |
| `call.place` | TIER_2 | LOCAL_ONLY | |
| `call.agent` | TIER_2 | LOCAL_ONLY | `REQUIRES_BRIEF` |
| `call.screen` | TIER_2 | LOCAL_ONLY | `STANDING_ONLY`; untrusted trigger allowed only under an owner-enabled standing approval, default off (ADR-002 decision 5) |
| `home.light` | TIER_1_REVERSIBLE | CLOUD_OK | |
| `home.climate` | TIER_1_REVERSIBLE | CLOUD_OK | |
| `home.lock` | TIER_2 | LOCAL_ONLY | `STEP_UP`, `NO_STANDING` |
| `home.alarm` | TIER_2 | LOCAL_ONLY | `STEP_UP`, `NO_STANDING` |
| `vision.person_event` | TIER_0_READ | LOCAL_ONLY | |
| `device.files` | TIER_0_READ | LOCAL_ONLY | |
| `device.status` | TIER_0_READ | CLOUD_OK | |
| `device.clipboard` | TIER_1_REVERSIBLE | LOCAL_ONLY | |
| `device.exec` | TIER_2 | LOCAL_ONLY | |
| `presence.detect` | TIER_0_READ | LOCAL_ONLY | |
| `notify.push` | TIER_0_READ | CLOUD_OK | privacy taken from each notification |
| `approve.strong` | n/a | n/a | `SYSTEM` — provided by approval channels, never planner-invocable (decided 2026-12-09) |

(TIER_2 = `TIER_2_EXTERNAL_OR_PHYSICAL`.) Adding a capability requires an ADR. Unknown capability IDs in a manifest fail validation.

### Tier and privacy floor rules

- Effective tier = max(catalog floor, manifest-declared tier, policy escalations). A manifest declaring a tier below the floor is **rejected at load**, not silently raised, so authors see the mistake.
- Same rule for privacy: manifest may be stricter, never looser.
- `SAFETY_REFLEX` may not appear in a manifest.
- Generated plugins: tier is derived by Skill-Builder from the capability and permissions, never chosen by the LLM.

### Terms-of-service risk

- `tosRisk ∈ {none, gray, violates}`.
- `violates` connectors are installed **disabled**; enabling needs explicit owner config `connectors.<id>.allowTosViolation: true` and is audited.
- `gray` shows a warning at enable time.

### Degradation contract

For a requested capability the capability router tries, in order:
1. an enabled, healthy, platform-matching **autonomous provider** (e.g. `messaging.send`);
2. an **assisted** provider (`messaging.assisted_send`: deep link / pre-filled compose that the owner completes);
3. **notify the owner with copy-ready text** via `NotificationPort` (TIER_0, no approval).

Degradation happens only when the provider reports it did **not** perform the side effect (`UNAVAILABLE`, `UNSUPPORTED`) or is unhealthy/disabled. An ambiguous or failed outcome after a possible side effect is never retried on another provider; the owner is notified. Each step that is itself TIER_2 needs its own approval (approvals are tool- and plugin-bound, ADR-003); the approval UI may offer the next step directly.

### Plugin pinning hash

```
pluginHash = SHA-256(UTF-8(JCS({
  "manifest": <manifest JSON object>,
  "source": "sha256:<hex>",                 // generated: SHA-256 of the JBang source bytes;
                                            // built connector: SHA-256 of the artifact jar,
                                            // or the OCI image digest for container connectors
  "toolDescriptions": [ {"name","description","inputSchema","outputSchema"} ... ]  // sorted by name, as served by tools/list
})))
```

The MCP host recomputes the hash from the live `tools/list` response at mount time; a changed description or schema changes the hash and forces re-approval (red-team 13).

## Consequences

- The planner and policy reason over a fixed catalog of 19 IDs; new device classes need an ADR.
- Rejecting under-floor manifests makes third-party connectors fail loudly.
- Re-approval on every connector upgrade (pluginHash changes) is deliberate friction.
- `approve.strong` is listed for completeness but handled by `ApprovalChannelPort`, not by MCP tools. **Decided 2026-12-09 (owner):** it stays a system capability the planner can never call.

## Alternatives considered

- **Free-form capability strings per connector.** Rejected: no degradation, no floors.
- **Silently raising under-floor tiers.** Rejected in favour of fail-loud.
- **Separate manifest formats for connectors and generated plugins.** Rejected: two validators, two hashing rules.
- **Hashing the manifest only.** Rejected: tool descriptions are a prompt-injection vector and must be pinned.

## Choices made (owner review)

1. Privacy floors not given in the design: LOCAL_ONLY for all `messaging.*`, `call.*`, `home.lock`, `home.alarm`, `device.files`, `device.clipboard`, `device.exec`, `presence.detect`; CLOUD_OK for `home.light`, `home.climate`, `device.status`, `notify.push`.
2. Under-floor tier/privacy in a manifest is a load error (not auto-raise).
3. Flags vocabulary: `REQUIRES_BRIEF`, `STANDING_ONLY`, `STEP_UP`, `NO_STANDING`, `SYSTEM`, plus `UNTRUSTED_TRIGGER_UNDER_STANDING` (false everywhere until the ADR-002 open question is decided).
4. Manifest file name `buddyai-manifest.json`; JSON Schema draft 2020-12.
5. `requiredPermissions` uses a starter vocabulary (see connector-spi-spec); extending it needs architect approval.
6. Only messaging has an assisted variant in the catalog; all other TIER_1/TIER_2 capabilities degrade straight to notify-with-copy. In `CapabilityCatalog` (contracts-spec §4) "degrades to notify-with-copy" is encoded as `degradesTo = null` with `notifyFallback = true` (this includes `messaging.assisted_send`); notify-with-copy is an orchestrator fallback, not a capability (clarified 2026-12-09).
7. `pluginHash` composition as above (manifest + source digest + sorted tool descriptions, JCS).
