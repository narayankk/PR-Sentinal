package com.prsentinel.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A real MCP client (official SDK) talks to the running application over Streamable HTTP at /mcp. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "pr-sentinel.jira.project-keys=DEMO",
        "pr-sentinel.gitlab.client=mock",
        "pr-sentinel.jira.client=mock",
        "pr-sentinel.code-source.provider=mock",
        "pr-sentinel.review.provider=disabled"})
class McpToolsIntegrationTest {

    @LocalServerPort
    private int port;

    private McpSyncClient client;

    @BeforeEach
    void connect() {
        client = McpClient.sync(HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                .endpoint("/mcp").build()).build();
        client.initialize();
    }

    @AfterEach
    void disconnect() {
        client.closeGracefully();
    }

    @Test
    void listsTheThreeReadOnlyTools() {
        List<Tool> tools = client.listTools().tools();

        assertThat(tools).extracting(Tool::name)
                .containsExactlyInAnyOrder("get_pr_details", "get_jira_ticket", "analyze_code_impact");
        assertThat(tools).allSatisfy(tool -> {
            assertThat(tool.annotations().readOnlyHint()).isTrue();
            assertThat(tool.inputSchema()).containsKey("required");
        });
    }

    @Test
    void returnsMergeRequestDetails() {
        CallToolResult result = call("get_pr_details", Map.of("projectId", 101, "mergeRequestIid", 48));

        assertThat(result.isError()).isFalse();
        assertThat(structured(result)).containsEntry("iid", 48).containsEntry("sourceBranch", "feature/DEMO-1004-discount-limit");
        assertThat(text(result)).contains("ProductService.java");
    }

    @Test
    void returnsTheJiraTicketWithAcceptanceCriteria() {
        CallToolResult result = call("get_jira_ticket", Map.of("key", "DEMO-1004"));

        assertThat(result.isError()).isFalse();
        assertThat(structured(result).get("acceptanceCriteria")).asList()
                .containsExactly("Discounts above 50 percent are rejected with a validation error.",
                        "Negative discounts are rejected.",
                        "Discounted prices are rounded to two decimal places (half up).");
    }

    @Test
    void returnsTheCodeImpactAnalysis() {
        CallToolResult result = call("analyze_code_impact", Map.of("projectId", 101, "mergeRequestIid", 48));

        assertThat(result.isError()).isFalse();
        assertThat(structured(result)).containsEntry("status", "COMPLETED");
        assertThat(text(result)).contains("com.example.catalog.product.ProductService")
                .contains("com.example.catalog.web.ProductController")
                .contains("com.example.catalog.product.ProductServiceTest");
    }

    @Test
    void reportsUnknownItemsAndInvalidArgumentsAsToolErrors() {
        CallToolResult unknownMr = call("get_pr_details", Map.of("projectId", 101, "mergeRequestIid", 999));
        CallToolResult unknownTicket = call("get_jira_ticket", Map.of("key", "DEMO-9999"));
        CallToolResult invalid = call("analyze_code_impact", Map.of("projectId", "abc", "mergeRequestIid", 48));

        assertThat(unknownMr.isError()).isTrue();
        assertThat(unknownTicket.isError()).isTrue();
        assertThat(invalid.isError()).isTrue();
        assertThat(text(invalid)).contains("projectId");
    }

    private CallToolResult call(String tool, Map<String, Object> arguments) {
        return client.callTool(new CallToolRequest(tool, arguments));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult result) {
        return (Map<String, Object>) result.structuredContent();
    }

    private static String text(CallToolResult result) {
        return ((TextContent) result.content().get(0)).text();
    }
}
