# P0 gate report (XQ-P0-04)

- Author: dev-qa, 2026-12-09
- Runner for every result below: **local macOS arm64** (Darwin, JDK 25 via `JAVA_HOME="$(/usr/libexec/java_home -v 25)"`, Maven wrapper-less `mvn`, Docker Desktop available), branch `main`, clean working tree, all P0 branches merged.
- **GitHub Actions has never run** (no remote). Nothing in this report was observed on Linux, Windows or arm64 Linux. Verdicts that depend on the CI matrix are therefore at most MET-LOCALLY.
- Test counts below come from the surefire/invoker output of the full run `mvn -B verify` (exit 0, BUILD SUCCESS, 46.7 s), not from exit codes.

## Summary

| # | Criterion | Verdict |
|---|---|---|
| 1 | Golden canonical-hash vectors | MET-LOCALLY (macOS arm64 only; Linux and Windows need first CI run) |
| 2 | `mvn -B verify` green on the full reactor on the CI matrix | MET-LOCALLY (macOS arm64 only) |
| 3 | Forbidden dependency fails build; ArchUnit negative fixtures | MET-LOCALLY |
| 4 | Contracts types, invariants, round trips | MET-LOCALLY |
| 5 | Manifest JSON Schema valid/invalid samples | MET-LOCALLY |
| 6 | Storage conformance on SQLite and PostgreSQL | MET-LOCALLY (Flyway 13 condition (c) open, see below) |
| 7 | ADR-001..005 Accepted, amendments recorded | MET (with one amendment text still owed, see below) |
| 8 | Spike reports filed | MET (5 of 5 files exist; findings partly negative or unverified, which does not fail the gate) |
| 9 | This report | MET once the architect has checked the counts; the architect check is pending |

No criterion is NOT MET. Criteria 1 and 2 literally require the Linux, macOS and Windows CI runners and cannot be closed until the first CI run.

## Full-reactor result (criterion 2 and the base for all counts)

Command: `export JAVA_HOME="$(/usr/libexec/java_home -v 25)" && mvn -B verify` (repo root).

- Reactor: 48 entries, all SUCCESS, BUILD SUCCESS.
- Surefire total across the reactor (sum of every `Results:` block): **285 tests, 0 failures, 0 errors, 0 skipped**.
- Maven-invoker ITs (`tests/buddyai-architecture-tests`, `invoker:run (enforcer-its)`): **Passed: 10, Failed: 0, Errors: 0, Skipped: 0**.
- Per module with real tests: buddyai-common 64, buddyai-contracts 121, buddyai-plugin-api 3, buddyai-connector-spi 27, buddyai-storage-conformance 16, buddyai-architecture-tests 30. The remaining modules each have 1 placeholder `SkeletonTest` (24 of them outside the table above, including secret-client, connector-sdk-java, connector-tck, redteam, e2e).
- Skipped is 0, so the Docker-dependent PostgreSQL tests did run (they use `Assumptions.abort` when Docker is missing, which would show as skipped).
- Not verified: Linux amd64, Linux arm64, Windows amd64 runs of this command. The workflow `.github/workflows/ci.yml` defines those four jobs but has never executed.

## Criterion 1 - Golden vectors V1-V7, SHA-256 sanity, negative vectors

Local command (all three suites):
`mvn -B test -pl foundation/buddyai-common,foundation/buddyai-contracts -am -Dtest='JcsGoldenTest,GoldenBindingTest,JcsEdgeTest' -Dsurefire.failIfNoSpecifiedTests=false` (the exact command of the CI `golden-vectors` job). The counts below were read from the `mvn -B verify` run, same test classes.

