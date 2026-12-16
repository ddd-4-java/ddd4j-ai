package io.ddd4j.ai.extension.mcp.autoconfigure;

import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.McpToolFilter;
import org.springframework.ai.mcp.McpToolNamePrefixGenerator;
import org.springframework.ai.mcp.client.common.autoconfigure.McpClientAutoConfiguration;
import org.springframework.ai.mcp.client.common.autoconfigure.McpToolCallbackAutoConfiguration;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link McpAutoConfiguration} 装配测试：客户端 bean 存在时激活，否则不注册。
 *
 * @author ddd4j
 */
class McpAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(McpAutoConfiguration.class));

    @Test
    void backsOffWhenDisabled() {
        withSpringAi().withPropertyValues("ddd4j.ai.mcp.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(McpAutoConfiguration.class);
                    assertThat(context).doesNotHaveBean(McpToolProvider.class);
                    assertThat(context).hasSingleBean(McpClientAutoConfiguration.class);
                    assertThat(context).doesNotHaveBean(McpToolCallbackAutoConfiguration.class);
                });
    }

    @Test
    void ignoresNonMcpCallbacks() {
        runner.withBean(ToolCallbackProvider.class, () -> mock(ToolCallbackProvider.class))
                .run(context -> assertThat(context).doesNotHaveBean(McpToolProvider.class));
    }

    @Test
    void disablingNativeCallbacksKeepsDdd4jTools() {
        withSpringAi().withPropertyValues("spring.ai.mcp.client.toolcallback.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(ToolCallbackProvider.class);
                    assertThat(context).hasSingleBean(McpToolProvider.class);
                });
    }

    @Test
    void disablingClientDisablesBothPathsEvenWithAnExplicitClient() {
        withSpringAi().withPropertyValues("spring.ai.mcp.client.enabled=false")
                .withBean(McpSyncClient.class, () -> mock(McpSyncClient.class))
                .run(context -> {
                    assertThat(context).doesNotHaveBean(McpToolProvider.class);
                    assertThat(context).doesNotHaveBean(ToolCallbackProvider.class);
                });
    }

    @Test
    void incompatibleSchemaBlocksNativeCallbacksEvenWithoutAgentScope() {
        withSpringAi().withPropertyValues("spring.ai.mcp.client.toolcallback.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(McpToolProvider.class);
                    assertThat(context).doesNotHaveBean(McpToolCallbackAutoConfiguration.class);
                    assertThat(context).doesNotHaveBean(ToolCallbackProvider.class);
                });
    }

    @Test
    void respectsCustomToolProvider() {
        McpToolProvider custom = mock(McpToolProvider.class);
        withSpringAi().withBean(McpToolProvider.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(McpToolProvider.class);
                    assertThat(context.getBean(McpToolProvider.class)).isSameAs(custom);
                });
    }

    @Test
    void usesOnlyVisibleToolsFromExplicitClientBeans() {
        McpSyncClient client = mock(McpSyncClient.class);
        McpSchema.Tool echo = McpSchema.Tool.builder("echo", Map.of("type", "object")).build();
        McpSchema.Tool hidden = McpSchema.Tool.builder("hidden", Map.of("type", "object")).build();
        when(client.listTools()).thenReturn(McpSchema.ListToolsResult.builder(List.of(echo, hidden)).build());
        runner.withBean(McpSyncClient.class, () -> client)
                .withBean(McpToolFilter.class, () -> (info, tool) -> "echo".equals(tool.name()))
                .withBean(McpToolNamePrefixGenerator.class, () -> (info, tool) -> "app_" + tool.name())
                .run(context -> {
                    McpToolProvider provider = context.getBean(McpToolProvider.class);
                    assertThat(provider.availableTools()).extracting(ToolDefinition::name).containsExactly("app_echo");
                    assertThatThrownBy(() -> provider.invokeTool("app_hidden", Map.of()))
                            .isInstanceOf(IllegalArgumentException.class);
                    verify(client, never()).callTool(any(McpSchema.CallToolRequest.class));
                });
    }

    @Test
    void returnsEmptyCatalogWhenSpringAiHasNoConnections() {
        withSpringAi().run(context -> {
            assertThat(context).hasSingleBean(McpToolProvider.class);
            assertThat(context.getBean(McpToolProvider.class).availableTools()).isEmpty();
        });
    }

    private ApplicationContextRunner withSpringAi() {
        return new ApplicationContextRunner().withUserConfiguration(Starter.class);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class Starter {
    }
}
