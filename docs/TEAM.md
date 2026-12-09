# BuddyAI team charter

21 agents: 1 architect, 5 team leads (TL), 15 engineers. Agent definitions are in `.claude/agents/`.

## Org chart

| Team | Lead | Engineers | Owns |
|---|---|---|---|
| Architecture | `architect` | - | ADRs, `buddyai-contracts` API, `buddyai-connector-spi`, dependency rules, phase gate sign-off |
| 1. Core Platform | `tl-core-platform` | `dev-foundation`, `dev-memory`, `dev-audit` | Build, foundation modules, Unified Memory Layer, audit chain |
| 2. Security | `tl-security` | `dev-policy`, `dev-approvals`, `dev-secrets` | Policy engine, approvals and passkeys, mesh identity, secret broker |
| 3. Orchestration & Surfaces | `tl-orchestration` | `dev-orchestrator`, `dev-llm-mcp`, `dev-surfaces` | Event bus, planner loop, LLM router, MCP host, capability router, PWA, CLI |
| 4. Connectors & Edge | `tl-connectors` | `dev-messaging`, `dev-home-vision`, `dev-edge` | Messaging, home and door, device agent, platform packs |
| 5. Extensibility & Quality | `tl-extensibility-quality` | `dev-voice`, `dev-skillbuilder`, `dev-qa` | Voice agent, Skill-Builder, TCK, red-team, e2e, CI, release integrity |

## Task split by phase

Gate = the exit test from the design doc roadmap. "Spike" = early prototype against contracts so later teams are not idle.

| Phase | Gate | Work and owner |
|---|---|---|
| P0 Foundation | Golden canonical-hash tests pass | architect: ADR-001..005, contracts API, connector SPI draft · dev-foundation: parent POM, BOM, module skeleton, common (JCS, SHA-256, ULID, Clock), contracts records, enforcer + ArchUnit base · dev-qa: CI matrix skeleton, storage-conformance harness · spikes: dev-messaging (TDLib, signal-cli), dev-voice (telephony media stream), dev-skillbuilder (sandbox image, static scanner), dev-home-vision (HA safety-reflex automations) |
| P1 Memory & audit | Chain verify, write-gating, conformance on SQLite + PostgreSQL | dev-memory: chunks, vectors, FTS, RRF, facts, graph, working state, ONNX embeddings, jOOQ, Flyway · dev-audit: hash chain, per-record encryption, anchors, ForgetService, Litestream, lite-to-standard migration · dev-qa: conformance suite |
| P2 Security & broker | Replay, TOCTOU, hash mismatch fail closed | dev-policy: policy engine, tiers, taint, quarantine, OTP blocker · dev-approvals: approval protocol, standing approvals, mesh identity (serve headers, whois, HMAC) · dev-secrets: broker, vault, scoped tokens, secret-client · dev-qa: red-team 6, 8, 9, 10 |
| P3 Orchestrator & surfaces | Echo MCP end to end; approval round trip on a phone | dev-orchestrator: event bus, planner loop, idempotency, budgets, cron, core-app, config loader · dev-llm-mcp: LLM providers + router, MCP host, transports, capability router, connector SDK · dev-surfaces: REST, WebSocket, PWA approval inbox, setup wizard, ntfy, Telegram bot, `buddy` CLI · dev-approvals: WebAuthn with dev-surfaces · dev-surfaces builds the UI from docs/ui/ and docs/specs/ui-direction.md |
| P4 First connectors | Email draft-and-send e2e; injection red-team passes | dev-messaging: email (IMAP/SMTP, Gmail, Graph), Telegram, Signal, Matrix, SMS provider, WhatsApp assisted · dev-edge: device-agent (Linux, Windows, macOS), native image, jpackage, QR pairing · dev-qa: connector TCK, e2e email, red-team 1, 2, 3, 7, 14, 16, 17 |
| P5 Home & door | Photo-spoof and HA-restart tests; auto-unlock last | dev-home-vision: HA, MQTT, Frigate, ONVIF connectors, door-vision state machine, presence verification · dev-qa: red-team 4, 5 |
| P6 Voice agent | Off-script and data-request tests; disclosure on every call | dev-voice: telephony SPI + providers, STT/TTS SPI, call briefs, take-over, Funnel ingress · dev-qa: red-team 18 |
| P7 Skill-Builder | Malicious-plugin corpus blocked; egress probe fails | dev-skillbuilder: core-skillbuilder pipeline, plugin-kit, pin + hot-mount, rollback · dev-qa: red-team 12, 13, plugin corpus |
| P8 Platform packs | Preset e2e per platform on CI matrix | dev-edge: apple-pack, Android app, thin iOS/watchOS app · dev-surfaces: PWA polish · dev-qa: platform matrix, release signing, SBOM |

## Review chain
engineer -> their TL (code, tests, rules in CLAUDE.md) -> architect (only for cross-team interfaces, contracts, SPI, dependency rules, and every phase gate).

## How to run this team in Claude Code
Subagents cannot start other subagents, so the main session dispatches work and relays results:
1. "Use the architect agent to write the P0 ADRs and freeze the contracts API."
2. "Use tl-core-platform to break P0 into tasks in docs/plans/core-platform-P0.md."
3. For each task, start the named engineer in an isolated worktree, e.g. "Use dev-foundation on task CP-P0-01."
4. "Use tl-core-platform to review the diff for CP-P0-01." Fix, then merge.
5. At the end of a phase: "Use dev-qa to run the P0 gate, then the architect to sign it off."

Teams run in parallel where the table allows; a phase starts only after the previous gate is signed off.

## Plan file format (docs/plans/<team>-P<n>.md)
| ID | Task | Owner | Depends on | Acceptance test | Status |

## Build hygiene
- Before merging into `main`, run `BUDDYAI_REQUIRE_POSTGRES=true mvn -B clean verify` (JDK 25). A plain `verify` can pass or fail on stale files left in `target/` (for example a deleted migration that Flyway still sees).
- If Testcontainers cannot reach Docker from an agent's sandbox, the agent stops and reports it. Agents never disable the sandbox.
