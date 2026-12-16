package io.ddd4j.ai.extension.mcp.autoconfigure;

import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCMessage;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.McpTransportResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.mcp.McpToolFilter;
import org.springframework.ai.mcp.client.common.autoconfigure.NamedModernClientMcpTransport;
import org.springframework.ai.mcp.customizer.McpClientCustomizer;
import org.springframework.ai.mcp.modern.client.AsyncModernMcpTransportContextProvider;
import org.springframework.ai.mcp.modern.client.McpModernToolFilter;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 使用真实 Spring AI Starter 和 MCP SDK 服务端，传输层在进程内交换 JSON-RPC 消息。 */
class McpToolRoundTripTest {

    @ParameterizedTest
    @CsvSource({"SYNC,true", "ASYNC,true", "SYNC,false", "ASYNC,false"})
    void discoversAndInvokesServerTool(String type, boolean nativeCallbacks) {
        AtomicBoolean visible = new AtomicBoolean(true);
        new ApplicationContextRunner().withUserConfiguration(TestServer.class)
                .withBean(McpModernToolFilter.class, () -> (info, tool) -> visible.get())
                .withPropertyValues("spring.ai.mcp.client.type=" + type,
                        "spring.ai.mcp.client.toolcallback.enabled=" + nativeCallbacks)
                .run(context -> {
                    assertThat(context).hasSingleBean(McpToolProvider.class);
                    assertThat(context).doesNotHaveBean(ToolCallbackProvider.class);
                    McpToolProvider provider = context.getBean(McpToolProvider.class);
                    List<ToolDefinition> tools = provider.availableTools();
                    assertThat(tools).extracting(ToolDefinition::name).containsExactly("local_echo");
                    ToolDefinition echo = tools.get(0);
                    assertThat(echo.description()).isEqualTo("回显消息");
                    assertThat(echo.parameters()).containsEntry("required", List.of("message"))
                            .containsEntry("properties", Map.of("message", Map.of("type", "string")));

                    assertThat(provider.invokeTool(echo.name(), Map.of("message", "你好")))
                            .asString().contains("first/你好");
                    context.getBean(TestServer.class).caller = "second";
                    assertThat(echo.executor().execute(Map.of("message", "hello")))
                            .asString().contains("second/hello");
                    assertThatThrownBy(() -> provider.invokeTool("missing", Map.of()))
                            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("missing");
                    assertThatThrownBy(() -> provider.invokeTool(echo.name(), Map.of()))
                            .isInstanceOfSatisfying(ToolExecutionException.class, failure -> {
                                assertThat(failure.getToolDefinition().name()).isEqualTo(echo.name());
                                assertThat(failure.getToolDefinition().inputSchema()).contains("message");
                            });

                    visible.set(false);
                    assertThat(provider.availableTools()).isEmpty();
                    assertThatThrownBy(() -> echo.executor().execute(Map.of("message", "denied")))
                            .isInstanceOf(IllegalArgumentException.class);
                });
    }

    @Test
    void legacyFilterCannotLeaveModernToolsUnfilteredWhenNativeCallbacksAreDisabled() {
        new ApplicationContextRunner().withUserConfiguration(TestServer.class)
                .withPropertyValues("spring.ai.mcp.client.toolcallback.enabled=false")
                .withBean(McpToolFilter.class, () -> (info, tool) -> false)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                            .hasStackTraceContaining("McpModernToolFilter");
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestServer implements McpSyncToolRepository {

        private String caller = "first";

        @Bean
        McpClientCustomizer<McpClient.SyncBuilder> syncCaller() {
            return (name, builder) -> builder.transportContextProvider(this::callerContext);
        }

        @Bean
        AsyncModernMcpTransportContextProvider asyncCaller() {
            return info -> callerContext();
        }

        private McpTransportContext callerContext() {
            return McpTransportContext.create(Map.of("caller", caller));
        }

        private final Tool echo = Tool.builder("echo", Map.of(
                        "type", "object", "properties", Map.of("message", Map.of("type", "string")),
                        "required", List.of("message")))
                .description("回显消息").build();

        @Override
        public ToolsPage list(McpRequestContext context, String cursor) {
            return ToolsPage.of(List.of(echo));
        }

        @Override
        public McpSyncTool find(McpRequestContext context, String name) {
            if (!echo.name().equals(name)) {
                return null;
            }
            return McpSyncTool.of(echo, (exchange, request) -> {
                String message = exchange.transportContext().get("caller") + "/" + request.arguments().get("message");
                return McpSyncResponse.result(CallToolResult.builder()
                        .addContent(TextContent.builder(message).build()).build());
            });
        }

        @Bean(destroyMethod = "closeGracefully")
        McpServer server() {
            return McpServer.builder().serverInfo(Implementation.builder("local", "1.0").build())
                    .feature(ToolsFeature.ofSync(this)).build();
        }

        @Bean
        List<NamedModernClientMcpTransport> transports(McpServer server) {
            return List.of(new NamedModernClientMcpTransport("local", request -> Flux.deferContextual(context ->
                    server.handle(context.get(McpTransportContext.KEY), request.message()).flatMapMany(this::messages))));
        }

        private Flux<JSONRPCMessage> messages(McpTransportResponse response) {
            if (response instanceof McpTransportResponse.Result result) {
                return Flux.just(result.response());
            }
            if (response instanceof McpTransportResponse.Error error) {
                return Flux.just(error.response());
            }
            return ((McpTransportResponse.Streaming) response).messages();
        }
    }
}
