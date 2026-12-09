# P0 Foundation — kickoff plan

- Author: architect, 2026-12-09
- Inputs: ADR-001..005, docs/specs/contracts-spec.md, connector-spi-spec.md, orchestrator-ports-spec.md
- TLs may split tasks further in their own `docs/plans/<team>-P0.md`; IDs below stay stable.
- Branch per task: `<team>/<task-id>-<slug>`; every task is test-first and reports command + output.
- Spikes live in `spikes/<task-id>/` (outside the Maven reactor) and end with a short report `docs/spikes/<task-id>.md`; spikes do not block the gate (except where marked).

## Core Platform (lead: tl-core-platform)

| ID | Task | Owner | Depends on | Acceptance test | Status |
|---|---|---|---|---|---|
| CP-P0-01 | Parent POM `buddyai-parent` (Java 25 `release`, UTF-8, reproducible `outputTimestamp`, plugin versions) and full module skeleton per ADR-001 §2 (empty modules, one placeholder test each; `mobile/` excluded) | dev-foundation | — | `mvn -B -q verify` passes on the whole reactor; `mvn -q help:evaluate -Dexpression=project.modules` lists every module of ADR-001 | Done |
| CP-P0-02 | `buddyai-bom` with pinned versions (Jackson 3, JSpecify, JUnit 6 via `junit-bom`, AssertJ, ArchUnit, Testcontainers, jOOQ, Flyway, sqlite-jdbc, PostgreSQL JDBC, HikariCP, MCP Java SDK BOM, Spring Boot BOM import for core-app/surfaces only) | dev-foundation | CP-P0-01 | `mvn -B verify` with enforcer `dependencyConvergence` green; CI script `scripts/check-no-versions.sh` finds no `<version>` on dependencies in module POMs | Done |
| CP-P0-03 | `buddyai-common` JSON + hash: `Jcs`, `JcsException`, `CanonicalJson`, `BuddyJson`, `Sha256`, `Sha256Digest` (contracts-spec §1) | dev-foundation | CP-P0-01 | `mvn -B -pl foundation/buddyai-common test` — golden vectors V1, V2, V3, SHA-256 sanity, all 4 negative vectors pass | Done |
| CP-P0-04 | `buddyai-common` ids/time/result: `Ulid` (monotonic), `MutableInstantSource` (test-jar), `Result`; `module-info.java` for common | dev-foundation | CP-P0-01 | Tests: ULID regex, monotonic ordering of 10 000 ids in one ms, timestamp round trip, JPMS module resolves (`--module-path` test run) | Done |
| CP-P0-05 | contracts: `TrustLevel`, `PrivacyClass`, `Provenance`, `Taint`, `RiskTier`, `CapabilityId`, `CapabilityFlag`, `CapabilityDescriptor`, `CapabilityCatalog` (contracts-spec §2–4, ADR-005 table) | dev-foundation | CP-P0-03, CP-P0-04 | Invariant test per row of §2–4; catalog test asserts all 19 rows match ADR-005 exactly; `RiskTier.max(SAFETY_REFLEX, …)` throws | Done |
| CP-P0-06 | contracts: tool + plugin types (`ToolName`, `ToolSchema`, `ToolCallProposal`, `ToolCallStatus`, `ToolCallResult`, `Platform`, `TosRisk`, `HealthCheckSpec`, `SecretRequirement`, `CapabilityDeclaration`, `PluginManifest`) | dev-foundation | CP-P0-05 | Invariant tests incl. under-floor tier rejected, `any`+`linux` rejected; Jackson round trip of a sample manifest equals input after JCS | Done |
| CP-P0-07 | contracts: approval types (`ApproverFactor`, `ApproverPolicy`, `ApprovalBinding`, `ApprovalRequest`, `ApprovalGrant`, `ApprovalOutcome`, `ApprovalState`, `StandingApproval`) | dev-foundation | CP-P0-05, CP-P0-06 | Golden vectors V4, V5, V6, V7 as recomputed with `"v":1` (contracts-spec §10: V4 `sha256:e5853e9e…57af6f`, V5 `sha256:a7883fe4…b3b6b9`, V6 `sha256:3e5eba02…231ab7`, V7 `sha256:c3b743ed…7f748d`) pass byte-for-byte and hash-for-hash; a binding with `v` ≠ 1 is rejected; `ApprovalRequest` with wrong `bindingHash` throws; TTL > 15 min throws; standing approval on `home.lock` throws | Done |
| CP-P0-08 | contracts: sealed `Event` hierarchy (8 records + `AttachmentRef`, `CallEventKind`) with Jackson polymorphism | dev-foundation | CP-P0-05, CP-P0-07 | Round-trip test per subtype with `"type"` discriminator; trust/privacy invariant tests per contracts-spec §8; unknown `type` fails | Done |
| CP-P0-09 | contracts: ports (`NotificationPort`, `ApprovalChannelPort`, `EventIngressPort` + records/enums) ; `buddyai-plugin-api` skeleton (empty API package, `module-info`) ; `module-info` for contracts | dev-foundation | CP-P0-07, CP-P0-08 | Compiles as JPMS modules; invariant tests for `Notification`, `NotificationAction`, `SessionRef`; plugin-api has zero internal dependencies (`mvn dependency:tree` check in test) | Done |
| CP-P0-10 | maven-enforcer rules: global bans (ADR-001 §4) + per-group `bannedDependencies` (§3) | dev-foundation | CP-P0-02 | maven-invoker ITs: fixture connector module depending on `buddyai-core-memory` fails; fixture core module depending on `spring-context` fails; clean reactor passes; a version-alignment test fails if `buddyai-core-app` or any `surfaces` module resolves any dependency version different from `buddyai-bom` (ADR-001 Amendment 1) | Done |
| CP-P0-11 | ArchUnit base rules in `tests/buddyai-architecture-tests` (ADR-001 §5 rules 1–7) | dev-foundation | CP-P0-01, CP-P0-09 | Each rule has a negative fixture package that the rule must reject (test asserts the violation is reported); rules pass on the real reactor; proves `archunit-junit5` 1.5.1 runs on JUnit Platform 6 (rule tests are discovered and executed, test count > 0; fallback per ADR-001 Amendment 1) | Done |
| CP-P0-12 | `buddyai-connector-spi`: manifest JSON Schema resource + SPI interfaces/records from connector-spi-spec §2, §5 | dev-foundation | CP-P0-06 | Schema validates 3 valid sample manifests and rejects 8 invalid ones (one per rule in §2, incl. `approve.strong`, bare `*` egress, `any`+`linux`); SPI compiles against contracts only | Done |

