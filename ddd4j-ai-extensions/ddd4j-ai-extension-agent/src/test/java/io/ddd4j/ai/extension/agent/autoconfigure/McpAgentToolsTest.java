package io.ddd4j.ai.extension.agent.autoconfigure;

import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolCallParam;
import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class McpAgentToolsTest {

    private final McpToolProvider provider = mock(McpToolProvider.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentAutoConfiguration.class))
            .withBean(McpToolProvider.class, () -> provider);

    @Test
    void disabledByDefaultAndMissingToolFailsClosed() {
        runner.run(context -> verifyNoInteractions(provider));
        runner.withPropertyValues("ddd4j.ai.agent.mcp-tools=unknown")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("ddd4j.ai.agent.base-url=https://models.example.invalid")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void registersOnlyGrantedNamesPreservesSchemaAndCallsProvider() throws Exception {
        Map<String, Object> schema = Map.of("type", "object", "properties", Map.of("id", Map.of("type", "string")));
        Map<String, Object> arguments = Map.of("id", "A-42");
        when(provider.availableTools()).thenReturn(List.of(
                new ToolDefinition("local_read", "read", schema, input -> "wrong"),
                new ToolDefinition("local_delete", "delete", schema, input -> "no")));
        when(provider.invokeTool("local_read", arguments)).thenReturn("order-A-42");
        runner.withPropertyValues("ddd4j.ai.agent.mcp-tools=local_read").run(context -> {
            Toolkit toolkit = context.getBean(Toolkit.class);
            assertThat(toolkit.getToolNames()).contains("local_read").doesNotContain("local_delete");
            assertThat(toolkit.getTool("local_read").getParameters()).isEqualTo(schema);
            assertThat(toolkit.getTool("local_read").callAsync(ToolCallParam.builder().input(arguments).build())
                    .block(Duration.ofSeconds(5)).getOutput().get(0).toString()).contains("order-A-42");
            verify(provider).invokeTool("local_read", arguments);
        });
    }

    @Test
    void duplicateDefinitionFailsInsteadOfRebindingTheName() {
        ToolDefinition tool = new ToolDefinition("read", "read only", Map.of(), input -> "ok");
        when(provider.availableTools()).thenReturn(List.of(tool, tool));
        runner.withPropertyValues("ddd4j.ai.agent.mcp-tools=read")
                .run(context -> assertThat(context.getStartupFailure()).hasRootCauseMessage("Duplicate agent tool: read"));
    }
}
