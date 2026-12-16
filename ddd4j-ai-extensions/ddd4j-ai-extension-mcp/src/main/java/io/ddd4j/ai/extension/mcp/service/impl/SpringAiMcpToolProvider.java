package io.ddd4j.ai.extension.mcp.service.impl;

import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import io.modelcontextprotocol.client.McpAsyncClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.ai.mcp.DefaultMcpToolNamePrefixGenerator;
import org.springframework.ai.mcp.McpConnectionInfo;
import org.springframework.ai.mcp.McpToolFilter;
import org.springframework.ai.mcp.McpToolNamePrefixGenerator;
import org.springframework.ai.mcp.modern.client.AsyncModernMcpConnection;
import org.springframework.ai.mcp.modern.client.McpModernConnectionInfo;
import org.springframework.ai.mcp.modern.client.McpModernToolFilter;
import org.springframework.ai.mcp.modern.client.McpModernToolNamePrefixGenerator;
import org.springframework.ai.mcp.modern.client.SyncModernMcpConnection;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.util.JsonHelper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * 直接复用 MCP SDK 返回的参数结构，避免 Spring AI 回调构建时加载与 AgentScope
 * 不兼容的 victools 5。客户端生命周期和请求作用域由 Spring AI 管理。
 *
 * @author ddd4j
 */
public class SpringAiMcpToolProvider implements McpToolProvider {

    private final List<?> clients;
    private final McpToolFilter filter;
    private final McpToolNamePrefixGenerator names;
    private final McpModernToolFilter modernFilter;
    private final McpModernToolNamePrefixGenerator modernNames;
    private final JsonHelper json = new JsonHelper();

    /**
     * 使用默认工具过滤与命名规则。
     *
     * @param mcpClientsProvider 现有调用方提供的 SDK 客户端列表
     */
    public SpringAiMcpToolProvider(ObjectProvider<List<Object>> mcpClientsProvider) {
        this(mcpClientsProvider.getIfAvailable(List::of), (info, tool) -> true, new DefaultMcpToolNamePrefixGenerator(),
                McpModernToolFilter.acceptAll(), McpModernToolNamePrefixGenerator.connectionPrefix());
    }

    /**
     * 使用 Starter 的客户端、连接、工具过滤与命名策略。
     *
     * @param clients Legacy 客户端与 Modern 连接
     * @param filter Legacy 工具可见范围
     * @param names Legacy 工具名称映射
     * @param modernFilter Modern 工具可见范围
     * @param modernNames Modern 工具名称映射
     */
    public SpringAiMcpToolProvider(List<?> clients, McpToolFilter filter, McpToolNamePrefixGenerator names,
                                   McpModernToolFilter modernFilter, McpModernToolNamePrefixGenerator modernNames) {
        this.clients = clients.stream().distinct().toList();
        this.filter = filter;
        this.names = names;
        this.modernFilter = modernFilter;
        this.modernNames = modernNames;
    }

    @Override
    public List<ToolDefinition> availableTools() {
        return catalog().values().stream().map(tool -> tool.definition).toList();
    }

    @Override
    public Object invokeTool(String name, Map<String, Object> arguments) {
        ResolvedTool tool = catalog().get(name);
        if (Objects.isNull(tool)) {
            throw new IllegalArgumentException("未知 MCP 工具 " + name);
        }
        return tool.call.apply(Objects.requireNonNullElse(arguments, Map.of()));
    }

