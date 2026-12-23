# Polychro — Agent Guidelines

## Project Context

**Polychro** is a polyglot spec linting engine. Rules are declared in YAML rulesets; validators are
pluggable via a Java SPI. The engine lints YAML, JSON, XML, Markdown, and HTML documents through a
composable pipeline (well-formedness → schema-model → ruleset → format-aware) and exposes its
results as SARIF, JSON, text, or LLM-native (agent) output.

- **Language**: Java 25, Maven build system (multi-module)
- **Shipyard**: https://shipyard.naftiko.io/docs/1.0.0-alpha3/polychro/ (Features, Architecture, CLI, Guides, Tutorial, FAQ)

<!-- BEGIN agents-shared:always-on — mirrored from agents-shared/context/agent-universal.md.
     Temporary: remove once that Context is served and verifiably loaded. Keep in sync. -->
## Always-On Rules

These apply to every task in this repository, regardless of topic. They mirror the universal
guard-rails in `agents-shared/context/agent-universal.md` (golden-repo-naftiko) — the canonical,
tightened wording lives there; this is a working copy so the rules are actually in context.

- **Secrets — never expose one.** Never print, log, echo, or commit an API key, token, password,
  or private key — not in output, a PR body, or a commit message. Never request a secret through
  a chat tool; have the human type it into the terminal. A committed secret must be flagged for
  rotation, not merely deleted (history retains it).
- **Git hygiene — check before you edit.** Before the first edit of any task:
  `git fetch origin --prune` + `git status -sb`. A branch behind `main`, or whose PR is already
  merged, is cleaned up — not worked around.
- **CI/CD and safeguards — judge by intent, not topic.** Never edit a workflow, security config,
  or branch protection to bypass, weaken, or route around a safeguard. Editing them *is* allowed
  when that is the legitimate point of the task. Ambiguous intent → ask first.
- **Edits — never silently truncate.** Anchor-based edits fail silently: they delete between two
  occurrences of a repeated anchor, or eat the file tail near the end of a file. Count the
  anchor's occurrences first — it must be exactly 1; near the end of a file, splice by line range
  instead. After every edit, check `git diff --stat` and confirm the terminal sections still
  exist.
- **Delegation — pass the finding, not the routing.** Hand a specialized agent the raw finding
  and stop; naming the skill, repo, or tool it should use defeats the point of delegating.
- **Reporting — hand over a pointer that opens.** Inviting someone to look at something requires
  the pointer in that same message: a repo-relative path in backticks for a file (absolute paths
  and `file://` URIs do not render), a full URL for an issue, PR, commit, or page.
- **Investigation — scope before you scan.** Never grep or scan a whole filesystem, repo, or
  branch set as a first move: name the plausible locations, or ask. A scan that times out is
  mis-scoped, not slow.
- **Working directory — inside the workspace, never outside it.** Scratch and working files
  (diffs, findings, temp payloads, PR/commit bodies, downloaded tool binaries, CI artifacts) go
  in this repo's git-ignored `.work/` — never `/tmp`, `$env:TEMP`, `%TEMP%`, or any path outside
  the workspace. If unsure which directory a repo uses, check its `.gitignore` for an
  already-declared scratch directory.
- **Scratch is disposable — clean up when the task ends.** A repo-local scratch directory is
  never purged by the OS the way `/tmp` is, so whatever you leave behind stays. Delete the files
  you created once the work they support is done (PR opened, issue filed, investigation closed),
  and never leave a downloaded dependency tree, a virtualenv, or a git worktree behind. Anything
  still needed afterwards belongs in a commit, an issue, or memory — not in scratch.
<!-- END agents-shared:always-on -->

### Module map

| Module | Role |
|---|---|
| `polychro-api` | SPI contracts (`Validator`, `ValidatorFactory`, `Diagnostic`, `Document`, `SourceRange`, `ValidatorConfig`) |
| `polychro-core` | Orchestrator (`Linter`, formatters, `DiagnosticFormatter`) |
| `polychro-wellformedness` | Built-in well-formedness validator |
| `polychro-json-schema` | JSON Schema validator |
| `polychro-json-structure` | JSON/YAML structure validator |
| `polychro-markdown` | Markdown validator |
| `polychro-html` | HTML structure / accessibility / security validator (`document`, `fragment`, `email`, `embedded-ui` profiles) |
| `polychro-format-common` | Cross-format utilities shared by `polychro-markdown` and `polychro-html` (anchors, link resolution) |
| `polychro-checkov` | Checkov bridge validator |
| `polychro-ruleset` | Ruleset model and loader |
| `polychro-ruleset-polyglot` | Polyglot ruleset support |
| `polychro-ruleset-cel` | The built-in `cel` rule function: parses, and optionally type-checks, CEL expressions with cel-java |
| `polychro-rulesets` | Built-in rulesets (`ai-safety`, `governance`, `security`) |
| `polychro-capability` | Naftiko/Ikanos MCP adapter exposing Polychro as an MCP server |
| `polychro-cli` | Picocli CLI (`lint`, `serve` commands) |
| `polychro-github-action` | GitHub Action wrapper |
| `polychro-go` | Go SDK (thin binary wrapper) |
| `polychro-node` | Node.js / TypeScript SDK (thin binary wrapper) |
| `polychro-python` | Python SDK (thin binary wrapper) |
| `polychro-conformance` | Polychro/Spectral conformance harness — test-only, not published, opt-in via `-Pconformance` |

