package io.ddd4j.ai.extension.mcp.service.impl;

import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import io.modelcontextprotocol.client.McpAsyncClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.ai.util.JsonHelper;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 验证直接提供 Legacy SDK 客户端的已有构造入口。 */
class SpringAiMcpToolProviderTest {

    private final McpSyncClient sync = mock(McpSyncClient.class);
    private final McpAsyncClient async = mock(McpAsyncClient.class);

    private SpringAiMcpToolProvider provider() {
        ObjectProvider<List<Object>> clients = new ObjectProvider<>() {
            @Override
            public List<Object> getObject() {
                return List.of(sync, async);
            }
        };
        return new SpringAiMcpToolProvider(clients);
    }

    @Test
    void listsBothClientTypesAndRoutesByExposedName() {
        McpSchema.ClientCapabilities capabilities = McpSchema.ClientCapabilities.builder().build();
        when(sync.getClientCapabilities()).thenReturn(capabilities);
        when(async.getClientCapabilities()).thenReturn(capabilities);
        when(sync.getClientInfo()).thenReturn(McpSchema.Implementation.builder("one", "1").build());
        when(async.getClientInfo()).thenReturn(McpSchema.Implementation.builder("two", "1").build());
        when(sync.listTools()).thenReturn(tools("get-item"));
        when(async.listTools()).thenReturn(Mono.just(tools("echo")));
        when(sync.callTool(any(McpSchema.CallToolRequest.class))).thenReturn(result("sync-result"));
        when(async.callTool(any(McpSchema.CallToolRequest.class))).thenReturn(Mono.just(result("async-result")));
        SpringAiMcpToolProvider provider = provider();

        assertThat(provider.availableTools()).extracting(ToolDefinition::name).containsExactly("get_item", "echo");
        Map<String, Object> arguments = Map.of("filters", List.of("x", "y"), "enabled", true);
        assertThat(provider.invokeTool("get_item", arguments)).asString().contains("sync-result");
        assertThat(provider.invokeTool("echo", Map.of())).asString().contains("async-result");
        verify(sync).callTool(McpSchema.CallToolRequest.builder("get-item").arguments(arguments).build());
        verify(async).callTool(McpSchema.CallToolRequest.builder("echo").arguments(Map.of()).build());
    }

    @Test
    void preservesStructuredResultsAndPropagatesCallFailures() {
        when(sync.listTools()).thenReturn(tools("lookup"));
        when(async.listTools()).thenReturn(Mono.just(McpSchema.ListToolsResult.builder(List.of()).build()));
        McpSchema.CallToolResult reply = McpSchema.CallToolResult.builder().addTextContent("found")
                .structuredContent(Map.of("count", 2)).build();
        IllegalStateException failure = new IllegalStateException("connection closed");
        when(sync.callTool(any(McpSchema.CallToolRequest.class))).thenReturn(reply).thenThrow(failure);
        SpringAiMcpToolProvider provider = provider();

        String result = (String) provider.invokeTool("lookup", Map.of());
        assertThat(new JsonHelper().fromJsonToMap(result))
                .containsEntry("structuredContent", Map.of("count", 2))
                .containsKey("content");
        assertThatThrownBy(() -> provider.invokeTool("lookup", Map.of())).isSameAs(failure);
    }

    @Test
    void ambiguousToolNameDoesNotRouteToTheFirstClient() {
        when(sync.listTools()).thenReturn(tools("echo"));
        when(async.listTools()).thenReturn(Mono.just(tools("echo")));
        assertThatThrownBy(() -> provider().invokeTool("echo", Map.of()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("echo");
        verify(sync, never()).callTool(any(McpSchema.CallToolRequest.class));
        verify(async, never()).callTool(any(McpSchema.CallToolRequest.class));
    }

    @Test
    void discoveryFailureIsNotAnEmptyCatalog() {
        IllegalStateException failure = new IllegalStateException("transport failed");
        when(sync.listTools()).thenThrow(failure);
        assertThatThrownBy(() -> provider().availableTools()).isSameAs(failure);
    }

    @Test
    void unknownToolNeverExecutes() {
        when(sync.listTools()).thenReturn(McpSchema.ListToolsResult.builder(List.of()).build());
        when(async.listTools()).thenReturn(Mono.just(McpSchema.ListToolsResult.builder(List.of()).build()));
        assertThatThrownBy(() -> provider().invokeTool("missing", Map.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("missing");
    }

    private static McpSchema.ListToolsResult tools(String name) {
        McpSchema.Tool tool = McpSchema.Tool.builder(name, Map.of("type", "object")).description(name).build();
        return McpSchema.ListToolsResult.builder(List.of(tool)).build();
    }

    private static McpSchema.CallToolResult result(String text) {
        return McpSchema.CallToolResult.builder().addTextContent(text).build();
    }
}