| Class (module) | Tests | Covers |
|---|---|---|
| `common.json.JcsGoldenTest` (common) | 13, 0 fail | V1, V2, V3; negative vectors: duplicate key, lone surrogate, integer beyond 2^53, trailing garbage; plus edge, idempotency, scalar top level |
| `common.json.JcsEdgeTest` (common) | 24, 0 fail | RFC 8785 edge cases |
| `common.hash.Sha256Test` (common) | 6, 0 fail | SHA-256 sanity vectors, `Sha256Digest` parse/round trip, malformed rejected |
| `contracts.approval.GoldenBindingTest` (contracts) | 9, 0 fail | V4 (hash `e5853e9e...57af6f`), V5 (`a7883fe4...b3b6b9`), V6 (`3e5eba02...231ab7`), V7 standing binding (`c3b743ed...7f748d`), `"v":1` carried, `v` other than 1 rejected, byte-identical canonical round trip |

Verdict: MET-LOCALLY. Observed on macOS arm64 only. The criterion text requires Linux, macOS and Windows runners; the byte-exactness guards (`.gitattributes` `*.json -text`) have not been exercised on Windows.

Note for the architect: V1's printed input in contracts-spec section 10 has a corrupted string tail (unescaped quote, not valid JSON). `JcsGoldenTest.v1_rfc8785_numbers_escapes_literals` uses the RFC 8785 section 3.2.2 tail in `v1-input.json`; the expected canonical string, hex (118 bytes) and hash `2d5e01a3...8baacb` are the spec's unchanged. The spec text should be corrected (a TODO in the test records this).

## Criterion 2 - Full reactor verify

See "Full-reactor result" above. Verdict: MET-LOCALLY. The CI matrix (ubuntu amd64, ubuntu arm64, macOS arm64, Windows amd64) has not run, and the "deliberately failing test turns the matrix red" check of XQ-P0-01 has not been done.

## Criterion 3 - Forbidden dependency ITs and ArchUnit negative fixtures

Command: `mvn -B verify` (module `tests/buddyai-architecture-tests`; the ITs are in `src/it/*`, build logs in `tests/buddyai-architecture-tests/target/it/<fixture>/build.log`). Result: invoker Passed 10 of 10.

Must-fail ITs (`invoker.buildResult = failure`, goal `validate`). I read each `build.log`; each fails in `BannedDependencies` with the ADR message and offending artifact:

| IT fixture | Message in build.log (enforcer Rule 0, BannedDependencies) |
|---|---|
| `connector-depends-on-core-memory` | "ADR-001 section 3: connectors may depend only on common, contracts, connector-spi, connector-sdk-java and secret-client. Never core/*, never broker/*." offender `in.buddyai:buddyai-core-memory:jar:0.1.0-SNAPSHOT` |
| `foundation-depends-on-core` | "ADR-001 section 3: foundation may depend only on buddyai-common and buddyai-contracts." offender `in.buddyai:buddyai-core-audit` |
| `core-depends-on-spring` | "ADR-001 section 4: org.springframework* is allowed only in core-app and surfaces/*." offender `org.springframework:spring-context:jar:6.2.11` (and transitive aop, beans) |
| `core-depends-on-mcp-sdk` | "ADR-001 section 4: io.modelcontextprotocol.sdk is allowed only in core-mcp-host, connector-sdk-java, connectors/*, edge/* and plugin-template." offender `io.modelcontextprotocol.sdk:mcp:jar:2.2.0` |
| `commons-logging` | "ADR-001 section 4: commons-logging and log4j 1.x are banned; GPL/AGPL artifacts ... run as separate processes" offender `commons-logging:commons-logging:jar:1.3.5` |
| `gpl-signal-service` | same ADR text; offender `org.whispersystems:signal-service-java:jar:2.15.3` |
| `test-lib-in-compile-scope` | "ADR-001 section 4: JUnit, AssertJ, ArchUnit and Testcontainers must have test scope." offender `org.assertj:assertj-core:jar:3.27.7` |

Must-pass ITs (BUILD SUCCESS, so the rules are not simply failing everything): `core-clean`, `connector-clean`, `connector-uses-mcp-sdk`.

