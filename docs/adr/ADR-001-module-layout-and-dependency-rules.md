# ADR-001: Module layout and dependency rules

- Status: Accepted
- Date: 2026-12-09
- Owner: architect
- Implements: dev-foundation (CP-P0-01, CP-P0-02, CP-P0-10, CP-P0-11)

## Context

BuddyAI is a Maven multi-module Java 25 project with a hard security boundary: `core/*` (orchestrator, policy, secret broker, memory, audit) must stay immutable at runtime and must never be reachable from generated code, connectors or edge agents. Spring Boot is allowed only in `core-app` and `surfaces/*`; everything else is plain Java plus the official MCP Java SDK. The rules have to be machine-checked, not reviewed by eye, because 15 engineers work in parallel.

## Decision

### 1. Coordinates and packages

| Item | Value |
|---|---|
| groupId | `in.buddyai` |
| Parent POM artifactId | `buddyai-parent` (root `pom.xml`) |
| BOM artifactId | `buddyai-bom` (`bom/pom.xml`) |
| Module artifactIds | `buddyai-<module>` |
| Base package | `in.buddyai.assistant` |
| Package per module | `in.buddyai.assistant.<module-name-without-buddyai-prefix, dashes removed or dotted>` (table below) |
| JPMS module name | equal to the module's root package |

### 2. Module tree (Maven reactor)

```
pom.xml                                   buddyai-parent
bom/                                      buddyai-bom
foundation/  (group pom: buddyai-foundation)
  buddyai-common                          in.buddyai.assistant.common
  buddyai-contracts                       in.buddyai.assistant.contracts
  buddyai-plugin-api                      in.buddyai.assistant.plugin.api
  buddyai-secret-client                   in.buddyai.assistant.secret.client
spi/  (group pom: buddyai-spi)
  buddyai-connector-spi                   in.buddyai.assistant.connector.spi
  buddyai-connector-sdk-java              in.buddyai.assistant.connector.sdk
  buddyai-connector-tck                   in.buddyai.assistant.connector.tck
core/  (group pom: buddyai-core)
  buddyai-core-audit                      in.buddyai.assistant.core.audit
  buddyai-core-memory                     in.buddyai.assistant.core.memory
  buddyai-core-security                   in.buddyai.assistant.core.security
  buddyai-core-llm                        in.buddyai.assistant.core.llm
  buddyai-core-mcp-host                   in.buddyai.assistant.core.mcphost
  buddyai-core-capability-router          in.buddyai.assistant.core.capability
  buddyai-core-orchestrator               in.buddyai.assistant.core.orchestrator
  buddyai-core-skillbuilder               in.buddyai.assistant.core.skillbuilder
  buddyai-core-app                        in.buddyai.assistant.core.app        (Spring Boot)
broker/  (group pom: buddyai-broker)
  buddyai-secret-broker                   in.buddyai.assistant.secret.broker
surfaces/  (group pom: buddyai-surfaces)  (Spring Boot allowed)
  buddyai-surface-web                     in.buddyai.assistant.surface.web
  buddyai-surface-ntfy                    in.buddyai.assistant.surface.ntfy
  buddyai-surface-telegram                in.buddyai.assistant.surface.telegram
connectors/  (group pom: buddyai-connectors)
  messaging/buddyai-connector-<name>      in.buddyai.assistant.connector.<name>
  voice/buddyai-connector-voice           in.buddyai.assistant.connector.voice
  home/buddyai-connector-<name>           in.buddyai.assistant.connector.<name>
  llm/buddyai-connector-llm-<name>        in.buddyai.assistant.connector.llm.<name>
edge/  (group pom: buddyai-edge)
  buddyai-device-agent                    in.buddyai.assistant.edge.agent
  buddyai-apple-pack                      in.buddyai.assistant.edge.apple
mesh/  (group pom: buddyai-mesh-parent)
  buddyai-mesh                            in.buddyai.assistant.mesh
plugin-kit/  (group pom: buddyai-plugin-kit)
  buddyai-plugin-template                 in.buddyai.assistant.plugin.template
  buddyai-plugin-contract-tests           in.buddyai.assistant.plugin.contracttests
  sandbox-image/                          (Dockerfile only, not a Java module)
distribution/
  buddyai-distribution                    (assembly, container images, no Java code)
tests/  (group pom: buddyai-tests)
  buddyai-storage-conformance             in.buddyai.assistant.tests.storage
  buddyai-architecture-tests              in.buddyai.assistant.tests.arch
  buddyai-redteam                         in.buddyai.assistant.tests.redteam
  buddyai-e2e                             in.buddyai.assistant.tests.e2e
mobile/                                   (NOT in the Maven reactor; Gradle / Xcode)
```

