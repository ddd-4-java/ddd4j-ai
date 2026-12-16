package io.ddd4j.ai.extension.agent.autoconfigure;

import java.util.List;

import io.agentscope.core.model.Model;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.ddd4j.ai.extension.agent.service.AgentService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link AgentAutoConfiguration} 装配测试：缺凭证回退 / 配凭证装配 / 业务覆盖。
 *
 * @author ddd4j
 */
class AgentAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentAutoConfiguration.class));

    private static ToolCallback stubCallback() {
        ToolCallback callback = mock(ToolCallback.class);
        org.springframework.ai.tool.definition.ToolDefinition def =
                mock(org.springframework.ai.tool.definition.ToolDefinition.class);
        when(callback.getToolDefinition()).thenReturn(def);
        when(def.name()).thenReturn("stub");
        when(def.description()).thenReturn("stub");
        when(def.inputSchema()).thenReturn("{}");
        return callback;
    }

    @Test
    void defaultContext_withoutApiKey_backsOff() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(HarnessAgent.class);
            assertThat(context).doesNotHaveBean(AgentService.class);
        });
    }

    @Test
    void withApiKey_exposesHarnessAgentAndAgentService() {
        contextRunner
                .withPropertyValues("ddd4j.ai.agent.api-key=test-key")
                .run(context -> {
                    assertThat(context).hasSingleBean(HarnessAgent.class);
                    assertThat(context).hasSingleBean(Toolkit.class);
                    assertThat(context).hasSingleBean(Model.class);
                    assertThat(context).hasSingleBean(AgentService.class);
                });
    }

    @Test
    void userProvidedModel_usedInsteadOfOpenAI() {
        contextRunner
                .withBean(Model.class, () -> mock(Model.class))
                .withPropertyValues("ddd4j.ai.agent.api-key=test-key")
                .run(context -> assertThat(context.getBean(Model.class)).isNotNull());
    }

    @Test
    void userProvidedAgentService_backsOff() {
        contextRunner
                .withBean(AgentService.class, () -> mock(AgentService.class))
                .withPropertyValues("ddd4j.ai.agent.api-key=test-key")
                .run(context -> assertThat(context.getBean(AgentService.class)).isNotNull());
    }

    @Test
    void backsOffWhenDisabled() {
        contextRunner
                .withPropertyValues("ddd4j.ai.agent.enabled=false", "ddd4j.ai.agent.api-key=test-key")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(HarnessAgent.class);
                    assertThat(context).doesNotHaveBean(AgentService.class);
                });
    }

    @Test
    void toolCallbacksInjected_registeredAsAgentscopeTools() {
        contextRunner
                .withBean(ToolCallback.class, () -> stubCallback())
                .withPropertyValues("ddd4j.ai.agent.api-key=test-key")
                .run(context -> assertThat(context).hasSingleBean(Toolkit.class));
    }

    @Test
    void parseSubagents_mapsSpecsToDeclarations() {
        io.ddd4j.ai.extension.agent.properties.AgentProperties properties =
                new io.ddd4j.ai.extension.agent.properties.AgentProperties();
        io.ddd4j.ai.extension.agent.properties.AgentProperties.SubagentSpec spec =
                new io.ddd4j.ai.extension.agent.properties.AgentProperties.SubagentSpec();
        spec.setName("researcher");
        spec.setDescription("does research");
        spec.setInlineAgentsBody("You are a researcher.");
        spec.setMaxIters(3);
        properties.getSubagents().add(spec);

        var declarations = AgentAutoConfiguration.parseSubagents(properties);

        assertThat(declarations).hasSize(1);
        assertThat(declarations.get(0).getName()).isEqualTo("researcher");
        assertThat(declarations.get(0).getDescription()).isEqualTo("does research");
        assertThat(declarations.get(0).getMaxIters()).isEqualTo(3);
    }

    @Test
    void parseSubagents_skipsBlankNames() {
        io.ddd4j.ai.extension.agent.properties.AgentProperties properties =
                new io.ddd4j.ai.extension.agent.properties.AgentProperties();
        io.ddd4j.ai.extension.agent.properties.AgentProperties.SubagentSpec blank =
                new io.ddd4j.ai.extension.agent.properties.AgentProperties.SubagentSpec();
        properties.getSubagents().add(blank);

        assertThat(AgentAutoConfiguration.parseSubagents(properties)).isEmpty();
    }

    @Test
    void localEndpointWithoutKeySupportsNativeAndSpringTools() {
        AgentTool local = mock(AgentTool.class);
        when(local.getName()).thenReturn("orders");
        when(local.getDescription()).thenReturn("query orders");
        when(local.getParameters()).thenReturn(java.util.Map.of("type", "object"));
        contextRunner.withPropertyValues("ddd4j.ai.agent.base-url=http://127.0.0.1:11434",
                        "ddd4j.ai.agent.model-name=local")
                .withBean(AgentTool.class, () -> local)
                .withBean(ToolCallback.class, AgentAutoConfigurationTest::stubCallback)
                .run(context -> {
                    assertThat(context).hasSingleBean(Model.class).hasSingleBean(AgentService.class)
                            .hasSingleBean(InMemoryAgentStateStore.class);
                    assertThat(context.getBean(Toolkit.class).getToolNames())
                            .contains("orders", "stub");
                });
    }

    @Test
    void directToolkitFactoryRemainsCallableWithOriginalSignature() {
        ObjectProvider<List<ToolCallback>> callbacks = new ObjectProvider<>() {
            @Override
            public List<ToolCallback> getObject() {
                return List.of(stubCallback());
            }
        };
        Toolkit toolkit = new AgentAutoConfiguration().agentscopeToolkit(callbacks);
        assertThat(toolkit.getToolNames()).containsExactly("stub");
    }

    @Test
    void rejectsMissingModelAndDuplicateNativeTool() {
        contextRunner.withPropertyValues("ddd4j.ai.agent.base-url=http://127.0.0.1:11434",
                        "ddd4j.ai.agent.model-name=")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage("ddd4j.ai.agent.model-name is required"));
        AgentTool local = mock(AgentTool.class);
        when(local.getName()).thenReturn("stub");
        contextRunner.withBean(AgentTool.class, () -> local)
                .withBean(ToolCallback.class, AgentAutoConfigurationTest::stubCallback)
                .run(context -> assertThat(context.getStartupFailure()).hasRootCauseMessage("Duplicate agent tool: stub"));
    }
}