ArchUnit (ADR-001 section 5 rules 1-7), same module, surefire: `ReactorArchitectureTest` 7 (rules pass on the real reactor), `NegativeFixtureTest` 14 (for each of rules 1-7 one test asserts the negative fixture is rejected and one that compliant fixtures are accepted), `EngineOnJUnit6Test` 2 (proves `archunit-junit5` 1.5.1 runs on JUnit Platform 6: engine version is 6 and a deliberately failing rule is reported as failed, not "0 tests"; the fallback of ADR-001 Amendment 1 was not needed), `VersionAlignmentTest` 7 (core-app and surfaces resolve no version different from `buddyai-bom`). Total 30, 0 failures.

Verdict: MET-LOCALLY. Not verified: Windows (the version-alignment test launches `bin/mvn.cmd`; see follow-ups).

## Criterion 4 - Contracts types, invariants, round trips

Command: `mvn -B -pl foundation/buddyai-contracts test` (121 tests, 0 failures; also part of full verify).

| Class | Tests | Evidence |
|---|---|---|
| `capability.CapabilityCatalogTest` | 8 | catalog rows vs ADR-005 |
| `risk.RiskTierTest` | 3 | including `RiskTier.max(SAFETY_REFLEX, ...)` throws |
| `trust.TrustTest` | 26 | trust/privacy/provenance/taint invariants |
| `plugin.PluginManifestTest` | 15 | invariants (under-floor tier, `any`+`linux`) and Jackson round trip equal after JCS |
| `tool.ToolTypesTest` | 9 | tool types |
| `approval.ApprovalTypesTest` 12, `approval.StandingApprovalTest` 8, `approval.GoldenBindingTest` 9 | 29 | wrong `bindingHash`, TTL over 15 min, standing approval on `home.lock`, `v` != 1 |
| `event.EventTest` 14, `event.EventBoundsTest` 5 | 19 | round trip per subtype with `type` discriminator, unknown `type` fails, trust/privacy invariants |
| `port.PortTypesTest` | 12 | `Notification`, `NotificationAction`, `SessionRef` |

`buddyai-plugin-api` (3 tests, `PluginApiModuleTest`) checks the JPMS module and zero internal dependencies.

Verdict: MET-LOCALLY. This report did not re-audit the "one test per invariant row" claim row by row against contracts-spec section 2-9; I relied on the class list and the counts. The architect should spot-check.

## Criterion 5 - Manifest JSON Schema

Command: `mvn -B -pl spi/buddyai-connector-spi test` (27 tests, 0 failures): `ManifestSchemaTest` 5, `ManifestSchemaJavaAgreementTest` 4, `SpiTypesTest` 18. `ManifestSchemaTest` and the agreement test cover the valid samples and the invalid ones (including `approve.strong`, bare `*` egress, `any`+`linux`), and check that Java validation is never looser than the schema (ADR-001 Amendment 3 row 4). I did not count the individual sample files (3 valid / 8 invalid per the plan); the test classes pass and the plan's counts are the architect's to confirm. Verdict: MET-LOCALLY.

## Criterion 6 - Storage conformance, SQLite and PostgreSQL

Command: `mvn -B verify` (module `tests/buddyai-storage-conformance`, 16 tests, 0 failures, 0 skipped, 5.8 s). The sqlite-vec cache was already populated; `scripts/fetch-sqlite-vec.sh` returned "ok (cached)" for `sqlite-vec-0.1.9-loadable-macos-aarch64.tar.gz`, verified against `sqlite-vec.sha256`. Docker was running.

