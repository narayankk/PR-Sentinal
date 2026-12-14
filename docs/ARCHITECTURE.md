# PR Sentinel — Architecture

This document explains how PR Sentinel is built: its components, how data flows through them, how the AI
review works and how the MCP server exposes the same capabilities to AI assistants. It describes what is
implemented today; planned work is listed at the end and marked as such.

## 1. What the system does

When a GitLab merge request (MR) is opened or updated, PR Sentinel:

1. fetches the MR and its diff,
2. finds the linked Jira ticket and extracts its acceptance criteria,
3. analyses which Java classes the change touches and which other classes and tests depend on them,
4. asks a local language model whether each acceptance criterion is implemented, and checks the model's quoted
   evidence against the real code,
5. returns everything as one JSON response.

The same read-only capabilities (MR details, Jira ticket, code impact) are also offered as **MCP tools**, so an
AI assistant such as Claude Desktop can call them.

By default GitLab, Jira and the repository are **mocked** with synthetic data. GitLab (Phase 5A) and Jira Cloud
(Phase 5B) can be switched to real instances, read-only. The language model runs **locally** in
Ollama. No credentials, cloud services or paid APIs are used.

## 2. High-level view

```text
                      ┌──────────────────────────── PR Sentinel (one Spring Boot application) ───────────────────────────┐
 GitLab webhook  ───► │ WebhookController ──► PullRequestIngestionService                                                │
 (POST JSON)          │                         │  Phase 1: GitLabClient → JiraTicketExtractor → JiraClient              │
                      │                         │           → AcceptanceCriteriaExtractor                                │
                      │                         │  Phase 2: CodeAnalysisService (CodeSourceProvider, JavaParser)          │
                      │                         │  Phase 3: AiReviewService (ReviewContextBuilder → LlmClient ──────────┼──► Ollama
                      │                         │           → EvidenceVerifier → CriterionReferenceValidator)            │   (localhost:11434)
                      │                         ▼                                                                         │
 JSON response   ◄─── │                  PullRequestReviewRequest                                                        │
                      │                                                                                                   │
 MCP client      ───► │ /mcp (MCP Java SDK servlet) ──► PrSentinelMcpTools ──► GitLabClient, JiraClient,                 │
 (Claude Desktop      │                                                        AcceptanceCriteriaExtractor,              │
  via mcp-remote)     │                                                        CodeAnalysisService                       │
                      └───────────────────────────────────────────────────────────────────────────────────────────────────┘
```

It is a **modular monolith**: one deployable jar, organised by package. Every external system sits behind an
interface, so a real implementation can later replace a mock without changing the workflow.

## 3. Components

