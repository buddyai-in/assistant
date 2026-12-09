# ADR-002: Trust levels, privacy classes, risk tiers and taint

- Status: Accepted
- Date: 2026-12-09
- Owner: architect
- Implements: dev-foundation (enums, `Provenance`, `Taint` in contracts), dev-policy (P2 enforcement), dev-llm-mcp (privacy routing)

## Context

The LLM only proposes; the policy engine decides. To decide, policy needs three independent labels on every value and action: who the content came from (trust), where it may travel (privacy), and how bad a wrong action is (risk). Prompt injection arrives through untrusted content (email, chat, calls, web), so labels must follow values through the planner (taint), and must be assigned by the ingress path, never by the content itself.

## Decision

### Trust levels (`TrustLevel`)

| Level | Assigned when | Examples |
|---|---|---|
| `TRUSTED_USER` | Content typed or confirmed by the owner in an authenticated session (passkey / mesh identity) | `UserMessage`, `ApprovalDecision` |
| `VERIFIED_SYSTEM` | Content from a system whose origin is cryptographically or locally verified and which does not relay third-party text | HA state, Frigate events, cron, webhooks with a verified signature, core internals |
| `UNTRUSTED_EXTERNAL` | Anything containing third-party-controlled content, or unverified origin | `MessageReceived`, `CallEvent`, email bodies, web pages, unsigned webhooks, connector tool output that relays external data |

- Order (most to least trusted): `TRUSTED_USER > VERIFIED_SYSTEM > UNTRUSTED_EXTERNAL`. Combining values yields the **minimum** trust.
- LLM output inherits the minimum trust of everything in its context window.
- Trust is set by the ingress adapter (surface, connector SDK, event bus). Content cannot raise its own trust. Only an owner confirmation (`TRUSTED_USER`) can promote a proposed fact.
- **Fact write gate:** canonical `facts` / `fact_versions` may be written only from `TRUSTED_USER` or `VERIFIED_SYSTEM` provenance. `UNTRUSTED_EXTERNAL` content may only create fact *proposals* that stay non-canonical until the owner confirms.

### Privacy classes (`PrivacyClass`)

| Class | Meaning |
|---|---|
| `CLOUD_OK` | May be sent to cloud LLMs and third-party relays |
| `LOCAL_ONLY` | Never leaves owner-controlled hosts (no cloud model, no third-party push relay in clear) |
| `NEVER_LOG` | `LOCAL_ONLY` plus: never written in clear to logs, audit payloads, memory chunks or prompts persisted anywhere; audit stores a digest and a redaction marker |

- Strictness order: `CLOUD_OK < LOCAL_ONLY < NEVER_LOG`. Combining yields the **maximum** (strictest).
- core-llm routes a prompt to a cloud provider only if every segment is `CLOUD_OK`; otherwise to a local model, or fails closed if none is configured.
- Outbound ports declare a privacy ceiling; content above the ceiling is replaced by a generic pointer (see orchestrator-ports-spec).
- Catalog privacy is a floor, like risk: a connector may declare stricter, never looser.

### Risk tiers (`RiskTier`)

| Tier | Policy |
|---|---|
| `TIER_0_READ` | Execute without approval; audited |
| `TIER_1_REVERSIBLE` | Execute without per-call approval; audited; must be undoable or harmless (draft, light, climate, clipboard) |
| `TIER_2_EXTERNAL_OR_PHYSICAL` | Requires a hash-bound single-use approval (ADR-003) or a matching standing approval; some capabilities add step-up or a brief |
| `SAFETY_REFLEX` | Deterministic Home Assistant automations (fire/CO egress unlock, leak shut-off, relock timer). No LLM, no orchestrator call path. Never appears in a `ToolCallProposal`. |

- Ordering for the planner path: `TIER_0_READ < TIER_1_REVERSIBLE < TIER_2_EXTERNAL_OR_PHYSICAL`. `SAFETY_REFLEX` is outside the order; any comparison with it throws.
- **Effective tier** = max(catalog floor, connector-declared tier, policy escalations). Connectors may raise, never lower (ADR-005).
- Policy escalations in P2 (dev-policy) may only raise tiers.