## Extensibility & Quality (lead: tl-extensibility-quality)

| ID | Task | Owner | Depends on | Acceptance test | Status |
|---|---|---|---|---|---|
| XQ-P0-01 | CI matrix skeleton (GitHub Actions): `mvn -B verify` on ubuntu (amd64 + arm64), macOS (arm64), Windows (amd64); Temurin 25; Maven cache; test reports uploaded | dev-qa | CP-P0-01 | A PR run shows green jobs on all 4 runners; a deliberately failing test turns the matrix red | Done |
| XQ-P0-02 | Multi-arch container image skeleton for core-app (linux/amd64, linux/arm64) built in CI (no push) | dev-qa | CP-P0-01, XQ-P0-01 | CI job builds both platforms with buildx; image runs `java -version` as non-root | Done |
| XQ-P0-03 | Storage-conformance harness `tests/buddyai-storage-conformance` per ADR-004: `StorageFixture` for SQLite (WAL, FTS5, sqlite-vec loaded) and PostgreSQL (`pgvector/pgvector:pg17` via Testcontainers); abstract test base runs each test on both | dev-qa | CP-P0-02 | Smoke tests pass on both engines: migration applies, FTS returns ranked match, vector KNN returns the nearest row, conditional UPDATE consume succeeds exactly once under 2 concurrent attempts; Linux CI runs both, macOS/Windows run SQLite | Done |
| XQ-P0-04 | Gate job: run golden-vector tests (CP-P0-03, CP-P0-07) on all CI OSes and publish results; write `docs/plans/gate-P0-report.md` | dev-qa | XQ-P0-01, CP-P0-03, CP-P0-07 | Report lists each gate criterion below with command, runner and result | In progress (CI job merged; report pending) |
| XQ-P0-05 (spike) | Telephony media stream spike: provider-style WebSocket media stream (μ-law 8 kHz frames) into a Java pipeline on virtual threads; latency measurement harness | dev-voice | — | Replay of a recorded stream fixture through the harness prints p50/p95 frame-in → pipeline-out latency; report in `docs/spikes/XQ-P0-05.md` | Report filed (`extensibility-quality/XQ-P0-05-telephony-spike`, merged) |
| XQ-P0-06 (spike) | Skill-Builder sandbox image (distroless JRE 25 + JBang, non-root, read-only rootfs) and static scanner prototype (JavaParser AST + ArchUnit + SpotBugs/FindSecBugs) | dev-skillbuilder | — | `docker run --network=none --read-only` runs a hello JBang plugin; an egress probe inside fails; scanner flags fixtures using `Runtime.exec`, `ProcessBuilder`, reflection, `java.net.Socket`, and passes a clean fixture | Report filed (`extensibility-quality/XQ-P0-06-sandbox-spike`, merged); bytecode scanning pass deferred to P7 |

## Connectors & Edge (lead: tl-connectors)

