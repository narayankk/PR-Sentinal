# PR Sentinel — Demo Guide

A step-by-step demonstration of PR Sentinel with the built-in mock data. It takes about 20 minutes, most of it
spent waiting for the local AI model.

All data is synthetic: GitLab project `101`, merge requests `42`–`50`, Jira tickets `DEMO-1001`–`DEMO-1005`.
Nothing connects to a real GitLab or Jira.

Commands are for **Windows PowerShell**, run from the project folder. The guide uses port **8089**, because the
Claude Desktop setup in Part 4 points there and port 8080 is often taken. Any free port works if you change it
everywhere.

## What you need

| Needed for | Tool |
|------------|------|
| Everything | JDK 21 (`java -version`) |
| AI review (Part 3) | [Ollama](https://ollama.com) with `qwen2.5-coder:7b` (`ollama pull qwen2.5-coder:7b`, ~4.7 GB) |
| MCP Inspector / Claude Desktop (Part 4) | Node.js LTS (`npx --version`); Claude Desktop for Part 4c |

## Part 0 — Build and start

```powershell
.\mvnw.cmd clean verify     # builds and runs the test suite (~1-2 minutes)
java -jar target\pr-sentinel-0.0.1-SNAPSHOT.jar --server.port=8089 --pr-sentinel.jira.project-keys=DEMO
```

Leave this window open. In a **second** PowerShell window, check that the app is up:

```powershell
Invoke-RestMethod http://localhost:8089/api/v1/health
# application : PR Sentinel
# status      : UP
```

> **Quick demo without the AI model:** add `--pr-sentinel.review.provider=disabled` to the start command.
> Every response then comes back in about a second with `aiReview.status = SKIPPED`. Use it for Parts 1, 2
> and 4. With Ollama enabled, every MR that has acceptance criteria waits 2–5 minutes for the model.

Paste this helper into the second window. It sends a GitLab "merge request opened" webhook for a mock MR:

```powershell
function Send-MergeRequest([int]$Iid) {
    $body = @{
        object_kind       = "merge_request"
        project           = @{ id = 101; name = "catalog-service" }
        object_attributes = @{ iid = $Iid; title = "demo"; source_branch = "demo"; target_branch = "main"; action = "open" }
    } | ConvertTo-Json -Depth 5
    Invoke-RestMethod -Method Post -Uri http://localhost:8089/api/v1/webhooks/gitlab `
        -ContentType "application/json" -Body $body -TimeoutSec 900
}
```

The webhook only *identifies* the merge request (project id + iid). PR Sentinel then loads the real MR data
(title, branch, diffs) from its GitLab client, which here is the mock. That is why the title and branch in the
helper don't matter.

## Part 1 — Requirement ingestion (Phase 1)

PR Sentinel links each MR to its Jira ticket and extracts the acceptance criteria. Try the scenarios:

```powershell
foreach ($i in 42..47) { $r = Send-MergeRequest $i; "{0}  {1,-24} {2}" -f $i, $r.status, $r.jiraTicket.key }
```

| MR | What it shows | Expected status |
|----|---------------|-----------------|
| 42 | Jira key in the branch name, 4 changed files | `READY_FOR_REVIEW` (`DEMO-1001`) |
| 43 | Jira key only in the title | `READY_FOR_REVIEW` |
| 44 | Ticket without an "Acceptance Criteria" section | `NO_ACCEPTANCE_CRITERIA` |
| 45 | No Jira key anywhere | `NO_JIRA_TICKET_LINKED` |
| 46 | Key of a ticket that does not exist | `JIRA_TICKET_NOT_FOUND` |
| 47 | Several keys: the branch wins, the rest become a warning | `READY_FOR_REVIEW` |

Look at one response in full:

```powershell
$r = Send-MergeRequest 42
$r.acceptanceCriteria      # AC-1, AC-2, ... with the criterion text
$r.diffSummary             # files changed, lines added / removed
$r.warnings                # notes about ambiguous requirement data
```

Error handling (RFC 9457 problem details):

```powershell
Send-MergeRequest 999                       # HTTP 404: merge request not found
curl.exe -s -X POST http://localhost:8089/api/v1/webhooks/gitlab -H "Content-Type: application/json" `
  --data-binary "@samples/gitlab-merge-request-invalid.json"   # HTTP 400 with field errors
```

## Part 2 — Java code impact analysis (Phase 2)

MR 48 changes `ProductService.applyDiscount` in the mock catalog repository:

```powershell
$r = Send-MergeRequest 48
$r.codeAnalysis.status                                          # COMPLETED
$r.codeAnalysis.changedClasses | Select-Object qualifiedName, changedMethods
$r.codeAnalysis.potentiallyAffectedClasses | Select-Object qualifiedName, reasons
$r.codeAnalysis.potentiallyAffectedTests | Select-Object qualifiedName, reasons
```

What to point out:

- **Changed:** `ProductService`, method `applyDiscount`, found by mapping diff lines onto parsed method line
  ranges.
- **Potentially affected:** `ProductController`. It has a `ProductService` field and calls the changed
  method, which the diff itself does not show.
- **Affected test:** `ProductServiceTest`.
- **Not reported:** `ProductReportService` (it only shares the repository) and `CategoryService`. The analysis
  reports direct dependents only, to stay focused.

MR 49 changes only `README.md`. Code analysis and AI review are `SKIPPED`:

```powershell
$r = Send-MergeRequest 49; $r.status, $r.codeAnalysis.status, $r.aiReview.status
```

## Part 3 — AI review with evidence verification (Phase 3)

Needs Ollama running (`Invoke-RestMethod http://localhost:11434/api/version`) and the app started **without**
`review.provider=disabled`.

