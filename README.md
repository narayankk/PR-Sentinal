# PR Sentinel

PR Sentinel is an AI-powered Pull Request review and code impact analysis platform (in development).

The goal: when a GitLab merge request is opened, PR Sentinel finds the linked Jira Cloud ticket,
extracts its acceptance criteria, analyses the code diff and affected Java code, and publishes an
evidence-backed review that highlights missed or incorrectly implemented requirements.

> **Current status.** Implemented and tested:
> - **Phases 0–2:** a simulated GitLab merge request webhook is turned into a structured review request, made of
>   the PR data and diff, the linked Jira ticket with its acceptance criteria, and a Java code impact analysis.
> - **Phase 3 (AI review part):** an evidence-checked AI review by a local Ollama model, plus an evaluation
>   framework that measures review quality.
> - **Phase 4A:** an MCP server exposing three read-only tools, which can be used from Claude Desktop.
> - **Phase 5A:** optional real GitLab integration (read-only REST API) for merge requests and Java sources.
> - **Phase 5B:** optional real Jira Cloud integration (read-only REST API v3, including Atlassian Document Format).
>
> By default GitLab, Jira and the repository sources are mocked with synthetic data, so no credentials, cloud
> services or paid APIs are needed. PR Sentinel contains **no AI agent**: it makes one model call per review, and MCP
> clients decide themselves which tools to call.
>
> In progress: RAG with embedded Lucene and local `nomic-embed-text` embeddings (step 1 of 6, the embedding client,
> is done). Not implemented yet: hybrid retrieval (rest of Phase 3), agentic investigation and reporting (rest of
> Phase 4). See [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md) for the roadmap.

**Documentation:**
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): components, data flow, AI review pipeline, MCP integration.
- [docs/DEMO_GUIDE.md](docs/DEMO_GUIDE.md): a step-by-step demo with the mock data.
- [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md): roadmap, decisions, evaluation results, limitations.

## Tech stack

