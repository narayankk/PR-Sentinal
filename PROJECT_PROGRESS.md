# PR Sentinel — Project Progress

## Current status (audited 2026-12-06)

- Phases 0, 1 and 2 are complete.
- **Phase 3:** the evidence-backed acceptance-criteria review is implemented and evaluated (initial review, 3A
  prompt, criterion-id validation, 3B evaluation, 3C reasoning). RAG is in progress: step 1 of 6
  (embedding client) is done; hybrid retrieval is not started.
- **Phase 4:** 4A (MCP server with three read-only tools, connected to Claude Desktop through `mcp-remote`) is
  implemented. Agentic investigation and reporting are not started, and by design there is no AI agent in the
  application.
- **Phase 5A** (requested 2026-12-06): real GitLab integration (read-only REST API) for merge requests and Java
  sources, selectable next to the mocks. Real Jira integration is the next step and not started.
- Build: `clean verify` passes with 183 tests, 0 failures and 2 skipped (the opt-in live evaluation).
- The project is a Git repository with no commits yet.

## Roadmap (agreed five phases)

| Phase | Scope | Status |
|-------|-------|--------|
| **Phase 0** | Spring Boot foundation and mock integration setup | Complete |
| **Phase 1** | GitLab PR and Jira ticket ingestion | Complete |
| **Phase 2** | Tree-sitter parsing and Java dependency/impact analysis | Complete — parser: JavaParser, see decision 19 |
| **Phase 3** | RAG, embeddings, hybrid retrieval and evidence-backed acceptance-criteria review | Partly complete. Done: evidence-backed review (3A, validation, 3B evaluation, 3C). Not started: RAG, embeddings, hybrid retrieval |
| **Phase 4** | MCP, agentic investigation, evaluation and reporting | Partly complete. Done: 4A MCP tools (the review evaluation was built in 3B). Not started: agentic investigation, reporting |
| **Phase 5** | Real integrations (added on request, 2026-12-06) | In progress. Done: 5A real GitLab merge requests and sources; 5B real Jira Cloud issues. Real credentials not yet configured |

Not yet assigned to a phase: webhook authentication, publishing comments to GitLab / Jira. Real GitLab is Phase 5A;
real Jira is Phase 5B. See also "Architectural follow-ups".

## Environment (verified 2026-12-02; Ollama added 2026-12-04; Node.js added 2026-12-06)