### Taint

- Every value carries a `Provenance` (source, trust, privacy, origin event id, observed time). A `Taint` is the union over all provenances that influenced a proposal (trigger event, retrieved memory, tool outputs, LLM context).
- **Rule T1:** if a proposal's `Taint` contains `UNTRUSTED_EXTERNAL` and its effective tier is `TIER_2_EXTERNAL_OR_PHYSICAL`, policy rejects it unless the owner has an **active session** at proposal time. With an active session it still needs a normal TIER_2 approval.
- **Rule T2:** taint is never cleared by summarisation or LLM rewriting; only an owner action (typing the content, or confirming a proposal) creates new `TRUSTED_USER` provenance.
- **Rule T3:** privacy propagates the same way: an LLM output derived from `LOCAL_ONLY` input is `LOCAL_ONLY`.

## Consequences

- Every contracts type that carries content carries `Provenance` or `Taint`; this is enforced in compact constructors (non-null).
- An inbound email can at most cause a draft (`messaging.draft`, TIER_1) or a notification unless the owner is actively present.
- Cloud LLM usefulness drops for `LOCAL_ONLY` capabilities; local model support is required for messaging features.
- `call.screen` conflicts with T1 (its trigger is always an untrusted inbound call); resolved by decision 5 below (owner-enabled standing approval, default off).

## Alternatives considered

- **Numeric trust scores.** Rejected: not auditable, invites threshold tuning.
- **Two privacy classes (local/cloud).** Rejected: logs and audit need a separate never-persist class.
- **Letting connectors lower tiers for "safe" variants.** Rejected: a malicious or buggy connector could downgrade a send.
- **Clearing taint after LLM summarisation.** Rejected: classic injection laundering path.

## Choices made (owner review)

1. **Active session** = an owner session on a surface authenticated by passkey or native device key, with owner interaction within the last **10 minutes**, not explicitly ended. Configurable down, not up, in `buddyai.yaml` (`policy.activeSessionIdleMinutes`, max 10).
2. `NEVER_LOG` implies `LOCAL_ONLY`.
3. Privacy is a floor in the catalog, same as tiers.
4. `UserMessage` always carries `TRUSTED_USER`; messages from household members other than the owner are not modelled yet (no multi-user requirement in the design).

## Decisions (owner, 2026-12-09)

5. **Decided 2026-12-09 (owner) — `call.screen` vs T1.** `call.screen` always has an `UNTRUSTED_EXTERNAL` trigger (inbound `CallEvent`), so T1 would block it whenever the owner is away. Resolution: inbound screening is allowed **only** under a valid standing approval for `call.screen` that the owner has explicitly enabled; **default off**. Mechanism (P6; contracts change via ADR amendment, `CapabilityFlag` is not extended in P0): a catalog marker set only for `call.screen`; when the owner has enabled it, a valid, unrevoked, unexpired standing approval (ADR-003) satisfies T1 for that capability only. No standing approval enabled ⇒ T1 applies unchanged (fail closed). All other T1 cases are unaffected. Implementation in P6 (dev-voice with dev-policy).
6. **Decided 2026-12-09 (owner) — secret-broker audit.** The secret broker sends audit events to core-audit (token issued, scope, requester, TTL, denial, rotation) and **never** secret values or token material. Audit events carry metadata only; the broker does not keep a separate authoritative log. Implementation in P2 (dev-secrets with dev-audit); the transport must not give the broker a compile-time dependency on `core/*` beyond what ADR-001 allows (secret-broker may depend only on common, contracts, secret-client).
7. **Decided 2026-12-09 (owner) — `approve.strong`.** Remains a `SYSTEM` capability (ADR-005): provided only by `ApprovalChannelPort`, never planner-invocable, never declarable in a manifest.
