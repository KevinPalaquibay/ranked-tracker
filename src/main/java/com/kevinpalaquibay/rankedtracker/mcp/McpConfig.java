package com.kevinpalaquibay.rankedtracker.mcp;

import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the squad tools with Spring AI's MCP server starter, which serves them over
 * Streamable HTTP at {@code /mcp}. Any MCP client (Claude Code, Claude Desktop) can connect.
 */
@Configuration
public class McpConfig {

    @Bean
    ToolCallbackProvider squadToolCallbacks(SquadTools tools) {
        return MethodToolCallbackProvider.builder().toolObjects(tools).build();
    }
}