| Engine / class | Tests | Names |
|---|---|---|
| SQLite (`SqliteStorageConformanceTest`) | 5 | migrationApplies, fixtureUsesWalAndHasSqliteVecLoaded, fullTextSearchReturnsRankedMatch, vectorKnnReturnsNearestRow, conditionalUpdateConsumeSucceedsExactlyOnceUnderTwoConcurrentAttempts |
| PostgreSQL 17 + pgvector, digest-pinned image via Testcontainers (`PostgresStorageConformanceTest`) | 4 | migrationApplies, fullTextSearchReturnsRankedMatch, vectorKnnReturnsNearestRow, conditionalUpdateConsume... (same names; WAL/vec-load test is SQLite-specific) |
| `MigrationParityTest` | 3 | everyMigrationExistsInBothDialectFolders, migratedSchemasAreEquivalentOnBothEngines, divergingFixtureMigrationIsDetected |
| `SqliteVecLocatorTest` | 4 | tamperedArchiveIsRejected, verifiedArchiveIsExtracted, archiveWithoutPinnedChecksumIsRejected, missingArchiveFailsWithMessagePointingToFetchScript |
| `SkeletonTest` | 1 | |

The migrations are applied with Flyway 13.13.0 (the version in `buddyai-bom`) on both engines, which proves ADR-004 Amendment 1 conditions (a) and (b). Verdict: MET-LOCALLY.

Not verified or open:
- ADR-004 Amendment 1 condition (c), core-app's Boot 4.2 Flyway auto-configuration against Flyway 13.13.0, is untestable today (core-app is a skeleton with no Boot context). The amendment says gate item 6 is not signed off until XQ-P0-03 records which Flyway line is in use. The line in use is 13.13.0 (no fallback to 12.11), but the ADR-004 amendment text has not been updated with that result. The architect or tl-core-platform must record it, with (c) carried to the first core-app Boot context in P1.
- The Windows PowerShell fetch script `scripts/fetch-sqlite-vec.ps1` has never been run. The Linux and Windows sqlite-vec archives were never fetched here (only the macOS arm64 archive).
- SQLite on Linux/Windows and PostgreSQL on a Linux CI runner were not run. The CI workflow intends PostgreSQL tests to fail rather than skip on Linux when Docker is missing (per the comment in `PostgresStorageConformanceTest`); not exercised.

## Criterion 7 - ADRs

Command: `grep -n "^- Status" docs/adr/*.md`. All five show `Status: Accepted`: ADR-001, 002, 003, 004, 005.

Amendments:
- ADR-001 Amendment 1: pinned versions (Boot 4.2.0, Jackson 3.3.0 single reactor version, JUnit 6.1.3, MCP SDK 2.2.0, Testcontainers 2.0.5, ArchUnit 1.5.1 with the JUnit 6 condition), the general single-BOM rule, BOM release coupling.
- ADR-001 Amendment 2: `buddyai-plugin-api` P0 content (`PluginApi.VERSION`), `buddyai-common` test-jar in the BOM, `.gitattributes`.
- ADR-001 Amendment 3: nine rulings from the CP-P0-10..12 review (port interfaces exempt from rule 7, rule 4 allowlist by package, `CapabilityCatalog` exemption by FQN, `HealthCheckSpec` check only in Java, networknt validator test scope only, architecture-tests dependency, invoker ITs and BOM follow-up, version-alignment Windows watch item, MCP SDK ban).
- ADR-004 Amendment 1: jOOQ 3.21.10, Flyway 13.13.0 (provisional, conditional on XQ-P0-03), sqlite-jdbc 3.55.0.0, PostgreSQL JDBC 42.7.15, HikariCP 7.1.0, JUnit 6.1.3, Testcontainers 2.0.5.
- ADR-002, ADR-003, ADR-005 have no amendments; the 2026-12-09 owner decisions are recorded inside ADR-002/003 and the kickoff plan.

Verdict: MET. Caveat: the Flyway result (above) is still to be written into ADR-004 Amendment 1 before the architect signs criterion 6/7.

## Criterion 8 - Spike reports

Command: `ls docs/spikes`. All five exist and are on main:

