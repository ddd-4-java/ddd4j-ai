package io.ddd4j.ai.samples.integrated.smartagent;

import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.util.JsonSchemaUtils;
import io.agentscope.harness.agent.HarnessAgent;
import io.ddd4j.ai.extension.chat.service.ChatService;
import io.ddd4j.ai.extension.flow.service.FlowService;
import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.springframework.ai.mcp.client.common.autoconfigure.McpToolCallbackAutoConfiguration;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 在示例应用的组合类路径验证 AgentScope、Flow、MCP 和业务工具共同装配。 */
class AgentMcpCoexistenceTest {

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void keepsAgentFlowAndApplicationToolsWithoutNativeMcpCallbacks(@TempDir Path workspace) {
        ToolCallback callback = mock(ToolCallback.class);
        when(callback.getToolDefinition()).thenReturn(new DefaultToolDefinition("echo", "回显", "{}"));
        ToolCallbackProvider business = ToolCallbackProvider.from(callback);
        new ApplicationContextRunner().withUserConfiguration(Application.class)
                .withSystemProperties("agentscope.workspace=" + workspace)
                .withBean(Model.class, () -> mock(Model.class))
                .withBean(ChatService.class, () -> mock(ChatService.class))
                .withBean(ToolCallback.class, () -> callback)
                .withBean(ToolCallbackProvider.class, () -> business)
                .run(context -> {
                    assertThat(context).hasSingleBean(HarnessAgent.class).hasSingleBean(FlowService.class)
                            .hasSingleBean(McpToolProvider.class).doesNotHaveBean(McpToolCallbackAutoConfiguration.class);
                    assertThat(context.getBean(ToolCallbackProvider.class)).isSameAs(business);
                    assertThat(context.getBean(Toolkit.class).getToolNames()).contains("echo");
                    assertThat(JsonSchemaUtils.generateSchemaFromClass(String.class)).containsEntry("type", "string");
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class Application {
    }
}