In P0 every Java module exists as an empty skeleton (POM + `module-info.java` where noted in the plan + one placeholder test) so `mvn verify` runs on the whole reactor.

### 3. Allowed internal dependencies

"→" means *may depend on*. Anything not listed is forbidden. Transitive reach does not grant permission: a module may only *use* types from modules listed in its own row.

| Module | May depend on (internal) |
|---|---|
| buddyai-common | nothing internal |
| buddyai-contracts | common |
| buddyai-plugin-api | nothing internal |
| buddyai-secret-client | common, contracts |
| buddyai-connector-spi | common, contracts |
| buddyai-connector-sdk-java | common, contracts, connector-spi, secret-client |
| buddyai-connector-tck | common, contracts, connector-spi, connector-sdk-java (test scope libs allowed) |
| core-audit | common, contracts |
| core-memory | common, contracts, core-audit |
| core-security | common, contracts, core-audit, core-memory (read-only API only) |
| core-llm | common, contracts, core-security |
| core-mcp-host | common, contracts, core-security, secret-client |
| core-capability-router | common, contracts, connector-spi, core-security, core-mcp-host |
| core-orchestrator | common, contracts, core-audit, core-memory, core-security, core-llm, core-mcp-host, core-capability-router |
| core-skillbuilder | common, contracts, plugin-api, core-audit, core-security |
| core-app | all core-*, surfaces/*, common, contracts, secret-client |
| secret-broker | common, contracts, secret-client |
| surfaces/* | common, contracts (ports live in contracts, see below) |
| connectors/*, edge/*, mesh | common, contracts, connector-spi, connector-sdk-java, secret-client. Never `core/*`, never `broker/*`. |
| plugin-kit/* | plugin-api (template); plugin-contract-tests may add connector-tck |
| Generated plugins (runtime, JBang) | plugin-api only |
| tests/* | anything |
| distribution | anything (packaging only) |

Orchestrator ports (`NotificationPort`, `ApprovalChannelPort`, `EventIngressPort`) are interfaces in `buddyai-contracts` package `in.buddyai.assistant.contracts.port`, so "surfaces → contracts + orchestrator ports" is satisfied by "surfaces → contracts". core-orchestrator implements `EventIngressPort` and consumes the two outbound ports; core-app wires the surface beans in.

### 4. External dependency rules

| Rule | Scope |
|---|---|
| `org.springframework*` banned | every module except core-app and surfaces/* |
| `io.modelcontextprotocol.sdk:*` allowed | core-mcp-host, connector-sdk-java, connectors/*, edge/*, plugin-kit template runtime |
| GPL/AGPL artifacts banned on the classpath (signal-cli, Piper fork run as processes) | all modules |
| `commons-logging`, `log4j:log4j` (1.x) banned | all |
| JUnit 6 (Jupiter)/AssertJ/ArchUnit/Testcontainers only in `test` scope | all except tests/*, connector-tck, plugin-contract-tests |
| No `<version>` on dependencies in module POMs; versions come from `buddyai-bom` | all |

### 5. Code-level rules (ArchUnit, in `tests/buddyai-architecture-tests`)

1. Package dependency rules mirroring table 3 (layered by root package).
2. No class outside `in.buddyai.assistant.core..` may access `in.buddyai.assistant.core..` (except core-app wiring and tests).
3. Nothing in `in.buddyai.assistant.plugin.generated..` may access anything outside `in.buddyai.assistant.plugin.api..`, `java..` (minus `java.lang.reflect`, `java.lang.invoke`, `java.lang.ProcessBuilder`, `java.lang.Runtime`) — the full allowlist is owned by dev-skillbuilder and reviewed by architect in P7.
4. `System.out` / `System.err` field access forbidden outside an allowlist: the JSON-RPC STDIO transport class in connector-sdk-java (stdout) and logging bootstrap (stderr).
5. `System.getenv` forbidden outside `in.buddyai.assistant.core.app.config` and `in.buddyai.assistant.secret.broker.bootstrap` (secrets never come from env; only non-secret `BUDDYAI_*` config).
6. `org.springframework..` not accessed outside core-app and surfaces.
7. Records in `in.buddyai.assistant.contracts..` must be `final` records or enums or sealed interfaces; no public mutable fields; no setters.

### 6. Enforcement

- maven-enforcer-plugin in the parent: `requireJavaVersion [25,)`, `requireMavenVersion [3.9.9,)`, `dependencyConvergence`, `banDuplicatePomDependencyVersions`, global bans from table 4.
- Each group POM (`foundation/pom.xml`, `core/pom.xml`, …) adds a `bannedDependencies` rule that bans every `in.buddyai:*` artifact not allowed for that group, with per-module overrides where table 3 is narrower than the group (e.g. core-audit).
- `tests/buddyai-architecture-tests` depends on all Java modules and runs the ArchUnit rules over the whole classpath.
- Both mechanisms have a negative fixture: a module/class that violates a rule must fail the build (run via maven-invoker-plugin for enforcer, a test asserting the rule fails on a fixture package for ArchUnit).

## Consequences

- A connector or generated plugin cannot compile against core types; a reviewer cannot wave a violation through.
- Ports in contracts make contracts slightly larger but avoid a new `orchestrator-api` module and keep surfaces decoupled from core.
- Group-level enforcer rules mean adding a module to the wrong folder fails fast; moving modules requires an ADR update.
- `mobile/` outside the reactor means Android/iOS builds are separate CI jobs.

## Alternatives considered

- **JPMS alone for boundaries.** Rejected as the only mechanism: Spring Boot and test tooling still run partly on the classpath, and JPMS does not express "must not depend on". JPMS is still used for common, contracts, plugin-api.
- **Separate `buddyai-orchestrator-api` module for ports.** Not in the approved layout; adds a module for three interfaces.
- **ArchUnit rules duplicated per module.** Rejected: one whole-classpath test module is simpler and cannot be skipped by one team.
- **Gradle.** Rejected: design mandates Maven.

## Choices made (owner review)

1. Ports placed in `buddyai-contracts` (`...contracts.port`) rather than in core-orchestrator.
2. Surfaces are libraries assembled into the core-app process (single process in `lite`), not separate Spring Boot apps.
3. ArchUnit rules live in a new test module `tests/buddyai-architecture-tests` (not listed in the design but under `tests/`).
4. `mobile/` is outside the Maven reactor.
5. `buddyai-plugin-api` depends on nothing internal (not even common) so generated plugins have the smallest possible surface.
6. Spikes in P0 live under `spikes/<task-id>/`, outside the reactor, and are deleted or promoted by the owning TL afterwards.
7. Build baseline: Maven 3.9.9+, maven-compiler `release 25`, UTF-8 sources, reproducible-build `project.build.outputTimestamp` set in the parent.
8. **Decided 2026-12-09 (owner):** the secret broker sends audit events (metadata only, never secret values) to core-audit; see ADR-002 "Decisions". Implementation in P2.
9. JSON: Jackson 3 (`tools.jackson`) for databind; `buddyai-contracts` depends only on `jackson-annotations`. Nullability: JSpecify annotations.
10. MCP: `io.modelcontextprotocol.sdk:mcp-bom` imported in `buddyai-bom`, pinned to the latest stable release at P0 start (dev-foundation records the exact version in the BOM).
11. Spring Boot 4.0.x BOM is imported only in the core-app and surfaces group POMs, not in `buddyai-bom`'s global management, so plain modules cannot pick up Boot-managed versions by accident.

## Amendment 1 (2026-12-09)

Recorded after the team-lead review of CP-P0-01/02 (merged). Versions below are the ones actually pinned; `bom/pom.xml` and the parent `pom.xml` are authoritative.

| Item | ADR said | Actual | Risk | Ruling |
|---|---|---|---|---|
| Spring Boot BOM (parent property `spring-boot.version`) | 4.0.x | 4.2.0 | Low | Accepted. Choice 11 is unchanged: the Boot BOM is imported only in core-app and surfaces group POMs. |
| Jackson (`tools.jackson:jackson-bom`) | Jackson 3 | 3.3.0 (Boot 4.2 manages 3.1.8) | Low–medium | See "Jackson rule" below. |
| JUnit (`org.junit:junit-bom`) | JUnit 6 | 6.1.3 | Low | Accepted. |
| MCP Java SDK (`mcp-bom`) | latest stable at P0 | 2.2.0 | Low | Accepted (satisfies choice 10). |
| Testcontainers BOM | pinned | 2.0.5 | Low | Accepted. |
| ArchUnit (`archunit-junit5`) | pinned | 1.5.1 | Medium | Untested on JUnit Platform 6. CP-P0-11 must prove the ArchUnit engine is discovered and runs on Platform 6 (a rule that must fail does fail, not "0 tests run"). Fallback if it fails: run rules via plain `archunit` core from ordinary Jupiter tests (`ArchRule.check`), no change to the rules themselves. |

**Jackson rule (single reactor version).** One Jackson version for the whole reactor, owned by `buddyai-bom`. `buddyai-bom` is imported before the Spring Boot BOM in core-app and surfaces, so 3.3.0 wins there too; Boot's managed 3.1.8 is overridden, never mixed. Rationale: Jackson 3 keeps backward compatibility within a major line across minor releases, Boot 4.2 only consumes public databind API, and a split version would mean `buddyai-contracts`/`common` serialize differently in core-app than in tests and connectors. No concrete incompatibility is known. Guard: CP-P0-10's reactor version-alignment test (see P0-kickoff) plus a core-app context-load + JSON round-trip test once core-app has a Boot context. Fallback if a Boot 4.2 incompatibility appears: lower `jackson-bom.version` in `buddyai-bom` to Boot's managed line for the whole reactor — never a per-module override.

**General rule (applies to every library, not only Jackson).** `buddyai-bom` is the single source of versions. Where a library is managed by both `buddyai-bom` and the Boot BOM, the `buddyai-bom` version wins (import order) and core-app/surfaces must resolve exactly the same version as every other module. Enforced by CP-P0-10 (test fails if core-app or surfaces resolve any version different from `buddyai-bom`).

**BOM release coupling.** `buddyai-bom` has no parent and carries a literal `<version>` (`0.1.0-SNAPSHOT`); internal modules are managed as `${project.version}` of the BOM. At every release the BOM version must be bumped together with `buddyai-parent` (same version, same commit). The release script/checklist must verify both match; a mismatch fails the release.

## Amendment 2 (2026-12-09)

Recorded at the architect review of CP-P0-03..09.

- **`buddyai-plugin-api` P0 content.** A JPMS module cannot export an empty package, so the P0 skeleton contains exactly one type: `in.buddyai.assistant.plugin.api.PluginApi` (final, private constructor) with `public static final int VERSION = 1`, bumped on any incompatible change of the module's API. Accepted. Rule 5 of choices is unchanged (no internal dependencies). Any further type in this module needs an ADR.
- **`buddyai-common` test-jar** is managed in `buddyai-bom` (`<type>test-jar</type>`, `${project.version}`) so consumers declare it without a version; it may be used only in `test` scope.
- **`.gitattributes`:** `*.json -text` (golden vectors are byte-exact on every OS) and `*.java text eol=lf`.

## Amendment 3 (2026-12-09)

Recorded at the architect review of CP-P0-10..12 (branch `core-platform/CP-P0-10-enforcer-archunit-spi`, reviewed by tl-core-platform).

| # | Item | Ruling |
|---|---|---|
| 1 | §5 rule 7 and `contracts.port` | **Accepted.** Interfaces in `in.buddyai.assistant.contracts.port..` are exempt from the sealed/record rule. Ports are implemented by surfaces (and test doubles), which live in other modules and packages; sealing them would invert the dependency (contracts would have to name its implementers). Records and enums inside `contracts.port` (e.g. `Notification`, `SessionRef`) are **not** exempt and stay final/immutable. |
| 2 | §5 rule 4 allowlist | **Accepted, by package:** `in.buddyai.assistant.connector.sdk.stdio..` may access `System.out` (JSON-RPC frames only; any other stdout write corrupts the transport and is a defect); `in.buddyai.assistant.common.logging.bootstrap..` may access `System.err`. Neither package may access the other stream. Additions need an ADR amendment. |
| 3 | §5 rule 7 and `CapabilityCatalog` | **Accepted.** `CapabilityCatalog` is exempted by fully-qualified name only (`in.buddyai.assistant.contracts.capability.CapabilityCatalog`; no package or name-pattern exemption, and a move or rename needs an amendment), and the rule additionally asserts the class is `final`. |
| 4 | `HealthCheckSpec` `timeoutSeconds < intervalSeconds` | **Accepted.** JSON Schema cannot express a cross-field comparison, so the check lives only in the Java record constructor. Principle: Java validation is never looser than the schema; it may be stricter only where the schema cannot express a rule, and each such rule is listed in connector-spi-spec §2. |
| 5 | `com.networknt:json-schema-validator` 3.0.9 | **Accepted.** Managed in `buddyai-bom`; consumers declare it in `test` scope only (runtime manifest validation, if needed later, requires an ADR). |
| 6 | `tests/buddyai-architecture-tests` dependencies | **Accepted.** It depends on all Java modules at `compile` scope (so ArchUnit imports every production class). Nothing may depend on `buddyai-architecture-tests`; enforced by `bannedDependencies` in every group POM. |
| 7 | Invoker ITs and the BOM | **Accepted with follow-up.** The ITs need `buddyai-bom` installed from the reactor; CI always builds the full reactor (no `-pl` on IT jobs). Follow-up (CP-P0-10, before P1): declare `buddyai-bom` as a `pom`-type dependency of the IT module so reactor ordering is explicit rather than incidental. |
| 8 | Version-alignment test | **Accepted, watch item.** The test runs `mvn help:effective-pom` via `maven.home` (`bin/mvn`, `bin/mvn.cmd` on Windows). dev-qa checks the first Windows CI run and reports in the gate report; if it fails, fix the launcher, do not skip the test on Windows. |
| 9 | MCP SDK ban (§4 row 2) | **Required.** Missing from the first CP-P0-10 submission; being added in the review fixes, with an invoker IT fixture that fails. CP-P0-10 is not Done until it lands. |

## Amendment 4 (2026-12-09)

Recorded with ADR-006 (core-platform-P1 NA-1).

- New module `core/buddyai-core-storage`, package `in.buddyai.assistant.core.storage`, JPMS-free like the other core modules. It contains only the shared storage runtime listed in ADR-006 §1.
- Table 3 rows, replacing the old ones:

| Module | May depend on (internal) |
|---|---|
| core-storage | common |
| core-audit | common, contracts, core-storage |
| core-memory | common, contracts, core-storage, core-audit |

- Only core-audit, core-memory, core-app and tests/* may depend on core-storage. The core group POM's `bannedDependencies` bans it for every other core module, and an invoker IT fixture (core-security depending on core-storage) must fail. The ArchUnit layer rule gets the same row. Rule 2 (no access to `core..` from outside core) already covers it.
- CLAUDE.md's dependency summary was updated by the owner on 2026-12-09 to match this table.

## Amendment (proposed, pending architect): test-scope dependency convergence and BOM pins

Status: proposed, not accepted. Raised by tl-extensibility-quality; drafted by core-platform.

- The parent's `dependencyConvergence` enforcer rule now sets `<excludedScopes/>`, so test scope is checked (maven-enforcer 3.7.0 excludes it by default).
- Problem: DJL api 0.41.0 (core-memory) brings commons-compress 1.27.1 and jna 5.17.0, which won Maven mediation over Testcontainers 2.0.5 (commons-compress 1.28.0, jna 5.18.1) and broke its Docker client. slf4j-api also diverged (2.0.17 vs 1.7.x declared by Testcontainers/docker-java).
- Pins added to `buddyai-bom`: `org.slf4j:slf4j-api` 2.0.17, `org.apache.commons:commons-compress` 1.28.0, `net.java.dev.jna:jna` and `jna-platform` 5.18.1. Whole reactor converges including test scope.
- tests/buddyai-storage-conformance keeps its `*:*` exclusions on core-audit and core-memory (they are there only for migration files). They are no longer needed for correctness: with them removed and the pins in place, the reactor still converges.
- Revisit the pins when DJL or Testcontainers is upgraded.