- Java 21
- Spring Boot 3.5 (Web, Actuator, Validation)
- JavaParser (Java source parsing for code impact analysis)
- Ollama (local LLM server for the AI review; called over HTTP with Spring's `RestClient`, no SDK)
- Official MCP Java SDK 2.2.0 (`mcp-core` + `mcp-json-jackson2`) for the MCP server
- Maven (via the included Maven Wrapper)
- JUnit 5, Mockito, Spring Boot Test / MockMvc

## Prerequisites

- JDK 21 (`java -version` should report 21)
- No Maven installation needed — use `mvnw` / `mvnw.cmd`
- For the AI review (optional): [Ollama](https://ollama.com) with the review model, see
  [AI review setup](#ai-review-setup). Without it the application works; `aiReview.status` is then `FAILED`
  (or `SKIPPED` with `pr-sentinel.review.provider: disabled`, see [Configuration](#configuration)).
- For the MCP Inspector or Claude Desktop (optional): Node.js LTS (`npx`), see [MCP tools](#mcp-tools-phase-4a).

## Build and run

Windows (PowerShell / cmd):

```powershell
.\mvnw.cmd clean verify          # compile + run tests + package
.\mvnw.cmd spring-boot:run       # start the app
# or
java -jar target\pr-sentinel-0.0.1-SNAPSHOT.jar
```

macOS / Linux / Git Bash:

```bash
./mvnw clean verify
./mvnw spring-boot:run
```

All settings, including the port (default `8080`), are in property files: see [Configuration](#configuration).
With your local settings, add the `local` profile, e.g. `.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"`.

From IntelliJ IDEA: open the folder (it is detected as a Maven project) and run `PrSentinelApplication`
(set the active profile to `local` to use `config/application-local.yml`).

## Endpoints

| Method | Path               | Purpose                                         |
|--------|--------------------|-------------------------------------------------|
| GET    | `/api/v1/health`   | Application health (`{"application":"PR Sentinel","status":"UP"}`) |
| GET    | `/actuator/health` | Spring Boot Actuator health for infrastructure  |
| POST   | `/api/v1/webhooks/gitlab` | Simulated GitLab merge request webhook → structured review request |
| POST / GET / DELETE | `/mcp` | MCP server (Streamable HTTP), see [MCP tools](#mcp-tools-phase-4a) |

```bash
curl http://localhost:8080/api/v1/health
```

Errors are returned in RFC 9457 `application/problem+json` format.

## Trying the GitLab webhook

```powershell
curl.exe -X POST http://localhost:8080/api/v1/webhooks/gitlab `
  -H "Content-Type: application/json" `
  --data-binary "@samples/gitlab-merge-request-opened.json"
```

The webhook only identifies the merge request (`project.id` + `object_attributes.iid`); the MR data
itself comes from `MockGitLabClient`. Available mock merge requests (project id `101`):

| IID | Scenario | Expected `status` |
|-----|----------|-------------------|
| 42  | Jira key in branch, 4 changed files | `READY_FOR_REVIEW` |
| 43  | Jira key in title | `READY_FOR_REVIEW` |
| 44  | Jira key in description, ticket has no acceptance criteria | `NO_ACCEPTANCE_CRITERIA` |
| 45  | No Jira key | `NO_JIRA_TICKET_LINKED` |
| 46  | Jira key for a ticket that does not exist | `JIRA_TICKET_NOT_FOUND` |
| 47  | Several Jira keys (branch wins, warning added) | `READY_FOR_REVIEW` |
| 48  | Changes `ProductService` (Phase 2 code impact sample, ticket `DEMO-1004`) | `READY_FOR_REVIEW`, code analysis `COMPLETED` |
| 49  | Only `README.md` changed | `NO_JIRA_TICKET_LINKED`, code analysis `SKIPPED`, AI review `SKIPPED` |
| 50  | Adds `CategoryService.addCategory` (Phase 3 AI review sample, ticket `DEMO-1005`, built with known gaps) | `READY_FOR_REVIEW` |
| other | Merge request does not exist | HTTP 404 |

All mock data is synthetic: Jira keys `DEMO-1001` to `DEMO-1005` (and the non-existent `DEMO-9999`),
authors `demo-user-a/b/c`, Java packages `com.example.inventory` and `com.example.catalog`.

Tip: set `pr-sentinel.jira.project-keys: DEMO` (e.g. in `config/application-local.yml`) to restrict Jira keys to the
mock project.
Without it (the default) the title of MR 42 also yields a warning `ignored: SGTIN-96`, because `SGTIN-96`
looks like a Jira key.

### Acceptance criteria format

The Jira description must contain an `Acceptance Criteria` heading (optionally `Acceptance Criteria:` or
`## Acceptance Criteria`) followed by list items:

```text
Acceptance Criteria:
1. Export product data.
   - Include product identifier.      <- nested items stay part of criterion 1
1.1 Include company prefix.           <- nested numbering stays part of criterion 1
2. Validate exported data that
spans two lines.                      <- wrapped lines are joined

Notes:                                <- a heading or a new paragraph ends the section
```

Supported markers: `1.` `1)` `-` `*` `+` `•`. Not supported yet (status `NO_ACCEPTANCE_CRITERIA` with a warning):

- Jira wiki markup: an `h3. Acceptance Criteria` heading is reported as wiki markup. Wiki list items (`# item`)
  under a plain heading are reported as "no numbered or bulleted items".
- Gherkin (Given/When/Then).

**No criteria found:** if the ticket has a summary, it becomes the only criterion,
`AC-1: The change addresses the ticket summary: <summary>`. The AI review then checks the change against it. The
status stays `NO_ACCEPTANCE_CRITERIA`, and a warning says that the summary was used.

The end of the section is detected heuristically. These cases are reported in `warnings` (the status stays
`READY_FOR_REVIEW` if criteria were found):

- text before the first list item;
- a second `Acceptance Criteria` heading (only the first section is used);
- list items after the section end that look like further criteria (numbering that continues the criteria,
  or items after a plain paragraph). They are reported, not extracted.

Not detected: a non-list line directly after a criterion is joined to it as a wrapped line, so an untitled
remark or a section title without a blank line or colon (e.g. `*Out of scope*`) can end up inside the last
criterion.

Supported: `object_kind` = `merge_request`, `action` = `open` or `update` (GitLab's own values).
Anything else returns HTTP 422; an invalid payload returns HTTP 400 with field errors.

**No authentication yet** — do not expose this endpoint publicly. Verifying GitLab's
`X-Gitlab-Token` header will be added with the real GitLab integration.

## Java code impact analysis (Phase 2)

The response contains a `codeAnalysis` object. Its own `status` (`COMPLETED`, `PARTIAL`, `SKIPPED`, `FAILED`)
and `warnings` are independent of the Phase 1 `status` and `warnings`. A failing analysis never fails the webhook.

**Runtime flow**

```text
WebhookController
 → PullRequestIngestionService
   → GitLabClient (MR + diffs) → JiraTicketExtractor → JiraClient → AcceptanceCriteriaExtractor   (Phase 1)
   → CodeAnalysisService                                                                          (Phase 2)
       → CodeSourceProvider   Java files of the repository at the MR's source branch
       → JavaSourceParser     one JavaFileAnalysis per file
       → CodeImpactAnalyzer   DependencyGraph + changed / used / affected / test classes
 → PullRequestReviewRequest (JSON response, field codeAnalysis)
```

**Where the Java sources come from.** The `CodeSourceProvider` interface returns all Java files of a project
at a branch. The whole repository is needed, not only the changed files: dependents of a changed class are
found in files the MR does not touch. `MockCodeSourceProvider` serves a small synthetic repository from
`src/main/resources/mock-repository/project-101/` (product catalog: `ProductController`, `ProductService`,
`ProductRepository`, `InMemoryProductRepository`, `ProductReportService`, `Product`, `CategoryService` and the
test `ProductServiceTest`). It returns the same files for every branch. The Phase 1 sample MRs 42–47 change
`com.example.inventory` files that are not in the mock repository, so their analysis reports them as not available.

**Parsing.** JavaParser parses each file (Java 21 language level, syntax only) into:
package, imports, top-level classes/interfaces/enums/records (with extends / implements), fields, methods and
constructors (parameters, return type, line range), method calls and all referenced type names. The target type
of a call is taken from the declared type of the field, parameter or local variable it is called on
(`productRepository.findBySku()` → `ProductRepository`), from the type name for static calls, or the own class for
unqualified calls. A file with syntax errors is reported with its parser messages and left out.

**Dependency graph.** One node per top-level class, an edge "A uses B" when a type name used in A resolves to
repository class B: fully qualified name, explicit import, same package or wildcard import (in that order).
JDK and library types create no edges. Each edge records how B is used: `EXTENDS`, `IMPLEMENTS`, `FIELD`,
`METHOD_CALL` (with the called methods), `STATIC_IMPORT` or `REFERENCE`.

**Impact.** For the classes in the changed Java files:

| Category | Meaning |
|----------|---------|
| `changedClasses` | Classes of the changed files, with `changedMethods` (method line ranges that contain a changed diff line) |
| `dependenciesUsed` | Classes the changed classes use. Context only: a change does not affect them |
| `potentiallyAffectedClasses` | Non-test classes that directly use a changed class, with reasons and the changed methods they call |
| `potentiallyAffectedTests` | Tests (`src/test/`) that directly use a changed class or are named after it (`…Test`, `…Tests`, `…IT`, `…IntegrationTest`) |
| `dependencies` | All graph edges from or to a changed class |

Only direct dependents are reported, which keeps the result focused. A deleted class is still checked:
classes that still refer to it are reported as potentially affected.

**Sample (MR 48, changes `ProductService.applyDiscount`)**

```text
changedClasses               ProductService (changedMethods: applyDiscount)
dependenciesUsed             Product, ProductRepository
potentiallyAffectedClasses   ProductController  — has a field of type ProductService and calls
                                                  ProductService.applyDiscount(), ProductService.findProduct()
potentiallyAffectedTests     ProductServiceTest — uses ProductService and is named after it
not reported                 ProductReportService (only shares ProductRepository), InMemoryProductRepository,
                             CategoryService
```

**Limitations.** Name-based matching, no compiler symbol resolution: inherited members, overloads, generics,
`var`, chained calls, reflection and framework wiring (e.g. Spring configuration) are not resolved. Only direct
dependents are reported. Nested classes count as part of their top-level class. Every request parses the whole
repository (fine for the mock, too slow for large repositories without caching). See
[PROJECT_PROGRESS.md](PROJECT_PROGRESS.md) for the full list.

## AI review (Phase 3)

The response contains an `aiReview` object with its own `status` (`COMPLETED`, `SKIPPED`, `FAILED`) and `warnings`.
A failed review never affects the Phase 1 or Phase 2 results.

**Runtime flow**

```text
PullRequestIngestionService  (Phase 1 + 2 result, unchanged)
 → AiReviewService.review(PullRequestReviewRequest)
     1. ReviewContextBuilder  review material: MR title/description, Jira ticket + numbered criteria (AC-1, ...),
                              diffs, the Phase 2 impact (changed methods, affected classes, related tests) and
                              line-numbered sources: changed classes → related tests → affected → used classes
     2. LlmClient             OllamaLlmClient: system prompt (review/system-prompt.md) + material + JSON schema
                              (review/review-output-schema.json); the model can only answer in that structure
     3. Grounding             every quoted snippet is searched in the diff/source the model saw (EvidenceVerifier)
 → response field aiReview
```

**How criteria are checked (Phase 3C).** For each criterion the model first fills in `checks`, one row per
required behaviour (requirement, implementing code, what that code actually does, SATISFIED / NOT_SATISFIED /
UNKNOWN), and `testCoverage`, then chooses the status. Both are appended to the criterion's `explanation`. If the
model's own checks contradict its status, a warning is added; the status is not changed. The acceptance criteria to
check are placed at the end of the prompt, after the code.

**What the model is asked to do.** Assess every acceptance criterion (`IMPLEMENTED`, `PARTIALLY_IMPLEMENTED`,
`NOT_IMPLEMENTED`, `CANNOT_ASSESS`), and report findings (`MISSING_REQUIREMENT`, `BUG`, `SUSPICIOUS_IMPLEMENTATION`,
`REGRESSION_RISK`, `MISSING_TEST`, `OTHER`), each with severity, confidence, the related criterion and quoted
evidence (file, lines, snippet). A finding is `CONFIRMED` (visible in the code), `POTENTIAL` (depends on usage) or
`UNVERIFIED` (cannot be checked with the material). No findings is a valid answer.

**Grounding rules (applied in code, not left to the model).**

| Situation | Result |
|-----------|--------|
| Quote found in the named file's source | `verified: true`, line numbers corrected to the real location |
| Quote found only in the file's diff (e.g. a removed line) | `verified: true` |
| Quote not found / unknown file | `verified: false` |
| Finding without any verified evidence | downgraded to `UNVERIFIED`, confidence `LOW`, note in `warnings` |
| Criterion `IMPLEMENTED` / `PARTIALLY_IMPLEMENTED` without verified evidence | reported as `CANNOT_ASSESS` |
| Criterion not assessed by the model | added as `CANNOT_ASSESS` |
| Unknown criterion id | removed |

Grounding proves that quoted code exists; it cannot prove that the model's reasoning about it is right.

**When the review runs.** When the Phase 1/2 result has acceptance criteria or analysed Java code. Otherwise
(e.g. MR 49, README only) it is `SKIPPED`. It runs synchronously inside the webhook request.

**Sample result (MR 50, `qwen2.5-coder:7b`, recorded run with the current Phase 3C prompt).** MR 50 was built
with known gaps:
- AC-2: duplicates are checked case-sensitively;
- AC-3: the list is never sorted;
- there are no tests.

```text
AC-1 IMPLEMENTED       addCategory (lines 15-20, verified)                         correct
AC-2 NOT_IMPLEMENTED   check NOT_SATISFIED: case-insensitive check "not found"     correct
AC-3 NOT_IMPLEMENTED   check NOT_SATISFIED: alphabetical ordering "not found"      correct
F-1  UNVERIFIED MEDIUM MISSING_REQUIREMENT  no case-insensitive duplicate detection  right, but no quoted evidence
F-2  UNVERIFIED MEDIUM MISSING_REQUIREMENT  categories not listed alphabetically     right, but no quoted evidence
     (missed)          no tests for the new behaviour
```

The first version of the prompt got AC-2 wrong: it claimed the check was case-insensitive, quoting code that
really exists. The evaluation below tracks this across prompt versions.

### AI review setup

1. Install Ollama (Windows: `winget install Ollama.Ollama`; macOS/Linux: see ollama.com).
2. Download the model once: `ollama pull qwen2.5-coder:7b` (about 4.7 GB).
3. Make sure Ollama runs (it starts with the desktop app, or `ollama serve`); it listens on `http://localhost:11434`.
4. Start PR Sentinel and post a webhook, e.g. MR 50. On a laptop a review takes about 2–5 minutes.

No API key is needed. To run without a model, set `pr-sentinel.review.provider: disabled` in
`config/application-local.yml` (see [Configuration](#configuration)).

### AI review evaluation (test code only)

`src/test/java/com/prsentinel/evaluation/` compares a finished `aiReview` with hand-written expectations for
MR 48 and MR 50 (`ReviewExpectations`): accepted criterion statuses, expected findings, known false positives and
evidence verification. Findings are matched by keywords at word starts in their title and description; a match with
another category is reported as *wrong category*, separately from *missed*. No model judges the review, and the
production review is not changed.

```powershell
# recorded real qwen2.5-coder:7b reviews (src/test/resources/evaluation/), part of every build
.\mvnw.cmd test "-Dtest=RecordedReviewEvaluationTest"
# live: runs the real review of MR 48 and MR 50 against local Ollama (skipped unless enabled; ~4 minutes)
.\mvnw.cmd test "-Dtest=LiveReviewEvaluationTest" "-Dpr-sentinel.evaluation.live=true"
```

Optional: `-Dpr-sentinel.evaluation.model=...` and `-Dpr-sentinel.evaluation.ollama-url=...`. The reports are
printed to the console. A review that fails the evaluation is reported but does not fail the build.

Results with `qwen2.5-coder:7b` (full table in [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md#evaluation-results-qwen25-coder7b)):

| Prompt | MR 48 | MR 50 |
|--------|-------|-------|
| Initial | 3/3 criteria correct, 1 false positive | 2/3 correct (AC-2 wrong) |
| Phase 3A | 3/3 | 2/3 (AC-2 wrong) |
| Phase 3C (current) | 3/3 | **3/3** |

The findings are still incomplete with every prompt version, so every recorded run is reported as `FAIL`.
For example, the rounding test gap in MR 48 was never found.

## MCP tools (Phase 4A)

PR Sentinel is also an [MCP](https://modelcontextprotocol.io) server, so MCP clients (IDE assistants, the MCP
Inspector, your own client) can use its capabilities as tools. It runs inside the same application on the same
port, at `http://localhost:8080/mcp` (Streamable HTTP transport, official MCP Java SDK). No extra setup, credentials
or model are needed; the tools use the configured (mock) GitLab, Jira and source providers.

| Tool | Arguments | Returns | Reuses |
|------|-----------|---------|--------|
| `get_pr_details` | `projectId` (integer), `mergeRequestIid` (integer) | merge request metadata and changed files with diffs | `GitLabClient` |
| `get_jira_ticket` | `key` (string) | ticket plus extracted acceptance criteria (first = AC-1) and extraction issues | `JiraClient`, `AcceptanceCriteriaExtractor` |
| `analyze_code_impact` | `projectId`, `mergeRequestIid` | the Phase 2 `CodeImpactReport` | `GitLabClient`, `CodeAnalysisService` |

All three are read-only (`readOnlyHint: true`) and return JSON as text and structured content. Unknown merge
requests or tickets and invalid arguments are returned as tool errors (`isError: true`). The AI review is not
exposed as a tool. Try it with the mock data: project `101`, merge requests `48` and `50`, tickets `DEMO-1004` and
`DEMO-1005`.

**MCP Inspector** (needs Node.js): `npx @modelcontextprotocol/inspector`, choose transport *Streamable HTTP*, URL
`http://localhost:8080/mcp`, then *Connect* → *Tools* → *List Tools*.

**MCP client configuration** (clients that support Streamable HTTP servers):

```json
{ "mcpServers": { "pr-sentinel": { "type": "http", "url": "http://localhost:8080/mcp" } } }
```

**Plain curl** (bash): initialize, confirm, then list and call tools with the returned session id.

```bash
H=(-H "Content-Type: application/json" -H "Accept: application/json, text/event-stream")
SID=$(curl -s -D - -o /dev/null "${H[@]}" http://localhost:8080/mcp \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}' \
  | grep -i '^mcp-session-id' | tr -d '\r' | cut -d' ' -f2)
curl -s "${H[@]}" -H "Mcp-Session-Id: $SID" http://localhost:8080/mcp -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'
curl -s "${H[@]}" -H "Mcp-Session-Id: $SID" http://localhost:8080/mcp -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'
curl -s "${H[@]}" -H "Mcp-Session-Id: $SID" http://localhost:8080/mcp \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"analyze_code_impact","arguments":{"projectId":101,"mergeRequestIid":48}}}'
```

**Claude Desktop (Windows).** The Claude Desktop config file starts MCP servers as local commands (stdio), and
Custom Connectors are reached from Anthropic's cloud, so neither can use `http://localhost` directly. The
third-party npm package [`mcp-remote`](https://www.npmjs.com/package/mcp-remote) bridges stdio to the HTTP
endpoint, and needs Node.js. Open **Settings → Developer → Edit Config** in Claude Desktop and add this (keep any
existing servers):

```json
{ "mcpServers": { "pr-sentinel": { "command": "cmd", "args": ["/c", "npx", "-y", "mcp-remote", "http://localhost:8089/mcp"] } } }
```

Start PR Sentinel on the port used in the URL (here `--server.port=8089`), then fully quit and restart Claude
Desktop. The three tools appear under **+ → Connectors → pr-sentinel**. Step-by-step instructions are in
[docs/DEMO_GUIDE.md](docs/DEMO_GUIDE.md#4c-claude-desktop).

Automated test: `McpToolsIntegrationTest` starts the application on a random port and uses the SDK's MCP client
for tool discovery and calls (`.\mvnw.cmd test "-Dtest=McpToolsIntegrationTest"`).

Limitations: no authentication on `/mcp` (like the webhook, intended for local use until webhook/endpoint security
is added); the endpoint is always enabled; tools return the full merge request diff, which can be large for real
merge requests.

## Real GitLab merge requests (Phase 5A)

By default everything runs on mock data. Two settings switch merge requests and Java sources to a real GitLab
instance. Jira is configured separately (see [Phase 5B](#real-jira-issues-phase-5b)), and the analysis, review and MCP
tools are unchanged. Set them in
`config/application-local.yml` (see [Configuration](#configuration)):

| Property | Value | Effect |
|----------|-------|--------|
| `pr-sentinel.gitlab.client` | `rest` | Merge request metadata and diffs from the GitLab REST API (`GitLabRestClient`) |
| `pr-sentinel.code-source.provider` | `gitlab` | Java sources from the GitLab repository API (`GitLabCodeSourceProvider`) |
| `pr-sentinel.gitlab.base-url` | e.g. `https://gitlab.example.com` | Your GitLab instance, without `/api/v4` (**required**) |
| `pr-sentinel.gitlab.token` | access token, scope **`read_api`** | Optional. Without it only public projects are visible. Needs at least Reporter access to the project |
| `pr-sentinel.gitlab.timeout-seconds` / `max-source-files` | `30` / `500` | Per-request timeout; maximum number of Java files loaded |

**What is called (read-only `GET` requests only):**

```text
GET /api/v4/projects/:id/merge_requests/:iid                      metadata + head commit SHA
GET /api/v4/projects/:id/merge_requests/:iid/diffs (all pages)    changed files with unified diffs
GET /api/v4/projects/:id/repository/tree?ref=<sha>&recursive=true file list at the head commit (all pages)
GET /api/v4/projects/:id/repository/files/:path/raw?ref=<sha>     each .java file
```

The analysis and the AI review read the sources at the merge request's **exact head commit**, which is returned
as `pullRequest.headSha`. The files are cached per commit, so the review reuses what the analysis loaded.

**Token safety.** The token is read only from configuration (`pr-sentinel.gitlab.token`, kept in the git-ignored
`config/application-local.yml`) and sent only in the
`PRIVATE-TOKEN` header. It is never put in URLs, logs, error messages or API responses. A warning is logged if the
base URL uses plain `http` to a host other than localhost.

**Errors**

| Situation | Webhook response |
|-----------|------------------|
| Merge request does not exist, or the project is not visible to the token (GitLab answers 404) | HTTP 404 |
| Token invalid or expired (401), or missing scope or role (403) | HTTP 502, `reason: UNAUTHORIZED` / `FORBIDDEN` |
| GitLab rate limit (429) | HTTP 503 with GitLab's `Retry-After` header, `reason: RATE_LIMITED` |
| GitLab 5xx, connection failure or timeout | HTTP 502, `reason: UNAVAILABLE` / `UNREACHABLE` |
| Source loading fails or the repository has more than `max-source-files` Java files | HTTP 200; `codeAnalysis.status = FAILED` with the reason in its `warnings` |
| `pr-sentinel.gitlab.base-url` missing | The application does not start, with a message naming `pr-sentinel.gitlab.base-url` |

There are no automatic retries. The MCP tools return the same errors as tool errors.

**Trying it with a real merge request (Windows PowerShell).** Use a project you are allowed to read, for example
a public project on gitlab.com, which needs no token. The project id is shown on the project's main page.

1. Create your local settings once: `Copy-Item config\application-local.example.yml config\application-local.yml`.
   The template already selects `rest` and `gitlab` with `https://gitlab.com`. Change `base-url` for another
   instance, and paste a token into `token` only for private projects. For a quick first test, uncomment
   `review.provider: disabled` to skip the AI review.
2. Build and start with the `local` profile:

```powershell
.\mvnw.cmd clean package -DskipTests
java -jar target\pr-sentinel-0.0.1-SNAPSHOT.jar --spring.profiles.active=local --server.port=8089
```

The log line `GitLab API at https://gitlab.com (access token configured)` (or `without an access token`) shows
that the real client is active. The token itself is never logged.

In a second window, send a webhook for the merge request. Only `project.id` and `object_attributes.iid` matter;
the rest is required by the payload format but not used:

```powershell
$body = @{ object_kind = "merge_request"; project = @{ id = 12345678; name = "my-project" }
           object_attributes = @{ iid = 1; title = "x"; source_branch = "x"; target_branch = "main"; action = "open" } } |
        ConvertTo-Json -Depth 5
$r = Invoke-RestMethod -Method Post -Uri http://localhost:8089/api/v1/webhooks/gitlab -ContentType "application/json" -Body $body -TimeoutSec 900
$r.pullRequest; $r.diffSummary; $r.codeAnalysis.status; $r.codeAnalysis.changedClasses; $r.codeAnalysis.potentiallyAffectedClasses
```

What to expect:
- With the mock Jira, a real merge request usually gives status `NO_JIRA_TICKET_LINKED` or
  `JIRA_TICKET_NOT_FOUND`, because the mock only knows the `DEMO-*` tickets. The code impact analysis still runs.
  Use the real Jira client ([Phase 5B](#real-jira-issues-phase-5b)) for real tickets.
- The AI review (if enabled) runs whenever Java code was analysed.
- The MCP tools `get_pr_details` and `analyze_code_impact` use the real GitLab too.
- Back to mock data: start without the `local` profile, or set `client: mock` and `provider: mock` in your local file.

**Limitations.**
- Needs the `/diffs` endpoint of current GitLab versions; the older `/changes` endpoint is not used.
- Diffs that GitLab marks as too large or collapsed arrive empty, which shows as no changed methods.
- Renamed files are reported as modified, with both paths.
- Loading the sources costs one request per Java file. Repositories above `max-source-files` are refused, which is
  not suitable for large repositories (no archive download or local clone).
- No retries or back-off on rate limits.
- No webhook authentication yet (`X-Gitlab-Token`), so do not expose the endpoint to GitLab on a public network.
- Tests: `GitLabRestClientTest` and `GitLabCodeSourceProviderTest` (mocked HTTP responses), and
  `GitLabRestIntegrationTest` (the whole webhook against a fake GitLab REST API on localhost). None of them
  contacts a real GitLab.

## Real Jira issues (Phase 5B)

By default Jira is mocked (`DEMO-1001` … `DEMO-1005`). `pr-sentinel.jira.client: rest` switches to **Jira Cloud**
(REST API v3), independently of GitLab. The workflow is unchanged:

```text
merge request → Jira key (branch, title, description) → JiraRestClient → acceptance criteria → code analysis → AI review
```

**What is called (read-only):**
`GET /rest/api/3/issue/{key}?fields=summary,description,status,issuetype`, one request per webhook, plus the
optional acceptance criteria field below.

**Description format.** Jira Cloud returns rich text in **Atlassian Document Format (ADF)**, a JSON tree.
`JiraRestClient` converts it to the plain text that the existing `AcceptanceCriteriaExtractor` already reads.
Headings become `## Heading`, numbered and bulleted lists become `1.` and `-` lines, and nested lists are
indented. A ticket like this works without any changes:

```text
### Acceptance Criteria            (a Jira heading, or a paragraph "Acceptance Criteria:")
1. Discounts above 50 percent are rejected.
2. Negative discounts are rejected.
   - Including -0.01.              (nested item: stays part of criterion 2)
```

If your project keeps acceptance criteria in a **custom field**, set `acceptance-criteria-field` to its id
(e.g. `customfield_10035`). The field is then fetched too and appended to the description as an "Acceptance
Criteria" section.

**Configuration** (in `config/application-local.yml`; real values are added later):

| Property | Default | Meaning |
|----------|---------|---------|
| `pr-sentinel.jira.client` | `mock` | `rest` = Jira Cloud REST API v3 |
| `pr-sentinel.jira.base-url` | *(empty)* | Your site, e.g. `https://your-site.atlassian.net` (**required** for `rest`; startup fails without it) |
| `pr-sentinel.jira.email` | *(empty)* | Atlassian account email |
| `pr-sentinel.jira.api-token` | *(empty)* | Atlassian API token for that account (created at id.atlassian.com → Security → API tokens) |
| `pr-sentinel.jira.timeout-seconds` | `30` | Timeout of each Jira request |
| `pr-sentinel.jira.acceptance-criteria-field` | *(empty)* | Optional custom field id with the acceptance criteria |
| `pr-sentinel.jira.project-keys` | *(empty)* | Recommended with real Jira: your project keys (e.g. `ABC,XYZ`) |

**Authentication and permissions.** HTTP Basic with *email + API token*, the method Jira Cloud uses for scripts.
The account needs the **Browse projects** permission for the projects whose issues are linked. Without
credentials, only issues visible to anonymous users can be read. As with GitLab, the credentials:
- are sent only in the `Authorization` header;
- are never logged or returned;
- belong only in the git-ignored local file.

**Errors**

| Situation | Webhook response |
|-----------|------------------|
| Issue does not exist, or the account cannot see it (Jira answers 404 for both) | HTTP 200, status `JIRA_TICKET_NOT_FOUND` (as with the mock) |
| Wrong email or token (401) / missing permission (403) | HTTP 502, `title: Jira request failed`, `reason: UNAUTHORIZED` / `FORBIDDEN` |
| Rate limit (429) | HTTP 503 with Jira's `Retry-After` header |
| Jira 5xx, connection failure or timeout | HTTP 502, `reason: UNAVAILABLE` / `UNREACHABLE` |
| Response that cannot be read | HTTP 502, `reason: ERROR` |

The MCP tool `get_jira_ticket` uses the configured client too, and returns these failures as tool errors.

**Limitations.**
- Jira Cloud only: REST API v3 with email and API token. Jira Data Center or Server, personal access tokens and
  OAuth are not supported.
- Not yet tested against a real Jira site; the tests use mocked HTTP responses and a fake Jira on localhost.
- ADF formatting (bold, links, colours) is dropped, and only the text is kept. Tables become `a | b` lines.
  Images and attachments are ignored.
- Acceptance criteria must still follow the [documented format](#acceptance-criteria-format): a heading followed by
  list items. Gherkin and plain-paragraph criteria are reported as before.
- No retries; a Jira failure fails the webhook (502/503), like a GitLab failure.
- Tests: `JiraRestClientTest` (mocked HTTP: success with ADF, custom field, not found, 401, 5xx, timeout,
  invalid response, client selection) and `JiraRestIntegrationTest` (the whole webhook with a fake Jira).

## Configuration

Configuration lives in Spring Boot property files. No environment variables are needed.

| File | In Git | Purpose |
|------|--------|---------|
| `src/main/resources/application.yml` | yes | Main configuration with safe defaults: mock GitLab, mock Jira, mock sources, local Ollama, port 8080 |
| `config/application-local.example.yml` | yes | Template for your local settings, with placeholders and no credentials |
| `config/application-local.yml` | **no** (git-ignored) | Your local overrides, e.g. real GitLab and token, Ollama model, port. Used only with the `local` profile |

**How they work together.** With the `local` profile active, Spring Boot first reads `application.yml`, then
`config/application-local.yml`. A property in the local file replaces the same property from `application.yml`;
everything else keeps its default. Without the profile, the local file is ignored.

The local file sits in `config/` in the project folder, not in `src/main/resources`, so it is never packaged
into the jar. Spring Boot reads `./config/` relative to the **working directory**, so start the application from
the project folder (IntelliJ and Maven do this by default).

**1. Create your local file** (once):

```powershell
Copy-Item config\application-local.example.yml config\application-local.yml
```

Then edit it: uncomment or change only what you need.

**2. Activate the `local` profile**

| How you start | What to do |
|---------------|------------|
| IntelliJ IDEA | Run → Edit Configurations → `PrSentinelApplication`. In a Spring Boot configuration, set **Active profiles** to `local`. In a plain Application configuration, add `--spring.profiles.active=local` to **Program arguments**. The working directory must be the project folder (the default) |
| Maven | `.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"` |
| Jar | `java -jar target\pr-sentinel-0.0.1-SNAPSHOT.jar --spring.profiles.active=local` |

**Mock or real GitLab**

```yaml
# config/application-local.yml - real GitLab
pr-sentinel:
  gitlab:
    client: rest                    # mock = built-in sample data
    base-url: https://gitlab.com    # required for rest
    token: ""                       # read_api token; empty = public projects only
  code-source:
    provider: gitlab                # mock = sample repository
```

For mock mode, start without the `local` profile, or set `client: mock` and `provider: mock`. Real GitLab needs
`client: rest`, `provider: gitlab` and `base-url`. The token is required only for private projects.

**GitLab token safety**
- Put tokens (GitLab token, Jira API token) only in `config/application-local.yml`. It is git-ignored; check with
  `git check-ignore config/application-local.yml`.
- Never put it in `application.yml` or the `.example` file.
- Use a token with only the `read_api` scope and an expiry date.
- PR Sentinel never logs the token or returns it in responses.

**Ollama and the AI review**

```yaml
# config/application-local.yml
pr-sentinel:
  review:
    provider: ollama                # disabled = no AI review (aiReview.status SKIPPED)
    ollama:
      base-url: http://localhost:11434
      model: qwen2.5-coder:7b       # must be pulled first: ollama pull <model>
      timeout-seconds: 600
```

**All properties** (defaults from `application.yml`)

| Property | Default | Meaning |
|----------|---------|---------|
| `server.port` | `8080` | HTTP port |
| `pr-sentinel.display-name` | `PR Sentinel` | Name returned by `/api/v1/health` |
| `pr-sentinel.gitlab.client` | `mock` | `GitLabClient` implementation: `mock` or `rest` (real GitLab, see [Phase 5A](#real-gitlab-merge-requests-phase-5a)). Any other value starts no GitLab client and the application refuses to start |
| `pr-sentinel.gitlab.base-url` | *(empty)* | GitLab instance without `/api/v4`; required for `rest` / `gitlab` (startup fails without it) |
| `pr-sentinel.gitlab.token` | *(empty)* | Access token with `read_api` scope; empty = public projects only. Only in `config/application-local.yml` |
| `pr-sentinel.gitlab.timeout-seconds` | `30` | Timeout of each GitLab request |
| `pr-sentinel.gitlab.max-source-files` | `500` | Maximum Java files loaded by the `gitlab` code source provider |
| `pr-sentinel.jira.client` | `mock` | `JiraClient` implementation: `mock` or `rest` (Jira Cloud, see [Phase 5B](#real-jira-issues-phase-5b)); same rules |
| `pr-sentinel.jira.base-url` / `email` / `api-token` | *(empty)* | Jira Cloud site and credentials for `rest`; the credentials go only in `config/application-local.yml` |
| `pr-sentinel.jira.timeout-seconds` | `30` | Timeout of each Jira request |
| `pr-sentinel.jira.acceptance-criteria-field` | *(empty)* | Optional custom field id with acceptance criteria |
| `pr-sentinel.jira.project-keys` | *(empty)* | Jira projects whose keys are recognised, comma-separated (e.g. `DEMO`). Empty = any key-shaped text except well-known technical terms. Setting it is recommended |
| `pr-sentinel.code-source.provider` | `mock` | `CodeSourceProvider` implementation for the code impact analysis: `mock` or `gitlab` (same rules as the clients) |
| `pr-sentinel.review.provider` | `ollama` | Language model for the AI review: `ollama`, or `disabled` (review `SKIPPED`) |
| `pr-sentinel.review.ollama.base-url` | `http://localhost:11434` | Ollama server |
| `pr-sentinel.review.ollama.model` | `qwen2.5-coder:7b` | Ollama model (must be pulled first) |
| `pr-sentinel.review.ollama.timeout-seconds` | `600` | Maximum time for one review |
| `pr-sentinel.review.ollama.context-window` | `16384` | Context window requested from Ollama (tokens); holds the prompt and the answer together |
| `pr-sentinel.review.ollama.max-output-tokens` | `3072` | Maximum length of the model's answer. A longer answer is cut off and the review fails with a clear message, instead of running until the timeout |
| `pr-sentinel.review.max-source-chars` / `max-diff-chars` | `40000` / `30000` | Size limits of the review material; omitted files are listed in `aiReview.limitations` |
| `pr-sentinel.review.source-excerpts` | `true` | Show source files as excerpts: declarations, the changed methods, their callers and the methods they call, with real line numbers. Other method bodies, comments and imports are left out. `false` = whole files |

For a one-off change you can also pass any property as a command-line argument, e.g. `--server.port=8089`.

Tests pin every property they depend on (`@SpringBootTest(properties = ...)`), and they never activate the
`local` profile. Your local file therefore cannot change test results, and no test needs GitLab, Ollama or
environment variables. `ConfigurationProfilesTest` checks the defaults of `application.yml` and the `local`
profile, using the example file.

## Project structure

```text
src/main/java/com/prsentinel/
├── PrSentinelApplication.java
├── controller/          # HTTP only: HealthController, WebhookController
├── mcp/                 # MCP server: McpServerConfig (transport at /mcp), PrSentinelMcpTools (3 read-only tools)
├── service/             # PullRequestIngestionService (workflow), JiraTicketExtractor,
│   │                    # AcceptanceCriteriaExtractor, DiffLineCounter
│   ├── codeanalysis/    # CodeAnalysisService, JavaSourceParser, DependencyGraph, CodeImpactAnalyzer
│   └── review/          # AiReviewService, ReviewContextBuilder, EvidenceVerifier,
│                        # CriterionReferenceValidator, LlmReviewOutput (model answer)
├── client/
│   ├── gitlab/          # GitLabClient interface + MockGitLabClient, GitLabRestClient (real, read-only),
│   │                    # GitLabApi (shared HTTP, token, errors) + GitLabApiException
│   ├── jira/            # JiraClient interface + MockJiraClient, JiraRestClient (Jira Cloud, read-only),
│   │                    # AdfText (ADF → text) + JiraApiException
│   ├── source/          # CodeSourceProvider interface + MockCodeSourceProvider, GitLabCodeSourceProvider
│   ├── llm/             # LlmClient interface + OllamaLlmClient
│   └── embedding/       # EmbeddingClient interface + OllamaEmbeddingClient (RAG, in progress)
├── dto/
│   ├── webhook/         # incoming GitLab webhook payload
│   ├── pullrequest/     # merge request data returned by GitLabClient
│   ├── jira/            # Jira ticket returned by JiraClient
│   ├── source/          # SourceFile returned by CodeSourceProvider
│   ├── codeanalysis/    # parse results and CodeImpactReport (part of the API response)
│   ├── llm/             # LlmRequest / LlmResponse
│   └── review/          # API response: PullRequestReviewRequest, AiReview
├── model/               # internal values (JiraKeyMatch, JiraKeySource)
└── exception/           # GlobalExceptionHandler (+ JsonPropertyPaths) and application exceptions
src/main/resources/mock-repository/   # synthetic Java repository served by MockCodeSourceProvider
src/main/resources/review/            # AI review system prompt and output JSON schema
src/test/java/com/prsentinel/evaluation/  # review quality evaluation (test code only)
src/test/resources/evaluation/            # recorded real model reviews used by the evaluation
samples/                 # example webhook payloads for manual testing
config/                  # application-local.example.yml (template); your application-local.yml (git-ignored)
docs/                    # ARCHITECTURE.md, DEMO_GUIDE.md
```

## Tests

```powershell
.\mvnw.cmd clean verify
```

There are 209 tests in 34 test classes. Three are skipped by default: the opt-in live evaluation and the live
embedding test, both against Ollama.
None of them needs network access, Ollama or environment variables.
