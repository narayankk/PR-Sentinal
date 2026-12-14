package com.prsentinel.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prsentinel.client.gitlab.GitLabApiException;
import com.prsentinel.client.gitlab.GitLabClient;
import com.prsentinel.client.jira.JiraApiException;
import com.prsentinel.client.jira.JiraClient;
import com.prsentinel.dto.jira.JiraTicket;
import com.prsentinel.dto.pullrequest.MergeRequest;
import com.prsentinel.service.AcceptanceCriteriaExtractor;
import com.prsentinel.service.codeanalysis.CodeAnalysisService;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * The read-only MCP tools of PR Sentinel. Each tool delegates to an existing client or service; no business logic
 * lives here. Results are returned as JSON (text content and structured content); unknown merge requests or tickets
 * and invalid arguments are returned as tool errors ({@code isError: true}).
 */
@Component
public class PrSentinelMcpTools {

    static final String GET_PR_DETAILS = "get_pr_details";
    static final String GET_JIRA_TICKET = "get_jira_ticket";
    static final String ANALYZE_CODE_IMPACT = "analyze_code_impact";

    private static final Map<String, Object> MERGE_REQUEST_INPUT = Map.of(
            "type", "object",
            "properties", Map.of(
                    "projectId", Map.of("type", "integer", "description", "GitLab project id, e.g. 101"),
                    "mergeRequestIid", Map.of("type", "integer", "description", "Merge request number (iid), e.g. 48")),
            "required", List.of("projectId", "mergeRequestIid"));

    private static final Map<String, Object> TICKET_INPUT = Map.of(
            "type", "object",
            "properties", Map.of("key", Map.of("type", "string", "description", "Jira issue key, e.g. DEMO-1004")),
            "required", List.of("key"));

    private final GitLabClient gitLabClient;
    private final JiraClient jiraClient;
    private final AcceptanceCriteriaExtractor acceptanceCriteriaExtractor;
    private final CodeAnalysisService codeAnalysisService;
    private final ObjectMapper objectMapper;

    public PrSentinelMcpTools(GitLabClient gitLabClient, JiraClient jiraClient,
                              AcceptanceCriteriaExtractor acceptanceCriteriaExtractor,
                              CodeAnalysisService codeAnalysisService, ObjectMapper objectMapper) {
        this.gitLabClient = gitLabClient;
        this.jiraClient = jiraClient;
        this.acceptanceCriteriaExtractor = acceptanceCriteriaExtractor;
        this.codeAnalysisService = codeAnalysisService;
        this.objectMapper = objectMapper;
    }

    /** Linked Jira ticket with its extracted acceptance criteria (in order: the first is AC-1). */
    public record JiraTicketDetails(JiraTicket ticket, List<String> acceptanceCriteria, List<String> extractionIssues) {
    }

    public List<SyncToolSpecification> specifications() {
        return List.of(
                tool(GET_PR_DETAILS, "Get merge request details",
                        "Merge request metadata and changed files with their unified diffs, from GitLab.",
                        MERGE_REQUEST_INPUT,
                        args -> findMergeRequest(args).map(mr -> (Object) mr)),
                tool(GET_JIRA_TICKET, "Get Jira ticket",
                        "Jira ticket with its acceptance criteria as extracted by PR Sentinel (the first criterion is AC-1).",
                        TICKET_INPUT,
                        args -> jiraClient.findTicket(text(args, "key")).map(ticket -> {
                            AcceptanceCriteriaExtractor.Result result = acceptanceCriteriaExtractor.extract(ticket.description());
                            return new JiraTicketDetails(ticket, result.criteria(), result.issues());
                        })),
                tool(ANALYZE_CODE_IMPACT, "Analyze code impact",
                        "Static Java impact analysis of a merge request: changed classes and methods, dependencies used, "
                                + "potentially affected classes and tests (direct dependencies only).",
                        MERGE_REQUEST_INPUT,
                        args -> findMergeRequest(args).map(codeAnalysisService::analyze)));
    }

    private Optional<MergeRequest> findMergeRequest(Map<String, Object> args) {
        return gitLabClient.findMergeRequest(number(args, "projectId"), number(args, "mergeRequestIid"));
    }

    private SyncToolSpecification tool(String name, String title, String description, Map<String, Object> inputSchema,
                                       Function<Map<String, Object>, Optional<?>> handler) {
        Tool tool = Tool.builder()
                .name(name)
                .title(title)
                .description(description)
                .inputSchema(inputSchema)
                .annotations(ToolAnnotations.builder().title(title).readOnlyHint(true).destructiveHint(false)
                        .idempotentHint(true).openWorldHint(false).build())
                .build();
        return SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((exchange, request) -> call(name, request.arguments(), handler))
                .build();
    }

    private CallToolResult call(String name, Map<String, Object> args,
                                Function<Map<String, Object>, Optional<?>> handler) {
        try {
            Optional<?> result = handler.apply(args == null ? Map.of() : args);
            if (result.isEmpty()) {
                return error(name + ": nothing found for " + args + ".");
            }
            return CallToolResult.builder()
                    .addTextContent(objectMapper.writeValueAsString(result.get()))
                    .structuredContent(objectMapper.convertValue(result.get(), Map.class))
                    .isError(false)
                    .build();
        } catch (IllegalArgumentException | GitLabApiException | JiraApiException e) {
            return error(name + ": " + e.getMessage());
        } catch (JsonProcessingException e) {
            return error(name + ": the result could not be serialised.");
        }
    }

    private static CallToolResult error(String message) {
        return CallToolResult.builder().addTextContent(message).isError(true).build();
    }

    private static long number(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("argument '" + name + "' must be a number, got: " + value);
        }
    }

    private static String text(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException("argument '" + name + "' is required.");
        }
        return value.toString().trim();
    }
}