| ID | Task | Owner | Depends on | Acceptance test | Status |
|---|---|---|---|---|---|
| CN-P0-01 (spike) | TDLib Java bindings spike: build/load TDLib on Linux and macOS, receive an update, map it to a `MessageReceived` JSON shape (contracts-spec §8) | dev-messaging | CP-P0-08 for final mapping (can start on the spec) | Recorded TDLib update fixture maps to a `MessageReceived` that round-trips through contracts Jackson; native load works on Linux amd64 + macOS arm64; report `docs/spikes/CN-P0-01.md` | Report filed (merged); Linux aarch64 verified, Linux amd64 and macOS arm64 not verified |
| CN-P0-02 (spike) | signal-cli JSON-RPC spike as a **separate process** (GPL isolation), receive envelope → `MessageReceived` | dev-messaging | CP-P0-08 for final mapping | Test starts signal-cli in JSON-RPC mode (container), reads a fixture envelope; `mvn dependency:tree` shows no signal-cli artifacts on the classpath; report `docs/spikes/CN-P0-02.md` | Report filed (merged) |
| CN-P0-03 (spike) | Home Assistant safety-reflex automations in `deploy/homeassistant/`: fire/CO egress unlock, leak valve shut-off, 45 s relock timer in HA, door-left-open escalation (no LLM, no orchestrator dependency) | dev-home-vision | — | `hass --script check_config` passes in the `homeassistant/home-assistant` container; a scripted scenario run in that container (template sensors toggled via REST) shows each automation firing and the relock after 45 s; report `docs/spikes/CN-P0-03.md` | Report filed (merged); automations need tl-connectors safety review before P5 use |

## P0 gate criteria (architect signs `docs/plans/gate-P0.md`)

1. **Golden canonical-hash tests pass** (design gate): V1–V7, SHA-256 sanity and negative vectors from contracts-spec §10 pass on Linux, macOS and Windows CI runners.
2. `mvn -B verify` is green on the full reactor on the CI matrix (XQ-P0-01).
3. A deliberately forbidden dependency fails the build (CP-P0-10 invoker ITs) and every ArchUnit rule rejects its negative fixture (CP-P0-11).
4. All contracts types in contracts-spec §2–9 exist with the specified signatures; every invariant row has a test; every event subtype and `PluginManifest` round-trips through Jackson.
5. Manifest JSON Schema accepts the valid samples and rejects the invalid ones (CP-P0-12).
6. Storage-conformance harness smoke tests pass on SQLite and PostgreSQL (XQ-P0-03).
7. ADR-001..005 are Accepted; any deviation found during implementation is recorded as an ADR amendment before the gate.
8. Spike reports XQ-P0-05, XQ-P0-06, CN-P0-01..03 are filed (findings may be negative; they inform P3–P7 and do not fail the gate).
9. dev-qa's `docs/plans/gate-P0-report.md` shows each criterion with the command, runner and result, and the architect has checked the tests actually ran (test counts, not just exit codes).

## Decisions (2026-12-09)

The owner decided the five open questions:

1. **Approval binding version.** Both the per-action and the standing-approval binding carry `"v":1` (integer). Future binding changes bump `v`; verifiers reject unknown `v`. ADR-003 and contracts-spec §7/§10 updated; golden vectors V4–V7 recomputed (V1–V3 unchanged).
2. **Test framework.** JUnit 6 (Jupiter) in all modules, version managed only in `buddyai-bom` (ADR-004 choice 9).
3. **`call.screen` vs taint rule T1.** Inbound screening is allowed only under a standing approval the owner explicitly enables; default off (ADR-002 decision 5). Implementation in P6.
4. **Secret-broker audit.** The broker sends audit events (never secret values) to core-audit (ADR-002 decision 6, ADR-001 choice 8). Implementation in P2.
5. **`approve.strong`.** Stays a `SYSTEM` capability the planner can never call (ADR-002 decision 7, ADR-005).

## Follow-ups from XQ-P0-01..03 review (must close before P1)

| ID | Task | Owner | Acceptance test | Status |
|---|---|---|---|---|
| XQ-P0-07 | sqlite-vec supply chain: commit `sqlite-vec.sha256` with origin + reviewer sign-off, add a fetch script whose output CI caches; tests must not fetch from GitHub (prefer a pinned artifact in our own Maven repository) | dev-qa | Storage-conformance tests pass with network disabled after one fetch; a tampered archive is rejected | Done |
| XQ-P0-08 | Pin `pgvector/pgvector:pg17` by digest; MigrationParityTest compares the resulting schemas of both engines, not only file names | dev-qa | Parity test fails when one dialect's migration diverges in schema | Done |

## Spike notes (2026-12-09)

- XQ-P0-05 and XQ-P0-06 reports are filed on their branches and count toward gate criterion 8 once merged to main.
- XQ-P0-06: the bytecode scanning pass of the static scanner is deferred to P7 (Skill-Builder); the P0 spike covers the source-level checks only. Tracked for the P7 plan.
