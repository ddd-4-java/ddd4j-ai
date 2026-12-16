package io.ddd4j.ai.samples.mcp;

import io.agentscope.core.model.Model;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpAgentSampleTest {

    @Test
    void onlyBusinessToolsReachTheRuntime(@TempDir Path home) {
        Toolkit toolkit = new Toolkit();
        register(toolkit, "local_order");
        try (HarnessAgent agent = new McpAgentApplication().agent(mock(Model.class), toolkit, home, new CallAudit())) {
            assertThat(agent.getToolkit().getToolNames()).containsExactly("local_order");
        }
        register(toolkit, "local_echo");
        assertThatThrownBy(() -> new McpAgentApplication().agent(mock(Model.class), toolkit, home, new CallAudit()))
                .isInstanceOf(IllegalStateException.class);
    }

    private static void register(Toolkit toolkit, String name) {
        AgentTool tool = mock(AgentTool.class);
        when(tool.getName()).thenReturn(name);
        toolkit.registerAgentTool(tool);
    }
}