| Layer | Class(es) | Responsibility |
|-------|-----------|----------------|
| HTTP | `HealthController` | `GET /api/v1/health` |
| HTTP | `WebhookController` | `POST /api/v1/webhooks/gitlab`: validates the payload (Bean Validation), accepts `merge_request` events with action `open` / `update` |
| Errors | `GlobalExceptionHandler`, `JsonPropertyPaths` | RFC 9457 `application/problem+json` errors (400 invalid, 404 MR not found, 422 unsupported event), field errors named as in the JSON |
| Workflow | `PullRequestIngestionService` | Orchestrates phases 1–3 and builds the response `PullRequestReviewRequest` |
| Phase 1 | `GitLabClient` / `MockGitLabClient` | MR metadata and per-file unified diffs (mock MRs 42–50 in project 101) |
| Phase 1 | `JiraTicketExtractor` | Finds the Jira key: source branch → title → description; first wins, others become warnings; optional project-key allow-list and a deny-list of technical look-alikes (`UTF-8`, `SHA-256`, …) |
| Phase 1 | `JiraClient` / `MockJiraClient` | Jira tickets `DEMO-1001` … `DEMO-1005` |
| Phase 1 | `AcceptanceCriteriaExtractor` | Rule-based parsing of the "Acceptance Criteria" section into a list; reports what it could not parse |
| Phase 1 | `DiffLineCounter` | Added/removed line counts from hunk headers |
| Phase 2 | `CodeSourceProvider` / `MockCodeSourceProvider` | All Java files of the repository at a branch (synthetic catalog repository in `src/main/resources/mock-repository/`) |
| Phase 2 | `JavaSourceParser` | JavaParser (Java 21): classes, fields, methods with line ranges, method calls, referenced types |
| Phase 2 | `DependencyGraph` | Class-level "A uses B" edges by name resolution (FQN → import → same package → wildcard) |
| Phase 2 | `CodeImpactAnalyzer`, `ChangedLines` | Changed classes and methods, dependencies used, potentially affected classes and tests |
| Phase 2 | `CodeAnalysisService` | Runs the above and returns a `CodeImpactReport` with its own status and warnings |
| Phase 3 | `AiReviewService` | Runs the review and grounds the answer; never fails the webhook |
| Phase 3 | `ReviewContextBuilder` | Builds the review material (the "prompt") within size limits |
| Phase 3 | `LlmClient` / `OllamaLlmClient` | Calls Ollama's `/api/chat` with a JSON schema (structured output), temperature 0 |
| Phase 3 | `EvidenceVerifier` | Checks that quoted snippets really exist in the diff or source; corrects line numbers |
| Phase 3 | `CriterionReferenceValidator` | Checks criterion ids used by the model (unknown, duplicated, unknown references in findings) |
| Phase 4A | `McpServerConfig` | MCP server (official MCP Java SDK 2.2.0), Streamable HTTP transport registered as a servlet at `/mcp` |
| Phase 4A | `PrSentinelMcpTools` | Three read-only tools that delegate to the existing clients and services |
| Phase 5A | `GitLabRestClient` | Real `GitLabClient`: MR metadata and diffs from the GitLab REST API (read-only) |
| Phase 5A | `GitLabCodeSourceProvider` | Real `CodeSourceProvider`: `.java` files from the GitLab repository API at the MR's head commit, cached per commit |
| Phase 5B | `JiraRestClient`, `AdfText`, `JiraApiException` | Real `JiraClient` for Jira Cloud (REST API v3, read-only); converts Atlassian Document Format descriptions to plain text for the existing criteria extractor; safe errors (502 / 503 + `Retry-After`) |
| Phase 5A | `GitLabApi`, `GitLabApiException` | Shared HTTP helper (token header, URL encoding, pagination, timeouts) and safe error translation (502 / 503 + `Retry-After`) |

Implementations are selected by configuration (`@ConditionalOnProperty`):
- `pr-sentinel.gitlab.client`: `mock` or `rest`;
- `pr-sentinel.code-source.provider`: `mock` or `gitlab`;
- `pr-sentinel.jira.client`: `mock` or `rest` (Jira Cloud);
- `pr-sentinel.review.provider`: `ollama` or `disabled`.

With the real GitLab implementations, the sources are read at the merge request's head commit
(`pullRequest.headSha`), so the analysis and the review see the same code. See the README section "Real GitLab
merge requests".

## 4. Data flow of one webhook

```text
POST /api/v1/webhooks/gitlab  {"object_kind":"merge_request","project":{"id":101,...},"object_attributes":{"iid":48,...}}
 │
 ├─ 1. Validate payload, check event + action ............................ 400 / 422 on failure
 ├─ 2. GitLabClient.findMergeRequest(101, 48) ............................ 404 if unknown
 ├─ 3. JiraTicketExtractor → key DEMO-1004 (from branch feature/DEMO-1004-discount-limit)
 ├─ 4. JiraClient.findTicket → AcceptanceCriteriaExtractor → AC-1, AC-2, AC-3
 │       └─ ingestion status: READY_FOR_REVIEW | NO_JIRA_TICKET_LINKED | JIRA_TICKET_NOT_FOUND | NO_ACCEPTANCE_CRITERIA
 ├─ 5. CodeAnalysisService.analyze(mr) → codeAnalysis  (COMPLETED | PARTIAL | SKIPPED | FAILED)
 ├─ 6. AiReviewService.review(result) → aiReview       (COMPLETED | SKIPPED | FAILED)
 └─ 7. HTTP 200 with PullRequestReviewRequest
```