    // Modern 连接按调用者解析，不能在单例中缓存客户端、身份或工具目录。
    private Map<String, ResolvedTool> catalog() {
        Map<String, ResolvedTool> tools = new LinkedHashMap<>();
        for (Object client : clients) {
            if (client instanceof McpSyncClient sync) {
                McpSchema.ListToolsResult result = sync.listTools();
                addLegacy(tools, new McpConnectionInfo(sync.getClientCapabilities(), sync.getClientInfo(),
                        sync.getCurrentInitializationResult()), result, sync::callTool);
            } else if (client instanceof McpAsyncClient async) {
                McpSchema.ListToolsResult result = await(async.listTools());
                addLegacy(tools, new McpConnectionInfo(async.getClientCapabilities(), async.getClientInfo(),
                        async.getCurrentInitializationResult()), result, request -> await(async.callTool(request)));
            } else if (client instanceof SyncModernMcpConnection connection) {
                io.modelcontextprotocol.modern.client.McpSyncClient sync = connection.client();
                addModern(tools, connection.info(), sync.listTools().list().tools(),
                        (tool, args) -> sync.tool(tool).arguments(args).call());
            } else if (client instanceof AsyncModernMcpConnection connection) {
                io.modelcontextprotocol.modern.client.McpAsyncClient async = connection.client();
                McpTransportContext caller = connection.transportContext();
                addModern(tools, connection.info(), await(async.listTools().list()
                                .contextWrite(context -> context.put(McpTransportContext.KEY, caller))).tools(),
                        (tool, args) -> await(async.tool(tool).arguments(args).call()
                                .contextWrite(context -> context.put(McpTransportContext.KEY, caller))));
            }
        }
        return tools;
    }

    private void addLegacy(Map<String, ResolvedTool> tools, McpConnectionInfo info, McpSchema.ListToolsResult result,
                           Function<McpSchema.CallToolRequest, McpSchema.CallToolResult> call) {
        for (McpSchema.Tool tool : result.tools()) {
            if (filter.test(info, tool)) {
                String name = names.prefixedToolName(info, tool);
                ToolDefinition definition = definition(name, tool.description(), tool.inputSchema());
                register(tools, definition, arguments -> {
                    McpSchema.CallToolResult reply = call.apply(McpSchema.CallToolRequest.builder(tool.name())
                            .arguments(arguments).build());
                    return response(definition, reply.isError(), reply.content(), reply.structuredContent());
                });
            }
        }
    }

    private void addModern(Map<String, ResolvedTool> tools, McpModernConnectionInfo info, List<Tool> listed,
                           BiFunction<Tool, Map<String, Object>, CallToolResult> call) {
        for (Tool tool : listed) {
            if (modernFilter.test(info, tool)) {
                String name = modernNames.prefixedToolName(info, tool);
                ToolDefinition definition = definition(name, tool.description(), tool.inputSchema());
                register(tools, definition, arguments -> {
                    CallToolResult reply = call.apply(tool, arguments);
                    return response(definition, reply.isError(), reply.content(), reply.structuredContent());
                });
            }
        }
    }

    private ToolDefinition definition(String name, String description, Map<String, Object> schema) {
        // 业务可能留存定义，执行时须以当前调用者重新检查可见性，不捕获发现时的客户端。
        return new ToolDefinition(name, StringUtils.hasText(description) ? description : name, schema,
                arguments -> invokeTool(name, arguments));
    }

    private static void register(Map<String, ResolvedTool> tools, ToolDefinition definition,
                                 Function<Map<String, Object>, Object> call) {
        if (Objects.nonNull(tools.putIfAbsent(definition.name(), new ResolvedTool(definition, call)))) {
            throw new IllegalStateException("MCP 工具名称冲突 " + definition.name());
        }
    }

    private static <T> T await(Mono<T> result) {
        return result.blockOptional().orElseThrow(() -> new IllegalStateException("MCP 客户端未返回结果"));
    }

    private String response(ToolDefinition tool, Boolean error, List<?> content, Object structured) {
        if (Boolean.TRUE.equals(error)) {
            DefaultToolDefinition definition = new DefaultToolDefinition(tool.name(), tool.description(),
                    json.toJson(tool.parameters()));
            throw new ToolExecutionException(definition, new IllegalStateException("MCP 工具执行失败 " + tool.name()));
        }
        return json.toJson(Objects.isNull(structured) ? content
                : Map.of("content", content, "structuredContent", structured));
    }

    private static final class ResolvedTool {

        private final ToolDefinition definition;
        private final Function<Map<String, Object>, Object> call;

        private ResolvedTool(ToolDefinition definition, Function<Map<String, Object>, Object> call) {
            this.definition = definition;
            this.call = call;
        }
    }
}
