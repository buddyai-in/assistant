# P0 gate sign-off

- Signed: architect, 2026-12-09
- Input: `docs/plans/gate-P0-report.md` (dev-qa, XQ-P0-04), gate criteria in `docs/plans/P0-kickoff.md`, ADR-001..005, contracts-spec.
- Branch `main` at `a0602db`, clean tree, no git remote.

## Verdict: PASS WITH CONDITIONS

P1 may start. Every P0 criterion is met on the one runner that has run (macOS arm64, local). Criteria 1 and 2 say "on the CI matrix" and "on Linux, macOS and Windows". GitHub Actions has never run (there is no remote), so on Linux and Windows those two criteria are unproven, not failed. A FAIL would block all of P1 over a run that needs no P0 design or code change, only a remote. A plain PASS would sign off something nobody observed. Because the CI matrix (XQ-P0-01) is a P0 deliverable, the conditions below carry real deadlines.

## Evidence I re-ran

Host: macOS arm64, `JAVA_HOME="$(/usr/libexec/java_home -v 25)"`. `mvn -v` confirms Temurin 25.0.5.1. Note: `java` on PATH is JDK 21, so Maven must be checked with `mvn -v`, not `java -version`. Docker was up.

| Command | Result | Report says | Match |
|---|---|---|---|
| `mvn -B test -pl foundation/buddyai-common,foundation/buddyai-contracts -am -Dtest='JcsGoldenTest,GoldenBindingTest,JcsEdgeTest' -Dsurefire.failIfNoSpecifiedTests=false` | JcsGoldenTest 13, JcsEdgeTest 24, GoldenBindingTest 9; 0 failures; BUILD SUCCESS | 13 / 24 / 9 | yes |
| `mvn -B verify` (repo root) | exit 0, BUILD SUCCESS, 48 reactor entries, 49.1 s. Sum of 30 surefire `Results:` blocks: **285 tests, 0 failures, 0 errors, 0 skipped**. Invoker: **Passed 10, Failed 0, Errors 0, Skipped 0** | 285; 10 | yes |

Per class, same run: Sha256Test 6; ManifestSchemaTest 5, ManifestSchemaJavaAgreementTest 4; SqliteStorageConformanceTest 5, PostgresStorageConformanceTest 4 (ran, not skipped), MigrationParityTest 3, SqliteVecLocatorTest 4; ReactorArchitectureTest 7, NegativeFixtureTest 14, EngineOnJUnit6Test 2, VersionAlignmentTest 7; redteam and e2e SkeletonTest 1 each. All match the report.

Independent check of contracts-spec §10 V1: I took the fenced input line byte-for-byte and ran it through strict `json.loads` and a separate reference JCS. Result: 118 bytes, hex identical to the spec, SHA-256 `2d5e01a3…978baacb`. Same result for `golden/v1-input.json`.

## Per criterion

| # | Verdict | Note |
|---|---|---|
| 1 Golden vectors | MET on macOS arm64; Linux/Windows open (C1) | V1 spec text is valid (report corrected) |
| 2 Full reactor on CI matrix | MET on macOS arm64; matrix open (C1) | |
| 3 Enforcer ITs + ArchUnit fixtures | MET | 10/10 ITs; 7 must-fail ITs fail on the ADR-001 message (dev-qa read the build logs) |
| 4 Contracts types and invariants | MET | dev-qa did not audit invariant rows one by one; carry-over P1-3 |
| 5 Manifest schema | MET | |
| 6 Storage conformance | MET | Flyway 13.13.0 in use, recorded in ADR-004 Amendment 1 "Result"; condition (c) is a P3 check |
| 7 ADRs Accepted, amendments | MET | |
| 8 Spike reports | MET | |
| 9 Gate report + counts checked | MET | Report corrected, see its "Architect review" section |

## Resolved at sign-off

1. **V1 spec text.** dev-qa was wrong. Commit 747f79e fixed the spec before the report was written, and the line is valid JSON with the stated output. I corrected the report and added contracts-spec §12 ruling 13. The TODO in `JcsGoldenTest` is stale (P1-1).
2. **Flyway.** I recorded in ADR-004 Amendment 1 "Result" that 13.13.0 is the line in use, with (a) and (b) proven. Condition (c), Boot 4.2 auto-configuration, is a P3 check because core-app gets its Boot context in P3. Until then no module relies on Boot's Flyway auto-configuration.
3. **Lock-jam alert channel.** The source is `docs/spikes/CN-P0-03.md`, gap 1 (and gap 2). I corrected the report.
4. **CN-P0-01 time fields.** Confirmed: `occurredAt` = source-asserted time (`message.date`, `envelope.timestamp`), and `provenance.observedAt` = receipt time from the injected `InstantSource`. For untrusted events, ordering, dedup, TTL, rate limits and audit use `observedAt`. I recorded this in contracts-spec §8 and §12 ruling 12. No type change.
5. **redteam / e2e placeholders.** These are expected for P0, which only requires the module skeleton. The first red-team scenarios are due in P2 (6, 8, 9, 10) and the first e2e test in P4.

## Conditions

- **C1 (deadline: before P1 gate sign-off; target: first week of P1).** The owner creates the GitHub remote. Then the first `ci.yml` run must be green on all 4 runners (ubuntu amd64, ubuntu arm64, macOS arm64, Windows amd64), including:
  - the `golden-vectors` job with its "all three suites ran" guard;
  - PostgreSQL conformance on Linux, run rather than skipped;
  - `VersionAlignmentTest` on Windows (fix the `mvn.cmd` launcher; do not skip the test);
  - `scripts/fetch-sqlite-vec.ps1` and the Linux/Windows sqlite-vec archives exercised.

  dev-qa also shows that a deliberately failing test turns the matrix red, and that the XQ-P0-02 buildx image build (amd64 + arm64, `java -version` as non-root) succeeds. dev-qa appends runner names and counts to `gate-P0-report.md`. If any P0 criterion fails on a runner, that fix takes priority over P1 work and I re-sign this gate.
- **C2 (deadline: before the first P1 PR merges).** Declare `buddyai-bom` as a `pom`-type dependency of `tests/buddyai-architecture-tests` (ADR-001 Amendment 3 row 7). It is currently only an invoker `extraArtifact`.

## P1 carry-overs (not gate conditions)

1. dev-foundation: remove the stale V1 TODO in `JcsGoldenTest`.
2. tl-core-platform: P3 check of ADR-004 condition (c) (Flyway 13.13.0 under Boot 4.2 in core-app); fallback to 12.11.x for the whole reactor.
3. tl-core-platform: spot-check that every invariant row in contracts-spec §2–9 has a named test (dev-qa relied on class counts). Report gaps to me before the P1 gate.
4. Owner: decide the lock-jam alert channel (CN-P0-03 gaps 1–2). tl-connectors: run the safety review of all ten CN-P0-03 gaps. Both before P5.
5. dev-messaging: verify CN-P0-01 TDLib on Linux amd64 and macOS arm64; evaluate `td_json` over FFM instead of JNI. Before P4.
6. XQ-P0-06 bytecode scanning pass: P7.
