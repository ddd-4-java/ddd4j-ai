package io.ddd4j.ai.extension.agent.autoconfigure;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.util.JsonUtils;
import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import org.springframework.beans.factory.ListableBeanFactory;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 仅面向应用级固定授权目录。执行仍通过 Ddd4j 重新解析可用工具与调用权限。 */
final class McpAgentTools implements AgentTool {

    private final ToolDefinition tool;
    private final McpToolProvider provider;

    private McpAgentTools(ToolDefinition tool, McpToolProvider provider) {
        this.tool = tool;
        this.provider = provider;
    }

    static void register(Toolkit toolkit, Set<String> names, ListableBeanFactory beans) {
        McpToolProvider provider = beans.getBean(McpToolProvider.class);
        Set<String> missing = new HashSet<>(names);
        for (ToolDefinition definition : provider.availableTools()) {
            if (!names.contains(definition.name())) {
                continue;
            }
            if (!missing.remove(definition.name()) || toolkit.getToolNames().contains(definition.name())) {
                throw new IllegalStateException("Duplicate agent tool: " + definition.name());
            }
            toolkit.registerAgentTool(new McpAgentTools(definition, provider));
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Unavailable MCP tools: " + missing);
        }
    }

    @Override
    public String getName() {
        return tool.name();
    }

    @Override
    public String getDescription() {
        return tool.description();
    }

    @Override
    public Map<String, Object> getParameters() {
        return tool.parameters();
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> {
            Object value = provider.invokeTool(getName(), Objects.requireNonNullElse(param.getInput(), Map.of()));
            String text = value instanceof String ? (String) value : JsonUtils.getJsonCodec().toJson(value);
            return ToolResultBlock.text(text);
        }).subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(error -> Mono.just(ToolResultBlock.error("MCP tool failed: " + getName())));
    }
}