| Tool          | Status        | Version                    | Needed from        |
|---------------|---------------|----------------------------|--------------------|
| JDK           | Installed     | Oracle JDK 21.0.9 LTS      | Phase 0            |
| Maven         | Installed     | 3.9.11 (wrapper also pins 3.9.11) | Phase 0     |
| Git           | Installed     | 2.56.1                     | Phase 0            |
| IntelliJ IDEA | Installed     | 2026.3                     | Phase 0 (optional) |
| Docker Desktop| Not installed (not needed: RAG uses embedded Lucene, decision 43) | — | — |
| Ollama        | Installed (per user, winget) | 0.40.19; models `qwen2.5-coder:7b` (4.7 GB), `qwen2.5-coder:3b` (1.9 GB), `nomic-embed-text` (274 MB, pulled 2026-12-11) | Phase 3 (local LLM and embeddings) |
| Node.js       | Installed (winget, LTS) | 26.14.0 (npm/npx 11.21.3) | Phase 4A (MCP Inspector, `mcp-remote` bridge for Claude Desktop; not needed by the application) |
| Claude Desktop| Installed (Microsoft Store package) | 3.6556.2.0; config in `%LOCALAPPDATA%\Packages\Claude_*\LocalCache\Roaming\Claude\` | Phase 4A (optional MCP client) |

## Decisions

| # | Decision | Reason |
|---|----------|--------|
| 1 | Spring Boot **3.5.16** | Latest 3.x release; requirement is 3.x. Spring Boot 4.x upgrade to be evaluated later (3.5 OSS support window is ending). |
| 2 | Modular monolith, base package `com.prsentinel` | Simple to run and understand; modules can be split later. |
| 3 | Maven Wrapper pinned to Maven 3.9.11 (`only-script` type) | Reproducible builds without a global Maven install; no binary jar committed. |
| 4 | Create packages only when they hold a class | Git does not track empty folders; avoids placeholder code. |
| 5 | Errors use Spring `ProblemDetail` (RFC 9457) | Standard format, no custom error DTO needed. |
| 6 | Custom `/api/v1/health` plus Actuator `/actuator/health` | API-level check for clients; Actuator for infrastructure probes. |
| 7 | Integrations (GitLab, Jira) start as mocks with **synthetic** data (`DEMO-*` keys, `demo-user-*` authors) | No confirmed access to company systems; no real identifiers in the repository. |
| 8 | Webhook payload uses GitLab's real field names and action values (`open`, `update`) | A real GitLab webhook can be pointed at the endpoint later without changes. |
| 9 | Webhook only identifies the MR; MR data is fetched through `GitLabClient` | GitLab is the source of truth; same flow for real and mock clients. |
| 10 | HTTP errors when the PR cannot be processed (400 invalid, 422 unsupported, 404 PR not found); HTTP 200 with a specific `status` when the PR is ingested but requirement context is incomplete | Callers can distinguish "bad request" from "PR without usable ticket"; a ticket is never guessed. |
| 11 | Jira key precedence: source branch → title → description; left to right; first wins; others reported as a warning | Deterministic and documented; branch naming is the most deliberate link. |
| 12 | Optional Jira project-key allow-list `pr-sentinel.jira.project-keys` (**default empty**) plus a built-in deny-list of technical terms | Key-shaped terms like `SGTIN-96` / `UTF-8` can look like tickets. No tenant-specific default in configuration. |
| 13 | Acceptance criteria parsed from an `Acceptance Criteria` section (plain or Markdown heading) of the Jira description: numbered/bulleted items, nested items and wrapped lines kept with their parent; text before the first item, a second heading and list items after the section end that look like further criteria are reported as warnings | Rule-based and predictable; no LLM in this phase. The section end is a heuristic, so likely omissions are reported instead of guessed. Gherkin and Jira wiki markup are reported as unsupported. |
| 14 | Separate DTO packages: `webhook` (incoming), `pullrequest` / `jira` (client results), `review` (API response) | Webhook format, external API formats and our own API can change independently. |
| 15 | Client implementation selected per integration with `pr-sentinel.gitlab.client` / `pr-sentinel.jira.client` (`@ConditionalOnProperty`, default `mock`) | Exactly one bean per client interface; a real client can be added later with another value (e.g. `rest`) without bean conflicts. No new dependency. |
| 16 | Diff line counts are derived from hunk headers (`@@ -a,b +c,d @@`), counted once per file and reused for the summary | Content starting with `--` / `++` is counted correctly; file metadata is never counted. |
| 17 | Validation errors report JSON property paths (`object_attributes.source_branch`), resolved through Jackson | Clients see the names they sent; respects `@JsonProperty` and naming strategies. |
| 18 | Spring tests pin every property they depend on via `@SpringBootTest(properties = …)` | Test properties override environment variables, so results do not depend on the developer's machine. |
| 19 | Phase 2 parses Java with **JavaParser** (`javaparser-core` 3.27.1), not Tree-sitter. The phase name is unchanged | Pure Java, one dependency without transitive dependencies, typed Java 21 AST. Tree-sitter would need native JNI bindings per platform and a hand-written walk over an untyped syntax tree. It only pays off for multi-language support, which is not required; it can still be added behind `JavaSourceParser` later. |
| 20 | Java sources are obtained through a `CodeSourceProvider` interface (`pr-sentinel.code-source.provider`, default `mock`); the mock serves a synthetic repository from `src/main/resources/mock-repository/` | Dependents of a changed class live in unchanged files, so the whole repository is needed, not only the diff. Resources (not test fixtures) so that the running application can use the mock. |
| 21 | Class-level dependency graph built by name matching: fully qualified name → explicit import → same package → wildcard import; edges record EXTENDS / IMPLEMENTS / FIELD / METHOD_CALL / STATIC_IMPORT / REFERENCE | Understandable and good enough for a first version; no compiler-level symbol resolution needed. |
| 22 | Impact keeps four separate categories (changed, used, potentially affected, potentially affected tests); only **direct** dependents are reported | Avoids reporting large parts of the repository; used classes are context, not affected. |
| 23 | Changed methods are derived by mapping diff lines (new line numbers) onto method line ranges of the parsed source branch | Lets reviewers see whether a dependent actually calls a changed method (`callsChangedMethods`). |
| 24 | The analysis is a separate `codeAnalysis` object with its own status and warnings; it never fails the webhook and does not change the Phase 1 status or warnings | Phase 1 behaviour stays unchanged; missing sources or parse errors are visible but not fatal. |
| 25 | One `LlmClient` interface with one implementation, `OllamaLlmClient` (local Ollama, native `/api/chat` via `RestClient`, no SDK), selected by `pr-sentinel.review.provider` (`ollama` default, `disabled`) | Free, local, no API key, no data leaves the machine; another provider is one new class. The workflow contains no model-specific logic. |
| 26 | The model must answer in a fixed JSON schema (Ollama structured outputs), temperature 0; prompt and schema are resources in `src/main/resources/review/` | Reliable parsing even with small local models; prompts can change without code changes. |
| 27 | Evidence is verified in code (`EvidenceVerifier`): quotes are searched in the diff and source the model saw. Unsupported findings become `UNVERIFIED`; unsupported "implemented" verdicts become `CANNOT_ASSESS` | The model's claims are not trusted blindly; every adjustment is reported in `warnings`. |
| 28 | Initial review without RAG or embeddings. The material is the ticket, the diffs, the Phase 2 impact and the line-numbered sources of changed, related-test, affected and used classes, within size limits | Enough for small MRs; retrieval is the next Phase 3 step for larger repositories. |
| 29 | The review is a separate `aiReview` object with status `COMPLETED`, `SKIPPED` or `FAILED`. It runs synchronously after Phase 1 + 2 and never changes their results | Review failures are distinguishable from ingestion and code-analysis failures. Synchronous for simplicity (see A5). |
| 30 | Criterion ids are validated in Java (`CriterionReferenceValidator`): unknown ids dropped, duplicates resolved first-wins, unknown finding references removed; Phase 3C consistency between the model's checks and its status is a **warning only** | Mechanical errors are corrected and reported; the model's conclusions are never silently changed. |
| 31 | Review quality is measured in test code against hand-written expectations with transparent keyword matching (no LLM judge); recorded real outputs are replayed in every build, live runs are opt-in | Repeatable, free, and keeps evaluation logic out of production. Expectations are never adjusted to make a run pass. |
| 32 | MCP via the official MCP Java SDK 2.2.0 (`mcp-core` + `mcp-json-jackson2`), Streamable HTTP servlet transport registered at `/mcp` in the existing Tomcat | Jackson 2 matches Spring Boot 3.5 (the `mcp` bundle uses Jackson 3; the Spring WebMVC module is not released for 2.x). One application, one port. |
| 33 | MCP tools are read-only wrappers around existing beans; the AI review is not exposed; no agent in PR Sentinel | No duplicated business logic; a tool call is cheap and predictable; tool selection is left to the MCP client. |
| 34 | Claude Desktop connects through `mcp-remote` (stdio → HTTP bridge, via `npx`) | Claude Desktop's config file starts local stdio servers; Custom Connectors are reached from Anthropic's cloud and cannot see `localhost`. |
| 35 | Real GitLab behind the existing interfaces: `pr-sentinel.gitlab.client=rest` (`GitLabRestClient`) and `pr-sentinel.code-source.provider=gitlab` (`GitLabCodeSourceProvider`), sharing a small `GitLabApi` helper (Spring `RestClient`, no GitLab SDK); mocks stay the default | No changes to ingestion, analysis, review or MCP logic; no new dependency; tests and local development keep working offline. |
| 36 | Sources are read at the merge request's head commit SHA (`MergeRequest.headSha` → `sourceRef()`, also returned as `pullRequest.headSha`), cached per commit | Analysis and review see exactly the same, immutable code; the review does not download the repository a second time. |
| 37 | Read-only `GET` requests; token only from configuration (`pr-sentinel.gitlab.token`), sent in the `PRIVATE-TOKEN` header, never in URLs, logs or messages; GitLab failures → `GitLabApiException` → HTTP 502 (503 + `Retry-After` for rate limits); 404 → existing "not found" | Least privilege (`read_api`); callers can tell "bad request" from "GitLab failed"; no secrets leak through errors. |
| 38 | Sources loaded with one request per `.java` file (tree + raw files), limited by `max-source-files` (500); no retries | Simplest happy path; large repositories need an archive download or local clone later. |
| 40 | Real Jira behind the existing `JiraClient` interface: `pr-sentinel.jira.client=rest` (`JiraRestClient`, Jira Cloud REST API v3, `RestClient`, no SDK), same conventions as Phase 5A (encoded URI variables, timeouts, credentials only in headers, `JiraApiException` → 502 / 503 + `Retry-After`); 404 → existing `JIRA_TICKET_NOT_FOUND` | No change to ingestion, extraction, analysis, review or MCP logic; mock stays the default. |
| 41 | ADF descriptions converted to plain text (`AdfText`: headings `##`, lists `1.` / `-`, nested lists indented) instead of changing `AcceptanceCriteriaExtractor`; optional `acceptance-criteria-field` appended as an "Acceptance Criteria" section | The proven text parser is reused unchanged; mock and real tickets go through the same extraction. |
| 42 | Authentication: HTTP Basic with account email + API token (Jira Cloud's method for scripts); read-only, needs Browse projects | Least privilege; Data Center (v2 API, personal access tokens) is out of scope for now. |
| 39 | Configuration in property files instead of environment variables: `application.yml` holds direct values (same keys and defaults); local overrides and the GitLab token go in `config/application-local.yml` (git-ignored, profile `local`, outside the jar), created from `config/application-local.example.yml`; `.env.example` removed | One place to see and change settings, beginner-friendly in IntelliJ; secrets stay out of Git and out of the build artifact. Command-line arguments still work for one-off changes. |
| 43 | RAG vector store: **embedded Apache Lucene** (BM25 + HNSW vector search in one local index) behind a `VectorStore` interface; Docker / pgvector not used (decided 2026-12-11) | Free and local, no infrastructure to install; real BM25 for identifiers; pgvector can be added later as another implementation. |
| 44 | Embeddings with Ollama `nomic-embed-text` behind an `EmbeddingClient` interface (`OllamaEmbeddingClient`, `/api/embed`, batches, `search_document:` / `search_query:` prefixes); vectors checked and normalised to length 1 | Local and free like the review model; 8K-token context fits whole methods; unit vectors make cosine similarity a dot product. |
| 45 | RAG is written by hand (no Spring AI) and stays free: no paid model API | Same style as the Ollama client; every step can be explained and tested. Claude is used only through the MCP server in Claude Desktop. |

## Completed tasks

### Phase 0
- [x] Environment inspection
- [x] Maven project with Java 21 and Spring Boot 3.5.16, Maven Wrapper
- [x] `GET /api/v1/health` endpoint + `HealthResponse` DTO
- [x] `application.yml`, global exception handler (ProblemDetail)
- [x] Tests, README, .gitignore, .env.example; Git repository initialised (no commit yet)

### Phase 1
- [x] `POST /api/v1/webhooks/gitlab` with Bean Validation (400 with JSON-named field errors)
- [x] Supported event/action check (422 for unsupported)
- [x] `GitLabClient` + `MockGitLabClient` (6 merge request fixtures with realistic Java diffs)
- [x] `JiraClient` + `MockJiraClient` (3 tickets; unknown keys → not found)
- [x] `JiraTicketExtractor` with documented precedence and false-positive protection
- [x] `AcceptanceCriteriaExtractor` (rule-based, nested and wrapped criteria, explicit issues)
- [x] `PullRequestIngestionService` orchestration → `PullRequestReviewRequest`
- [x] Sample payloads in `samples/`

### Phase 1 code-review fixes
- [x] B1 — diff line counting (`DiffLineCounter`)
- [x] B2 — validation errors use JSON property names (`JsonPropertyPaths`)
- [x] B3 — tests independent of environment variables
- [x] B4 — nested acceptance criteria kept with their parent
- [x] B5 — wrapped lines and nested numbering no longer end the criteria section
- [x] B6 — synthetic identifiers only; no tenant-specific default
- [x] A2 — configurable mock client selection
- [x] Audit follow-up: criteria after an early section end (second heading, numbering continued after a paragraph) are reported; a wrapped line ending with a colon keeps its sub-items
- [x] 97 tests passing at the end of Phase 1 (94 also verified with conflicting `PR_SENTINEL_*` environment variables set)

### Phase 2
- [x] `CodeSourceProvider` + `MockCodeSourceProvider` (synthetic catalog repository, 8 Java files incl. one test)
- [x] `JavaSourceParser` (JavaParser, Java 21): package, imports, classes / interfaces / enums / records, extends / implements, fields, methods and constructors with parameters, return types and line ranges, method calls with target type where determinable, referenced types; syntax errors reported
- [x] `DependencyGraph` (class level, name matching via package and imports)
- [x] `CodeImpactAnalyzer`: changed classes and methods, dependencies used, potentially affected classes and tests, deleted classes still referenced
- [x] `CodeAnalysisService` integrated into `PullRequestIngestionService`; response field `codeAnalysis`
- [x] Mock MR 48 (changes `ProductService`, ticket `DEMO-1004`) and MR 49 (no Java files)
- [x] 130 tests passing (33 new)

### Phase 3 (evidence-backed AI review)
- [x] `LlmClient` interface + `OllamaLlmClient` (structured output, timeouts, clear error messages)
- [x] `ReviewContextBuilder` (ticket, criteria, diffs, Phase 2 impact, prioritised line-numbered sources, size limits)
- [x] `AiReviewService` + `EvidenceVerifier` (grounding rules, see decision 27); response field `aiReview`
- [x] System prompt and output schema as resources; configuration in `application.yml` and environment variables
- [x] Mock MR 50 + ticket `DEMO-1005` (category management, built with known gaps as ground truth)
- [x] Real runs with `qwen2.5-coder:7b` on MR 48 and MR 50 (results and accuracy in README)
- [x] 144 tests passing (14 new); every test uses a scripted model or `provider=disabled`
- [x] Phase 3A: prompt and output schema rewritten (clause-by-clause criteria, category / severity / confidence definitions)
- [x] `CriterionReferenceValidator`: criterion ids checked (unknown, duplicate, unknown finding references reported in `warnings`)
- [x] Phase 3B: evaluation in test code (`com.prsentinel.evaluation`): hand-written expectations for MR 48 / MR 50, keyword-based finding matching, four recorded real reviews, opt-in live run (`-Dpr-sentinel.evaluation.live=true`). 159 tests (2 live tests skipped by default)
- [x] Phase 3C: per-criterion `checks` and `testCoverage` in the output schema, step-based system prompt, criteria placed after the code, warning when checks contradict the status. MR 48 and MR 50 criteria 3/3 · 3/3 correct
- [x] RAG step 1 (2026-12-11): `EmbeddingClient` + `OllamaEmbeddingClient` (`nomic-embed-text`, batches, task prefixes, vector checks and normalisation, clear errors), configuration under `pr-sentinel.retrieval.embedding`, unit tests and an opt-in live test (`-Dpr-sentinel.embedding.live=true`). `clean verify`: 209 tests, 0 failures, 3 skipped by default (the opt-in live tests)
- [ ] RAG steps 2-6: code chunking, Lucene index, hybrid retrieval (vector + BM25 + graph, RRF), review integration, evaluation with a larger mock project

### Phase 4A (MCP tools)
- [x] MCP server with the official MCP Java SDK 2.2.0, Streamable HTTP at `/mcp` in the same application
- [x] Read-only tools `get_pr_details`, `get_jira_ticket`, `analyze_code_impact`, delegating to `GitLabClient`, `JiraClient` + `AcceptanceCriteriaExtractor` and `CodeAnalysisService`; unknown items and invalid arguments returned as tool errors
- [x] `McpToolsIntegrationTest` (5 tests, real SDK client against the application on a random port). 169 tests (2 live tests skipped by default)
- [x] Verified manually with curl and through `mcp-remote` (the bridge Claude Desktop uses); Claude Desktop configured locally (outside the repository) for `http://localhost:8089/mcp`
- [ ] Agentic investigation and reporting (later Phase 4 steps, not started)

### Phase 5A (real GitLab merge requests)
- [x] `GitLabApi` (base URL + `/api/v4`, full encoding of path variables, token header, timeouts, `X-Next-Page` pagination, safe error translation) and `GitLabApiException`
- [x] `GitLabRestClient`: MR metadata + all diff pages → existing `MergeRequest` / `FileChange` (added / deleted / modified incl. renames), head commit SHA
- [x] `GitLabCodeSourceProvider`: repository tree + raw `.java` files at the head commit, per-commit cache, file limit
- [x] Analysis and review read sources at `sourceRef()` (head SHA, else branch); `pullRequest.headSha` in the response
- [x] Error mapping in `GlobalExceptionHandler` (502 / 503 + `Retry-After`); MCP tools return GitLab failures as tool errors
- [x] Configuration in `application.yml` / `.env.example` (`GITLAB_BASE_URL`, `GITLAB_TOKEN`, timeout, file limit); README instructions for a real MR
- [x] 14 new tests: mocked HTTP responses for client and provider, and the whole webhook against a fake GitLab REST API (JDK HTTP server). 183 tests, none contacts a real GitLab
- [ ] Not tested against a real GitLab instance (no access configured; to be done by the user, see README)

### Configuration migration (property files, 2026-12-06)
- [x] All 12 environment-variable placeholders in `application.yml` replaced by their previous default values (keys, types and meanings unchanged)
- [x] `config/application-local.example.yml` (template, no credentials) and git-ignored `config/application-local.yml`, activated with the `local` profile
- [x] `.env.example` removed; README, ARCHITECTURE and this file updated; startup message for a missing base URL names `pr-sentinel.gitlab.base-url`
- [x] `ConfigurationProfilesTest` (5 tests: defaults select the mocks, the local profile selects the real GitLab providers and keeps other defaults, the local file is ignored without the profile, the base URL is still required, unknown provider values still fail)

### Phase 5B (real Jira issues, 2026-12-07)
- [x] `JiraRestClient`: `GET /rest/api/3/issue/{key}` (summary, description, status, issue type, optional criteria field) → existing `JiraTicket`; Basic auth; timeouts; safe error translation (`JiraApiException`)
- [x] `AdfText`: Atlassian Document Format → plain text for the existing `AcceptanceCriteriaExtractor`
- [x] `GlobalExceptionHandler` (502 / 503 + `Retry-After`) and MCP `get_jira_ticket` tool errors
- [x] Configuration keys with safe empty defaults in `application.yml`; commented block in `config/application-local.example.yml`; no real URLs or credentials
- [x] 9 new tests: `JiraRestClientTest` (6, mocked HTTP) and `JiraRestIntegrationTest` (3, webhook against a fake Jira). 197 tests, 0 failures, 2 skipped
- [ ] Real Jira site and credentials (configuration to be completed later); not yet run against a real Jira

### Final audit (2026-12-06)
- [x] Architecture and features checked against the code; `clean verify`: 169 tests, 0 failures, 2 skipped
- [x] README brought up to date; `docs/ARCHITECTURE.md` and `docs/DEMO_GUIDE.md` added
- [x] Demo commands checked against a running instance (MR 49 skipped, MR 999 → 404, live MR 50 review in 177 s: AC-1 IMPLEMENTED, AC-2 and AC-3 NOT_IMPLEMENTED, the same two findings as the recorded Phase 3C run)

#### Evaluation results (qwen2.5-coder:7b)

| Review | Criteria correct | Expected findings (detected / wrong category / missed) | Known false positives | Evidence verified | Result |
|--------|------------------|------------------------------------------|----|-------|------|
| MR 48, initial prompt | 3/3 | 1 / 0 / 1 | 1 (ProductController validation) | 5/5 | FAIL |
| MR 50, initial prompt | 2/3 (AC-2 wrong) | 0 / 2 / 1 | 0 | 5/5 | FAIL |
| MR 48, Phase 3A prompt | 3/3 | 0 / 0 / 2 | 0 | 3/3 | FAIL |
| MR 50, Phase 3A prompt | 2/3 (AC-2 wrong) | 0 / 1 / 2 | 0 | 6/6 | FAIL |
| MR 48 / MR 50, live re-run (Phase 3A) | 3/3 · 2/3 | 0/0/2 · 0/1/2 | 0 · 0 | 3/3 · 4/4 | FAIL · FAIL |
| MR 48 / MR 50, Phase 3C draft prompt | 2/3 (AC-2 NOT_IMPLEMENTED) · 1/3 (AC-2, AC-3 CANNOT_ASSESS) | 1/0/1 · 1/0/2 | 0 · 0 | 6/6 · 1/1 | FAIL · FAIL |
| MR 48 / MR 50, Phase 3C prompt | **3/3 · 3/3** | 0/0/2 · 1/0/2 | 0 · 0 | 6/6 · 1/1 | FAIL · FAIL |

Phase 3C: per-criterion `checks` (requirement / code / actual behaviour / result) and `testCoverage` in the model
answer, shown in the criterion `explanation`; acceptance criteria moved to the end of the prompt; step-based system
prompt with general Java semantics guidance; warning (no override) when checks contradict the status. MR 50 AC-2 is
assessed correctly for the first time. Missing-test findings remain unstable, MR 50's case-sensitivity finding is
correct in substance but worded outside the evaluation keywords, and findings about absent code carry no evidence
and are therefore shown as UNVERIFIED.

## Known limitations (Phase 1)

- No webhook authentication (`X-Gitlab-Token` not verified). Do not expose publicly.
- Only `open` and `update` actions; `reopen` and others return 422.
- Lowercase Jira keys in branch names (`feature/demo-123`) are not recognised.
- Without a configured project-key allow-list, key-shaped terms (e.g. `SGTIN-96`, `PR-42`) can be picked up as additional keys; branch precedence and warnings limit the impact.
- Acceptance criteria: only the documented text format. Jira wiki markup, Gherkin (Given/When/Then), Jira custom fields and Atlassian Document Format (ADF) are not supported yet (wiki markup and Gherkin are reported as warnings).
- Acceptance criteria section end is heuristic: a non-list line directly after a criterion is joined to it (an untitled remark or a title such as `*Out of scope*` without a blank line or colon ends up inside the last criterion); list items found after the section end are reported but not extracted; mixed tab/space indentation can break nesting; `1.1` attaches to the most recent criterion; letter sub-items (`a)`) are flattened; bold headings (`*Acceptance Criteria:*`) are not recognised.
- Diff counting trusts hunk headers: malformed or merge-commit combined (`@@@`) headers give zero or low counts; a line count larger than an `int` causes an error (HTTP 500).
- Validation error paths: lists inside lists, `@JsonUnwrapped` and `@JsonAlias` are not mapped (not used by the current request types).
- Client selection: an unknown or empty `pr-sentinel.*.client` value fails at startup with Spring's generic "required a bean" message, which does not name the property.
- Renamed files are not modelled separately (only added / modified / deleted).
- Only `mock` client implementations exist; any other `pr-sentinel.*.client` value stops the application at startup.

## Known limitations (Phase 2)

- No compiler-level symbol resolution: inherited methods, overloads, generics, `var` variables, chained calls (`a.b().c()`), lambda parameters, reflection and framework wiring (Spring configuration, dependency injection by interface) are not resolved. A call on an interface links to the interface, not to its implementations.
- Only direct dependents are reported; indirect (transitive) impact is not.
- Nested and local classes are treated as part of their top-level class. Explicit imports of nested classes (`import a.Outer.Inner;`) create no edge.
- Tests are recognised by the `src/test/` path convention and by name (`…Test`, `…Tests`, `…IT`, `…IntegrationTest`). Test resources and non-Java tests are not considered.
- Changed methods rely on the diff matching the parsed source of the source branch. Changes to fields, imports or annotations are only flagged (`changesOutsideMethods`).
- Files with syntax errors are excluded completely (no partial results). Only `.java` files are analysed (no Kotlin, Groovy, build files or configuration).
- The whole repository is parsed on every request: fine for the mock repository, too slow for large repositories without caching or incremental analysis.
- The mock source provider ignores the branch and only contains the catalog sample; the Phase 1 sample MRs 42–47 report their sources as not available.
- Deleted classes are named from their path (`src/<set>/java/...`); other layouts are reported as not checked.
- Only a `mock` source provider exists; any other `pr-sentinel.code-source.provider` value stops the application at startup.

## Known limitations (Phase 3, initial AI review)

- Review quality depends on the model. In the real runs `qwen2.5-coder:7b` found the missing sort (MR 50, AC-3) and the missing negative-discount test (MR 48). It also made mistakes:
  - it wrongly claimed the case-sensitive duplicate check is case-insensitive (MR 50, AC-2);
  - it missed that the rounding test does not exercise rounding (MR 48);
  - it categorised "no tests" as `BUG`.
  Larger models should do better.
- Grounding proves that quoted code exists, not that the reasoning about it is right: the AC-2 error above had verified evidence.
- A review takes about 2–5 minutes on a laptop and runs inside the webhook request (A5).
- No retrieval: only the classes selected by the Phase 2 impact analysis are shown, within `max-source-chars` and `max-diff-chars`; omitted files are listed in `limitations`.
- No caching or idempotency: every webhook delivery triggers a new model call.
- The model cannot run or compile code. It does not see framework configuration or how exceptions reach API callers.
- One model call per review. Answers can differ between models or Ollama versions despite temperature 0.

Observed after Phase 3C (open):
- Findings about missing behaviour carry no quote and are therefore always shown as `UNVERIFIED`.
- The model sometimes repeats the category as the finding title (`"title": "MISSING_REQUIREMENT"`).
- The "Phase 3" limitation above that the model got MR 50 AC-2 wrong applies to the earlier prompts. With the
  Phase 3C prompt, AC-2 was assessed correctly in the recorded run and in a live run.

## Known limitations (Phase 4A, MCP)

- No authentication on `/mcp`, and the endpoint cannot be switched off. For local use only, like the webhook.
- `get_pr_details` returns the full diff of every changed file, which can be large for real merge requests.
- The AI review is not available as a tool.
- Claude Desktop needs the third-party `mcp-remote` bridge and Node.js. Its configuration is machine-local and
  not part of the repository.
- MCP SDK 2.2.0 declares Reactor 3.9 while Spring Boot 3.5 manages Reactor 3.7. The tests pass with this
  combination, but it should be re-checked on upgrades.

## Known limitations (Phase 5A, real GitLab)

- Not yet verified against a real GitLab instance; tests use mocked and fake HTTP servers only.
- Uses the `/diffs` endpoint (current GitLab versions), not the deprecated `/changes`.
- Diffs marked too large or collapsed by GitLab arrive empty (logged, not reported in the response).
- Renamed files are reported as `MODIFIED` with both paths (no separate rename type, see Phase 1 limitations).
- One request per Java file; repositories above `max-source-files` (default 500) are refused (`codeAnalysis` `FAILED`). No archive download or local clone.
- No retries or back-off on rate limits or temporary failures; a rate limit fails the webhook with 503 + `Retry-After`.
- GitLab answers 404 for projects the token cannot see, so missing access looks like "merge request not found".
- The webhook is still unauthenticated (`X-Gitlab-Token` not verified): do not expose it to GitLab on a public network.
- With the mock Jira, real merge requests usually report `NO_JIRA_TICKET_LINKED` or `JIRA_TICKET_NOT_FOUND`; use the real Jira client (Phase 5B).

## Known limitations (Phase 5B, real Jira)

- Jira Cloud REST API v3 with email + API token only; Jira Data Center/Server (v2 API, personal access tokens) and OAuth are not supported.
- Not yet verified against a real Jira site; tests use mocked HTTP responses and a fake Jira server.
- ADF → text keeps only text: formatting, images, attachments and macros are dropped; tables become `a | b` lines.
- Acceptance criteria still need the documented heading + list format (or the configured custom field with list items).
- Jira answers 404 for issues the account cannot see, so missing permission looks like `JIRA_TICKET_NOT_FOUND`.
- No retries; Jira failures (401/403/5xx/timeout) fail the webhook with 502 (503 for rate limits).

## Architectural follow-ups (documented, not implemented)

- **A1 — Webhook acknowledgement:** a real GitLab hook also receives `close`, `merge`, `approved`, … events. These should be acknowledged (e.g. 200/202 "ignored") instead of 4xx, otherwise GitLab may treat the hook as failing and disable it.
- **A3 — Webhook vs. fetched data:** some fields are required in the webhook (title, branches) but taken from GitLab; the project name comes from the webhook; the webhook project id is not cross-checked with the fetched MR.
- **A4 — Public DTOs expose internal types:** `FileChangeType` (GitLab DTO) and `JiraKeySource` (internal model) are part of the response JSON.
- **A5 — Synchronous processing and inline diffs:** the full diff is processed inside the HTTP request and returned inline; large MRs and GitLab's response-time expectations will need asynchronous processing and/or diff truncation. Phase 2 adds parsing of the whole repository to the same request; Phase 3 adds a model call of several minutes.
- **A6 — Idempotency:** `update` events fire for every MR edit (labels, title, …); repeated and duplicate deliveries need idempotent handling and should skip updates without new commits.