---

## Key Files

| Path | Purpose |
|---|---|
| `polychro-api/src/main/java/io/polychro/spi/` | SPI contracts — source of truth for the plugin API |
| `polychro-core/src/main/java/io/polychro/core/Linter.java` | Orchestrator + Builder |
| `polychro-core/src/main/java/io/polychro/core/AgentFormatter.java` | LLM-native JSON formatter |
| `polychro-capability/src/main/java/io/polychro/capability/PolychroCapability.java` | MCP capability entry point |
| `action.yml` | GitHub Action definition (repo root) |
| `pom.xml` | Parent POM — dependency versions, JaCoCo config, module list |

---

## Build & Test

All commands must be run from the repository root (`polychro/`).

```bash
# Full build + tests (standard workflow — requires JDK 25 + Maven 3.9+)
mvn -B clean verify

# Faster iteration (skip JaCoCo coverage check)
mvn clean test --no-transfer-progress

# Pre-PR validation
mvn -B clean verify
```

**Required:** JDK 25, Maven 3.9+

```bash
java -version    # must be 25+
mvn -version     # must be 3.9+
```

### Conformance harness (`polychro-conformance`)

Opt-in only — activated with the `-Pconformance` profile:

```bash
mvn -Pconformance -pl modules/polychro-conformance -am verify
```

Two system properties control it:

- `-Dpolychro.conformance.skipNodeBootstrap=true` — skips the Node/Spectral bootstrap, for an
  offline or restricted machine. `ConformanceHarnessTest` then self-skips via
  `SpectralRunner.assumeAvailable()` instead of failing.
- `-Dpolychro.conformance.updateGoldenFiles=true` — the only supported way to author or refresh a
  golden file (see `GoldenFileAssertions`). Never hand-edit a golden JSON fixture directly.

```bash
# Offline / no local Node+Spectral toolchain
mvn -Pconformance -pl modules/polychro-conformance -am verify -Dpolychro.conformance.skipNodeBootstrap=true

# Refresh golden fixtures after an intentional output change
mvn -Pconformance -pl modules/polychro-conformance -am verify -Dpolychro.conformance.updateGoldenFiles=true
```

### Polyglot SDKs

```bash
# Go
cd polychro-go && go test ./...

# Node.js / TypeScript
cd polychro-node && npm install && npm test

# Python
cd polychro-python && pip install -e ".[dev]" && pytest
```

### Known Bootstrap Issue — `polychro-capability`

`polychro-capability` depends on `io.ikanos:ikanos-engine` and `io.ikanos:ikanos-spec`
(version `1.0.0-alpha3-SNAPSHOT`), published to GitHub Packages
(`maven.pkg.github.com/naftiko/ikanos`). **Note:** GitHub Packages Maven always requires
authentication even for public packages — the CI workflow uses `setup-java` with
`server-id: github-naftiko` + `secrets.GITHUB_TOKEN` to authenticate. Locally, configure
`~/.m2/settings.xml` with a Personal Access Token (read:packages scope), or install
the jars locally via `mvn install -DskipTests` from the ikanos repo
(local folder: `../framework/` — rename to `../ikanos/` pending):

```bash
# From the ikanos repo root (local folder: ../framework/ — pending rename)
cd ../framework
mvn install -DskipTests
cd ../polychro
```

`polychro-capability` shares its classloader with the embedded Ikanos engine, which runs on
Restlet 3 and Jackson 3 (`tools.jackson`). Constraints on that classpath:

- **Restlet / MCP SDK** — not pinned: `ikanos-engine` brings Restlet 3 and `mcp-core`. Never
  re-add an `org.restlet` 2.x pin (the old naftiko/framework#433 workaround) — it puts two
  Restlet lines on one classpath.
- **Jackson** — Polychro code stays on Jackson 2; code that touches the Ikanos API
  (`StepHandler`, `IkanosSpec`) uses Jackson 3 and `IkanosMappers`. The root pom imports the
  Jackson 3 BOM before the Jackson 2 one so that `jackson-annotations` matches Jackson 3.
- **`json-schema-validator`** — Polychro keeps 1.x; it wins over the 3.x that Ikanos declares
  (see the root pom for the consequence).
- **OpenTelemetry SDK** — added explicitly (see `polychro-capability/pom.xml`).
- **CEL, protobuf and Guava** — shared by the engine's CEL and `polychro-ruleset-cel`, and by any
  Java rule function: every `dev.cel` artifact at `cel.version`, `protobuf.version` (4.36+) and
  Guava's `-jre` flavor, all matching Ikanos's pins. Move them together on each engine bump. A
  Java function declares them `provided` (see the `FunctionProvider` Javadoc).

`PolychroCapabilityEngineTest` builds the capability with the real engine and runs a tool
call, so a classpath conflict fails the build.

**Separate known issue:** `polychro-rulesets` fails the JaCoCo coverage check on `main` — this
is a pre-existing gap unrelated to the framework bootstrap.

---

## Apache License Header

Every Java source file must begin with this exact header:

```java
/**
 * Copyright 2026 Naftiko
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */
```

---

## Code Style

**Java** — follows Google Style. Configure VS Code with `Language Support for Java by Red Hat` and
apply settings from [naftiko/golden-repo-naftiko — java](https://github.com/naftiko/golden-repo-naftiko/tree/main/java).

**Method visibility** — prefer package-private (no modifier) over `private` for methods that
implement non-trivial logic. This allows direct unit testing from the same package without
reflection. Reserve `private` for truly internal helpers trivially covered by public API tests.

**Coverage** — JaCoCo 100% line + branch coverage is enforced per module. Every new code path
must be tested.

**Guidelines coherence** — after modifying any guidelines file (`AGENTS.md`, `CONTRIBUTING.md`,
`.github/copilot-instructions.md`, or any skill `SKILL.md`), re-read the file in full before
continuing, to verify global coherence and catch contradictions introduced by the edit.

---

## Vulnerability Findings

Findings reported on `main` by the nightly (Trivy, Gitleaks) follow the
[Vulnerability Remediation Cadence](https://github.com/naftiko/golden-repo-naftiko/blob/main/agents-shared/context/engineering.md#vulnerability-remediation-cadence):
deadline per severity and how to accept a finding in `.trivyignore`. It is not restated here.

## Test Writing Rules

**Do:**
- Identify the test type before writing any setup code: **unit test** (isolated, in-process, no
  external I/O) or **integration test** (exercises the full linting stack against real fixtures).
  If the type is ambiguous, **ask before writing any code**.
- Test behavior through the public API — assert observable outcomes, not implementation details.
- When a method is not accessible from a test, make it package-private in production code (remove
  `private`) rather than using reflection.
- Write one focused assertion per test, or group only closely related assertions.
- Name tests in the form `methodShouldDoSomethingWhenCondition`.
- Place test fixtures (YAML/JSON/Markdown files) under `src/test/resources/` of the relevant module.

**Don't:**
- Use `getDeclaredMethod` / `setAccessible(true)` to access non-public methods.
- Write tests whose only purpose is to reach a coverage threshold — every test must document a
  real behavior or guard against a real regression.
- Name tests `shouldCoverXxxBranches` or similar — names must describe behavior, not structure.
- Group unrelated scenarios in a single test method.

---

## PR Review Skill

The `pr-review` skill is served by the **`agents-shared` capability** in the
[`golden-repo-naftiko`](https://github.com/naftiko/golden-repo-naftiko) golden repo
(issue [naftiko/shipyard#23](https://github.com/naftiko/shipyard/issues/23)).
See `.github/instructions/agents-shared.instructions.md` for trigger keywords,
the sync procedure, and prerequisites.

When the PR is from an external/cross-repository contributor, also apply the skill's
"External contributors — extra care" subsection (Part A) — deeper security analysis before
flagging, non-blocking form findings, LLM-assistance disclosure, and a welcoming tone.

---

## Release Notes Drafting Skill

When asked to draft or write release notes for a tag (this repo or `naftiko/fleet`, which
also covers `warden`/`skipper`/`crafter`), load and follow the `release-notes-drafting`
skill via the **`agents-shared`** capability — see
`.github/instructions/agents-shared.instructions.md` for the discovery and sync procedure.
It resolves the previous tag, the boat codename, and every fact from the real commit range
itself — it does not need the previous release link or the boat name supplied manually.

---

## Contribution Workflow

See [CONTRIBUTING.md](CONTRIBUTING.md) for the full workflow. Key rules:

- **Ensure a tracking issue exists** before starting work — it may live in another repo
  (e.g. `naftiko/shipyard`) as long as it traces the change. Propose opening one if none
  exists and wait for confirmation. The user may explicitly waive this; only then proceed.
- **All GitHub interactions must be in English** — issues, PR titles/bodies, inline review
  comments, and commit messages.
- Branch from `main`: `feat/`, `fix/`, or `chore/` prefix.
- **Always `git fetch` + `git pull` (or rebase on origin) before starting any work** on an
  existing branch — another agent or contributor may have pushed commits in the meantime.
- Use [Conventional Commits](https://www.conventionalcommits.org/): `feat:`, `fix:`, `chore:` —
  no scopes for now.
- **Sign off every commit — `git commit -s`, always.** A `Signed-off-by:` trailer matching the
  commit author is mandatory: the [DCO GitHub App](https://probot.github.io/apps/dco/) is a
  required check, and a single unsigned commit blocks the whole PR. Make `-s` reflexive on *every*
  `git commit` you run in this repo — it costs nothing when redundant, and retrofitting it later
  means rewriting history on a branch that may already be under review. The trailer must be
  produced by `-s` at commit time; never hand-write it into the body, and never sign off a commit
  whose author is someone else — the sign-off is that author's certification, not yours.
- **After any history rewrite, re-verify the trailer before pushing** — an interactive rebase, a
  squash, or a `--amend` from another tool can silently drop it. Check the whole branch in one shot
  rather than waiting for CI to tell you:
  ```bash
  git log origin/main..HEAD --format='%h %s%n  signoff: %(trailers:key=Signed-off-by,valueonly)'
  ```
  An empty `signoff:` line is a commit the DCO check will reject. Fix the last commit with
  `git commit -s --amend --no-edit`, or a whole branch with `git rebase --signoff origin/main`.
  Both are idempotent on the trailer (no duplicate is added if one is already present) but **both
  rewrite the commit SHAs** — so run them only when a trailer is genuinely missing, and follow with
  `git push --force-with-lease` (never `--force`).
- `AGENTS.md` improvements are `feat:`, not `chore:`.
- Rebase on `main` before PR — linear history, no merge commits.
- One logical change per PR — keep it atomic.
- CI must be green (build + tests).
- Always read the repository templates before creating issues or PRs:
  - Issues: `.github/ISSUE_TEMPLATE/` — use the matching template, fill in all required fields.
  - PRs: `.github/PULL_REQUEST_TEMPLATE.md` — follow the structure exactly, do not improvise.
- Before submitting a PR body, explicitly confirm to the user that the template has been followed
  (section by section) — without necessarily displaying the full body unless asked.
- When creating issues or PRs with multiline bodies via `gh`, **never construct the body as a
  string in the terminal** — always write the body to a `.md` file in the repo's git-ignored
  `.work/` using the file creation tool, then pass it via `--body-file ".work/<name>.md"` (see
  the always-on working-directory rule).
- When resuming after a context compaction (conversation summary), always re-read any active
  skill's `SKILL.md` before continuing — compaction erases step formalism, workflow constraints,
  and all details defined in the skill.
- Do **not** use `git push --force` — use `--force-with-lease`. This applies everywhere:
  feature branches, fix branches, rebases.
- When the user corrects a mistake, note it immediately and propose an `AGENTS.md` update
  if the correction reveals a missing or wrong rule.

---

## Bug Workflow

When you identify a bug, follow these steps **in order**:

### 1. Open an Issue

Create a GitHub issue using the **Bug Report** template. Fill in all required fields: component,
description (actual vs expected), steps to reproduce, root cause if known, proposed fix.

### 2. Create a dedicated branch from up-to-date `main`

If work is in progress on the current branch, stash it first:

```bash
git stash push -m "wip: <description>"
git checkout main
git pull origin main
git checkout -b fix/<short-description>
```

Never start a fix branch from a feature branch or a stale local `main`.

### 3. Write non-regression tests before committing the fix

1. Write the failing test first (only modify `src/test/`).
2. Run `mvn test` — confirm the new test **fails** (proving the bug exists).
3. Implement the fix in `src/main/`.
4. Run `mvn test` — confirm all tests **pass**.

Do not edit production code and test code in the same phase.

---

## Further Considerations

- **Shared skill server**: the `../framework/.agents/skills/pr-review/` reference is a temporary
  workaround. The target architecture is an Ikanos Capability (`agents-shared`) running as an
  offline MCP server, serving skills to any consumer repo without file-system coupling.
- **Local repo rename**: `c:\work\repos\framework\` → `c:\work\repos\ikanos\` pending.
