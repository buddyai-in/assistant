# BuddyAI Assistant

**Yashika** is a self-hosted, open-source personal AI assistant written in Java 25. It reads, drafts and acts across your messages, email, devices and smart home, and it never takes a high-impact action without your verified approval.

The technical project name is BuddyAI Assistant (`in.buddyai.assistant`). "Yashika" is the default persona users see, and you can rename it.

> **Status:** early development. Phase P0 (foundation) passed its gate with conditions on 2026-12-09. There is no runnable assistant yet: P0 built the shared contracts, build rules and test harnesses that later phases depend on. See [Roadmap](#roadmap).

## Principles

- **The LLM proposes, a deterministic policy engine decides.** Sending a message, unlocking a door or running a command needs a single-use approval bound by hash to the exact arguments.
- **Private by default.** Third-party messages, camera data and one-time codes never go to a cloud model without your explicit consent.
- **Runs on modest hardware.** The default `lite` profile uses SQLite and targets a Raspberry Pi 5 or a small mini PC. PostgreSQL is available for larger installs.
- **OS-agnostic.** Integrations are MCP servers described by a manifest, so anyone can add one in any language.
- **Immutable core.** AI-generated plugins run sandboxed and pinned by hash, and never touch the core.

## Requirements

| Tool | Version | Used for |
|---|---|---|
| JDK | 25 (Temurin recommended) | Building and running |
| Maven | 3.9+ | Build |
| Docker | Any recent | PostgreSQL storage tests (Testcontainers) and container images |

If your default `java` is older than 25, point Maven at JDK 25 first. On macOS:

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 25)"
```

## Build and test

The SQLite storage tests load the `sqlite-vec` extension. Fetch it once; the script verifies it against checksums committed in the repository, and tests never download anything themselves:

```bash
scripts/fetch-sqlite-vec.sh
```

On Windows use `scripts/fetch-sqlite-vec.ps1`.

Build the whole project and run every test:

```bash
mvn -B verify
```

This runs the unit tests, the architecture rules, the dependency-ban checks and the storage conformance suite. The PostgreSQL half of that suite starts a `pgvector` container and is skipped when Docker isn't running, except on Linux CI, where `BUDDYAI_REQUIRE_POSTGRES=true` makes a missing database fail the build.

To check that no module pins its own dependency versions (all versions live in the BOM):

```bash
scripts/check-no-versions.sh
```

## Project layout

| Folder | Contents |
|---|---|
| `bom/` | `buddyai-bom`: every dependency version, in one place |
| `foundation/` | `buddyai-common` (canonical JSON, hashing, IDs), `buddyai-contracts` (shared types, events, ports), `buddyai-plugin-api`, `buddyai-secret-client` |
| `spi/` | Connector SPI and manifest JSON Schema, Java connector SDK, connector conformance kit |
| `core/` | Audit, memory, security, LLM router, MCP host, capability router, orchestrator, Skill-Builder, and `core-app` (the only Spring Boot application) |
| `broker/` | Secret broker: a separate process with no network access |
| `surfaces/` | Web app and approval inbox, ntfy, Telegram bot |
| `connectors/` | Messaging, voice, home and LLM integrations |
| `edge/`, `mesh/` | Cross-OS device agent, Apple pack, mesh identity |
| `plugin-kit/` | Plugin template, plugin contract tests, sandbox image |
| `distribution/` | Packaging and the `core-app` container image |
| `tests/` | Storage conformance, architecture rules, red-team and end-to-end suites |
| `deploy/homeassistant/` | Safety-reflex Home Assistant automations (fire egress, leak shut-off, relock) |
| `spikes/` | Throwaway prototypes from P0, outside the Maven build |

Most modules are still empty skeletons with a placeholder test. Dependency rules between them are enforced at build time by maven-enforcer and ArchUnit; see ADR-001.

## Documentation

- [Design document](https://claude.ai/artifact/XSKzxYV1TM7Td9RaFfd9jc): architecture, security model, channels, profiles, threat model and roadmap
- [`docs/adr/`](docs/adr/): architecture decision records (module layout, trust and risk tiers, approval hash, storage, connector manifest)
- [`docs/specs/`](docs/specs/): contracts, connector SPI and orchestrator ports
- [`docs/plans/`](docs/plans/): phase plans and gate reports
- [`docs/spikes/`](docs/spikes/): findings from the P0 prototypes (telephony, plugin sandbox, Telegram, Signal, Home Assistant)
- [`docs/TEAM.md`](docs/TEAM.md): how the project is built by a team of Claude Code agents
- [`CLAUDE.md`](CLAUDE.md): rules every contributor, human or agent, follows
- [`docs/ui/`](docs/ui/): UI mockups for desktop, phone, watch and tablet ([live canvas](https://claude.ai/artifact/EmxLTXAWLxd5zm7EjA7psN)) and the UI direction

## Roadmap

| Phase | Scope | Status |
|---|---|---|
| P0 | Foundation: build, contracts, approval hashing, enforcement, test harnesses | Passed with conditions |
| P1 | Memory and audit | Next |
| P2 | Security and secret broker | Planned |
| P3 | Orchestrator and surfaces | Planned |
| P4 | First connectors: email, Telegram, Signal, device agent | Planned |
| P5 | Home and door | Planned |
| P6 | Voice agent | Planned |
| P7 | Skill-Builder | Planned |
| P8 | Platform packs: Apple, Android, iOS and watchOS | Planned |

The P0 gate conditions are a first green CI run on all four GitHub Actions runners (Linux amd64 and arm64, macOS, Windows) and a small BOM fix in the architecture tests. Until CI runs, everything has been verified on macOS arm64 only.

## Contributing

The project is not yet accepting outside contributions. When it does:

- Write tests first (JUnit 6), and include the test command and result with every change.
- Keep all dependency versions in `bom/`.
- Changes to `buddyai-contracts` or the connector SPI need an architecture decision record.
- Never log to stdout from an MCP STDIO server, and never put secrets in environment variables, logs or prompts.

## License

Not yet chosen. Apache-2.0 is the recommended license and is awaiting the owner's decision.
