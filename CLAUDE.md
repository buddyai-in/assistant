# BuddyAI Assistant (public persona: Yashika)

Self-hosted, open-source personal AI assistant. Design document:
https://claude.ai/artifact/XSKzxYV1TM7Td9RaFfd9jc
Team charter and task split: docs/TEAM.md. Architecture decisions: docs/adr/.

## Stack and naming
- Java 25, Maven multi-module. groupId `in.buddyai`, base package `in.buddyai.assistant`, artifactIds `buddyai-<module>`.
- Spring Boot only in `core/buddyai-core-app` and `surfaces/*`. Everything else is plain Java + the MCP Java SDK.
- Config `buddyai.yaml`, data dir `~/.buddyai/`, env prefix `BUDDYAI_`, CLI `buddy`.
- Generated plugins live only in `in.buddyai.assistant.plugin.generated.<name>`.

## Non-negotiable rules
1. `core/*` (orchestrator, policy, secret broker, memory, audit) is immutable at runtime. Generated code never touches it.
2. The LLM only proposes. The policy engine decides. TIER_2 actions need a hash-bound, single-use approval.
3. Any hash over JSON uses RFC 8785 canonical JSON (`buddyai-common`).
4. STDIO MCP servers never write to stdout except JSON-RPC frames. Log to stderr or files.
5. Secrets never go in env vars, logs, prompts or config files. Use `buddyai-secret-client`.
6. LOCAL_ONLY data never reaches a cloud model.
7. `lite` (SQLite) is the default profile. Every storage feature must pass `tests/storage-conformance` on SQLite and PostgreSQL.
8. Door unlock logic is deterministic. No LLM in that path.
9. GPL tools (signal-cli, Piper fork) run as separate processes, never linked.

## Dependency rules (enforced by maven-enforcer + ArchUnit)
- foundation -> nothing internal except common/contracts.
- core-storage -> common only. Only core-audit, core-memory, core-app and tests/* may depend on it (ADR-001 Amendment 4, ADR-006).
- core-audit -> common, contracts, core-storage. core-memory -> common, contracts, core-storage, core-audit. core-security -> contracts, audit, memory (read-only).
- core-llm -> contracts, security. core-mcp-host -> contracts, security, secret-client.
- core-orchestrator -> core modules above. surfaces -> contracts + orchestrator ports.
- connectors, edge, mcp servers -> contracts, connector-sdk, secret-client. Never core.

## Building
- The default `java` on this machine is 21. Run every Maven command with JDK 25:
  `export JAVA_HOME="$(/usr/libexec/java_home -v 25)"` first (Temurin 25 is installed).
- Maven 3.9.9 is on PATH as `mvn`. Docker is available for Testcontainers.

## Way of working
- Test first (JUnit 6 Jupiter, version from the BOM; Testcontainers for integration). No task is done without passing tests and their output in the report.
- One branch per task: `<team>/<task-id>-<slug>`. Work in an isolated worktree.
- Interface changes to `buddyai-contracts` or `buddyai-connector-spi` need architect approval (an ADR).
- Report format to your lead: summary, files changed, test command + result, open questions.
