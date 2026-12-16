package io.ddd4j.ai.samples.mcp;

import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class McpApplicationTest {

    @Test
    void dispatchesOnlyDiscoveredToolsWithoutAnExternalServer() throws Exception {
        McpToolProvider provider = mock(McpToolProvider.class);
        Map<String, Object> schema = Map.of("type", "object", "required", List.of("message"),
                "properties", Map.of("message", Map.of("type", "string")), "additionalProperties", false);
        ToolDefinition echo = new ToolDefinition("local_echo", "回显", schema, args -> args.get("message"));
        when(provider.availableTools()).thenReturn(List.of(echo));
        McpSample sample = new McpSample(provider);
        assertThat(sample.availableTools()).extracting(ToolDefinition::name).containsExactly("local_echo");
        assertThat(sample.invoke("local_echo", Map.of("message", "订单-7"))).asString().contains("订单-7");
        assertThatThrownBy(() -> sample.invoke("unknown", Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sample.invoke("local_echo", Map.of("message", 7)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sample.invoke("local_echo", Map.of("message", "ok", "unexpected", "x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sample.invoke("local_echo", Map.of())).isInstanceOf(IllegalArgumentException.class);
        verify(provider, times(6)).availableTools();
        verifyNoMoreInteractions(provider);
    }
}