Key design rule: **each phase has its own status and warnings, and a later phase can never fail an earlier
one.** A broken Java file gives `codeAnalysis.status = PARTIAL`; Ollama not running gives
`aiReview.status = FAILED`. In both cases the webhook still returns HTTP 200 with the Phase 1 data.

The webhook only *identifies* the MR. The MR data itself is always fetched through `GitLabClient`, so GitLab
stays the source of truth.

The whole flow is **synchronous**: the HTTP request waits for the model (a few minutes on a laptop).

## 5. Code impact analysis (Phase 2)

1. `CodeSourceProvider` returns **all** Java files of the repository, not only the changed ones, because
   the classes that depend on a change usually live in files the MR does not touch.
2. `JavaSourceParser` parses each file into a `JavaFileAnalysis`. A file with syntax errors is reported and
   skipped.
3. `DependencyGraph` builds one node per top-level class and an edge for each use, with its kind (`EXTENDS`,
   `IMPLEMENTS`, `FIELD`, `METHOD_CALL`, `STATIC_IMPORT`, `REFERENCE`).
4. `CodeImpactAnalyzer` maps changed diff lines onto method line ranges (so it knows *which methods* changed),
   then reports:
   - `changedClasses` (with `changedMethods`),
   - `dependenciesUsed` (context only),
   - `potentiallyAffectedClasses` (direct dependents, and whether they call a changed method),
   - `potentiallyAffectedTests` (tests that use the class or are named after it).

The analysis matches by name and does no compiler symbol resolution. Inheritance, overloads, `var` and chained
calls are therefore not resolved, and only direct dependents are reported.

## 6. AI review pipeline (Phase 3)

```text
PullRequestReviewRequest (Phase 1 + 2)
 │
 ├─ skip? no LLM configured, or neither criteria nor analysed code ──► aiReview SKIPPED
 │
 ├─ ReviewContextBuilder (deterministic, no model)
 │    MR title/description → Jira ticket → Phase 2 impact summary → diffs → line-numbered sources
 │    (changed classes → related tests → affected classes → used classes, until 40 000 chars)
 │    → acceptance criteria LAST, numbered AC-1, AC-2, ...
 │
 ├─ OllamaLlmClient   system prompt (review/system-prompt.md)
 │                    + material
 │                    + JSON schema (review/review-output-schema.json) as Ollama's "format"
 │                    temperature 0, context window 16 384 tokens, timeout 600 s
 │
 ├─ Parse JSON → LlmReviewOutput
 │
 └─ Grounding in Java (the model is not trusted blindly)
      1. EvidenceVerifier: every quoted snippet is searched (whitespace-insensitive) in the file's source,
         then in its diff → verified true/false, line numbers corrected
      2. CriterionReferenceValidator: unknown criterion ids removed, duplicates → first wins, all with warnings
      3. One assessment per ticket criterion:
           missing                                → CANNOT_ASSESS
           IMPLEMENTED/PARTIAL without verified quote → CANNOT_ASSESS
      4. Model's own checks contradict its status → warning only (status kept)
      5. Findings without any verified evidence → kind UNVERIFIED, confidence LOW
      6. Findings sorted by kind and severity, numbered F-1, F-2, ...
 │
 └─► aiReview { status, summary, model, durationMs, acceptanceCriteria[], findings[], limitations[], warnings[] }
```

**Why this design**

- **Structured output:** the model can only answer in the schema's shape, so even a small 7B model gives
  parseable JSON.
- **Step-by-step reasoning per criterion (Phase 3C):** before choosing a status, the model fills in `checks`
  (requirement, implementing code, what that code actually does, SATISFIED / NOT_SATISFIED / UNKNOWN) and
  `testCoverage`. These checks are kept in the criterion's `explanation`, so a reviewer can see the reasoning.
- **Grounding in code:** every adjustment the code makes is written to `warnings`, so nothing changes silently.
  Grounding proves that the quoted code *exists*. It cannot prove that the model's reasoning about it is
  right.
- **Prompt and schema as resources:** changing the prompt needs no Java change.

**Failure handling:** model errors, timeouts, invalid JSON and unexpected exceptions all give
`aiReview.status = FAILED` with a message. The rest of the response is unaffected.

## 7. Review evaluation (test code only)

`src/test/java/com/prsentinel/evaluation/` measures review quality without using a model as a judge:

