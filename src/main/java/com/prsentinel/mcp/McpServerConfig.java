package com.prsentinel.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MCP server (official MCP Java SDK) exposing {@link PrSentinelMcpTools} over Streamable HTTP at {@code /mcp},
 * served by the application's embedded Tomcat next to the REST API.
 */
@Configuration
public class McpServerConfig {

    static final String ENDPOINT = "/mcp";

    @Bean
    HttpServletStreamableServerTransportProvider mcpTransport(ObjectMapper objectMapper) {
        return HttpServletStreamableServerTransportProvider.builder()
                .jsonMapper(new JacksonMcpJsonMapper(objectMapper))
                .mcpEndpoint(ENDPOINT)
                .build();
    }

    @Bean
    ServletRegistrationBean<HttpServletStreamableServerTransportProvider> mcpServlet(
            HttpServletStreamableServerTransportProvider transport) {
        ServletRegistrationBean<HttpServletStreamableServerTransportProvider> registration =
                new ServletRegistrationBean<>(transport, ENDPOINT);
        registration.setAsyncSupported(true); // the transport streams responses asynchronously
        return registration;
    }

    @Bean(destroyMethod = "closeGracefully")
    McpSyncServer mcpServer(HttpServletStreamableServerTransportProvider transport, PrSentinelMcpTools tools,
                            ObjectMapper objectMapper) {
        return McpServer.sync(transport)
                .serverInfo("pr-sentinel", "0.0.1")
                .jsonMapper(new JacksonMcpJsonMapper(objectMapper))
                .capabilities(ServerCapabilities.builder().tools(false).build())
                .instructions("Read-only access to PR Sentinel: merge requests, Jira tickets and Java code impact analysis.")
                .tools(tools.specifications())
                .build();
    }
}
