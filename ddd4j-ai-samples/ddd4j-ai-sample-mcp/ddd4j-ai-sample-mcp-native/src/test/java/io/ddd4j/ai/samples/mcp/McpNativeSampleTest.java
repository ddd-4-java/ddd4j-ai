package io.ddd4j.ai.samples.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.modern.client.McpModernToolFilter;
import org.springframework.util.ClassUtils;

import io.modelcontextprotocol.modern.McpSchema.Tool;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class McpNativeSampleTest {

    @Test
    void permitsReadToolsAndExcludesAgentRuntime() {
        ClassLoader loader = getClass().getClassLoader();
        assertThat(ClassUtils.isPresent("io.agentscope.core.ReActAgent", loader)).isFalse();
        assertThat(ClassUtils.isPresent("io.ddd4j.ai.extension.mcp.service.McpToolProvider", loader)).isFalse();
        McpModernToolFilter filter = new McpNativeApplication().businessTools();
        assertThat(filter.test(null, Tool.builder("order", Map.of("type", "object")).build())).isTrue();
        assertThat(filter.test(null, Tool.builder("echo", Map.of("type", "object")).build())).isFalse();
    }
}