MR 50 implements ticket `DEMO-1005` with **deliberate gaps**, so we know the right answer:

| Criterion | Truth |
|-----------|-------|
| AC-1 A new category can be added by name | implemented |
| AC-2 Duplicates rejected regardless of upper or lower case | **not** implemented: `contains()` is case-sensitive |
| AC-3 Categories always listed alphabetically | **not** implemented: the list is never sorted |
| — | no tests for the new code |

```powershell
$r = Send-MergeRequest 50          # waits 2-5 minutes for the local model
$r.aiReview.status, $r.aiReview.model, $r.aiReview.durationMs
$r.aiReview.acceptanceCriteria | Select-Object id, status
$r.aiReview.acceptanceCriteria[1].explanation      # the model's per-criterion checks
$r.aiReview.findings | Select-Object id, kind, category, severity, description
$r.aiReview.warnings
```

What to point out:

1. **Per-criterion reasoning:** each `explanation` lists the model's checks, for example
   `- [NOT_SATISFIED] Duplicate category names are rejected, regardless of upper or lower case.: not found`,
   followed by `Test coverage: ...`. The wording depends on the model run.
2. **Grounding:** every evidence item has `verified: true/false`. PR Sentinel searched the quoted snippet in
   the real source and diff, and corrected the line numbers.
3. **Downgrades are visible:** a finding without verified evidence becomes `UNVERIFIED` with confidence `LOW`,
   and `warnings` explains why. A criterion claimed as implemented without verified evidence becomes
   `CANNOT_ASSESS`.
4. **Honest limits:** a 7B local model is not always right, and the answer can vary between runs. The recorded
   run with the current prompt assessed all three criteria correctly but missed the "no tests" finding.

Run MR 48 the same way. Its three criteria (discount limit, negative discounts, rounding) are implemented, but
the tests have gaps, which the model detects only sometimes.

## Part 4 — MCP tools (Phase 4A)

The same app serves an MCP endpoint at `http://localhost:8089/mcp` with three read-only tools:
`get_pr_details`, `get_jira_ticket` and `analyze_code_impact`. They use the mock data directly and do not need
Ollama.

### 4a. MCP Inspector (browser UI)

```powershell
npx @modelcontextprotocol/inspector
```

In the page that opens:
1. Choose transport **Streamable HTTP** and URL `http://localhost:8089/mcp`, then click **Connect**.
2. Open **Tools** → **List Tools**.
3. Call `get_jira_ticket` with `key = DEMO-1005`, then `analyze_code_impact` with `projectId = 101`,
   `mergeRequestIid = 48`.
4. Call `get_jira_ticket` with `DEMO-9999` to see a tool error (`isError: true`).

### 4b. Automated check

```powershell
.\mvnw.cmd test "-Dtest=McpToolsIntegrationTest"
```

This starts the app on a random port and uses the official MCP Java SDK client to list and call the tools.

### 4c. Claude Desktop

Claude Desktop's config file starts MCP servers as local commands. The `mcp-remote` npm package bridges to PR
Sentinel's HTTP endpoint. In Claude Desktop, open **Settings → Developer → Edit Config** and add:

```json
{
  "mcpServers": {
    "pr-sentinel": {
      "command": "cmd",
      "args": ["/c", "npx", "-y", "mcp-remote", "http://localhost:8089/mcp"]
    }
  }
}
```

If the file already has other servers, add only the `"pr-sentinel": {...}` entry inside `mcpServers`.

1. Keep PR Sentinel running on port 8089.
2. Quit Claude Desktop completely (also from the system tray), then start it again.
3. **Settings → Developer** should show `pr-sentinel` as running.
4. In a chat: **+** → **Connectors** → **pr-sentinel** lists the three tools.
5. Ask: *"Use the pr-sentinel tools to get Jira ticket DEMO-1005 and analyse the code impact of merge request
   50 in project 101. Which acceptance criteria look risky?"* Claude asks permission, then calls the tools.

Note that Claude itself is doing the reasoning in step 5. PR Sentinel only provides the data; its own AI review
is not exposed as an MCP tool.

If it does not connect, check `mcp-server-pr-sentinel.log` in Claude Desktop's `logs` folder (Settings →
Developer opens it). The usual cause is that PR Sentinel is not running on 8089.

## Part 5 — Measuring review quality (Phase 3B)

```powershell
.\mvnw.cmd test "-Dtest=RecordedReviewEvaluationTest"
```

This replays eight saved real reviews (four prompt versions × MR 48 and MR 50) against hand-written ground
truth. Each report prints incorrect criteria, detected, missed and wrong-category findings, false positives and
verified evidence. The reports say `FAIL` because no recorded run found every expected finding. The test
passes because it documents those known outcomes.

To evaluate the current prompt live against Ollama (about 4–8 minutes):

```powershell
.\mvnw.cmd test "-Dtest=LiveReviewEvaluationTest" "-Dpr-sentinel.evaluation.live=true"
```

## Troubleshooting

| Symptom | Cause / fix |
|---------|-------------|
| `aiReview.status = FAILED`, "connection refused" | Ollama is not running: start the Ollama app or `ollama serve` |
| `aiReview.status = FAILED`, model not found | `ollama pull qwen2.5-coder:7b` |
| Webhook call takes minutes | Expected with the AI review; use `--pr-sentinel.review.provider=disabled` for a fast demo |
| Port already in use | Start with another `--server.port=...` and use it in all URLs |
| Warning `ignored: SGTIN-96` on MR 42 | Start with `--pr-sentinel.jira.project-keys=DEMO` |