| Report | Lines | State as stated in the report/plan |
|---|---|---|
| `docs/spikes/XQ-P0-05.md` | 38 | telephony stream spike |
| `docs/spikes/XQ-P0-06.md` | 44 | sandbox image and scanner; bytecode scanning pass deferred to P7 |
| `docs/spikes/CN-P0-01.md` | 39 | TDLib: Linux aarch64 verified; Linux amd64 and macOS arm64 NOT verified (no cmake on the host, no amd64 runner) |
| `docs/spikes/CN-P0-02.md` | 56 | signal-cli JSON-RPC as separate process |
| `docs/spikes/CN-P0-03.md` | 59 | Home Assistant safety-reflex automations; need tl-connectors safety review before P5 use |

I checked existence and size, not the technical content or reproduced any spike. Verdict: MET (criterion 8 only requires the reports to be filed).

## Criterion 9 - This report

Provided. The second half of the criterion (architect checks that the tests actually ran) is the architect's: the counts above are from the surefire and invoker output of the run described, and the reports remain under `*/target/surefire-reports` and `tests/buddyai-architecture-tests/target/it` on this machine.

## NOT verified (explicit)

- Any GitHub Actions run: Linux amd64, Linux arm64, macOS (CI image), Windows amd64 matrix; the "failing test turns the matrix red" check; Maven cache and report upload steps.
- The `golden-vectors` CI job and its "all three golden suites ran" guard.
- XQ-P0-02 multi-arch image build (buildx, linux/amd64 + linux/arm64, `java -version` as non-root).
- `scripts/fetch-sqlite-vec.ps1` on Windows; sqlite-vec archives for Linux and Windows.
- `VersionAlignmentTest` on Windows (`mvn.cmd` launcher).
- Golden vectors and byte-exact JSON handling on Windows (CRLF / `.gitattributes`).
- CN-P0-01 on Linux amd64 and macOS arm64.
- Flyway 13 with Boot 4.2 auto-configuration in core-app (condition (c)).
- Spike contents reproduced (only filed-ness checked).

## Follow-ups carried into P1

1. Declare `buddyai-bom` as a `pom`-type dependency of the architecture-tests (IT) module so reactor order is explicit (ADR-001 Amendment 3 row 7; due before P1, CP-P0-10).
2. First Windows CI run: check `VersionAlignmentTest` (`bin/mvn.cmd` launcher); fix the launcher, do not skip the test (Amendment 3 row 8). dev-qa reports in the P1 gate if not available sooner.
3. First CI run in general: confirm criteria 1, 2, 6 on the matrix and the image build; open fix tasks for whatever fails.
4. Record the Flyway line (13.13.0) result in ADR-004 Amendment 1; test condition (c) when core-app gets its Boot context; fallback is 12.11.x in the BOM for the whole reactor.
5. Correct contracts-spec section 10 V1 input (corrupted string tail); the test uses the RFC 8785 tail.
6. CN-P0-01 open question for the lead/CP-P0-08 owner: event `occurredAt` = TDLib `message.date`, `provenance.observedAt` = receipt time. Confirm that split (CN-P0-02 maps `envelope.timestamp` to `occurredAt` the same way).
7. Lock-jam alert channel decision (P0 plan/CN-P0-03 safety review): which channel carries the lock-jam alert; owner decision needed before P5 home work. Also the tl-connectors safety review of the CN-P0-03 automations before P5 use.
8. Bytecode scanning pass of the Skill-Builder static scanner deferred to P7 (XQ-P0-06).
9. CN-P0-01: verify TDLib on Linux amd64 and macOS arm64 (needs cmake on a macOS runner and an amd64 runner).
10. Red-team and e2e modules are placeholders (1 `SkeletonTest` each); the 20 red-team scenarios are due by P7, with the P1 set to be added in P1.
11. P1: the sqlite-vec archives for platforms other than macOS arm64 have a recorded SHA-256 but were only reviewed against the upstream checksums, not exercised.