- `ReviewExpectations` holds hand-written ground truth for MR 48 and MR 50: accepted statuses per criterion,
  expected findings (keywords plus accepted categories) and known false positives.
- `ReviewEvaluator` compares an `AiReview` with the ground truth. It reports incorrect criteria and detected,
  wrong-category and missed findings, false positives and verified evidence, giving PASS or FAIL.
- `RecordedReviewEvaluationTest` replays eight saved real reviews (four prompt versions × two MRs) in every
  build.
- `LiveReviewEvaluationTest` runs the real review against local Ollama. It is opt-in with
  `-Dpr-sentinel.evaluation.live=true`.

This is how the prompt changes in Phases 3A and 3C were compared. Results are in
[PROJECT_PROGRESS.md](../PROJECT_PROGRESS.md#evaluation-results-qwen25-coder7b).

## 8. MCP integration (Phase 4A)

[MCP](https://modelcontextprotocol.io) (Model Context Protocol) is a standard way for AI assistants to discover
and call tools.

```text
Claude Desktop ──stdio──► mcp-remote (Node.js, npx) ──HTTP──► http://localhost:<port>/mcp
                                                              HttpServletStreamableServerTransportProvider
                                                              → McpSyncServer → PrSentinelMcpTools
```

- **Server:** `McpServerConfig` creates the SDK's Streamable HTTP transport (a servlet), registers it at `/mcp`
  in the application's embedded Tomcat, and builds a synchronous MCP server advertising the `tools`
  capability.
- **Tools** (`PrSentinelMcpTools`), all marked `readOnlyHint: true`, `destructiveHint: false`:

  | Tool | Input | Delegates to | Output |
  |------|-------|--------------|--------|
  | `get_pr_details` | `projectId`, `mergeRequestIid` | `GitLabClient.findMergeRequest` | MR metadata and diffs |
  | `get_jira_ticket` | `key` | `JiraClient.findTicket` + `AcceptanceCriteriaExtractor` | ticket, criteria, extraction issues |
  | `analyze_code_impact` | `projectId`, `mergeRequestIid` | `GitLabClient` + `CodeAnalysisService` | `CodeImpactReport` |

- Results are returned both as JSON text and as `structuredContent`. Unknown items and invalid arguments are
  returned as tool errors (`isError: true`), not protocol errors, so the assistant can read the message.
- **No business logic is duplicated:** the tools call the same beans as the webhook.
- **The AI review is not exposed** as a tool, and PR Sentinel contains no agent. Any "agentic" behaviour
  (deciding which tool to call) is the MCP client's.
- **Claude Desktop:** its config file starts local servers as commands (stdio), so the `mcp-remote` npm package
  bridges stdio to the HTTP endpoint. See [DEMO_GUIDE.md](DEMO_GUIDE.md#4c-claude-desktop).

## 9. Configuration and testing

- Settings are in `src/main/resources/application.yml` (safe defaults, mocks). Local overrides, including a GitLab
  token, go in the git-ignored `config/application-local.yml` (template: `config/application-local.example.yml`),
  which is active only with the Spring profile `local` and is never packaged in the jar. No environment variables
  are needed.
- Tests pin every property they depend on and never activate the `local` profile, so local settings cannot change
  results.
- Every test that involves the AI review uses a scripted `LlmClient`, a mocked HTTP server or
  `provider=disabled`. Only the opt-in live evaluation calls Ollama.
- `McpToolsIntegrationTest` starts the application on a random port and talks to it with the SDK's real MCP
  client.

## 10. Known limitations and not implemented

Implemented on purpose with limits:
- real GitLab and real Jira are implemented but not yet verified against live instances;
- no authentication on the webhook or `/mcp` (local use only);
- synchronous processing;
- name-based Java analysis with direct dependents only;
- review quality limited by the local 7B model.

Not implemented (roadmap, not part of the current system):
- posting review comments to GitLab or Jira;
- RAG, embeddings and hybrid retrieval (Phase 3 roadmap);
- agentic investigation and reporting (Phase 4 roadmap).

See [PROJECT_PROGRESS.md](../PROJECT_PROGRESS.md) for the full lists.
