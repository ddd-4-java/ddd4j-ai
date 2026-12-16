package io.ddd4j.ai.samples.mcp;

import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import io.modelcontextprotocol.json.McpJsonDefaults;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * mcp 模型上下文组件使用示例：工具注册表查询与工具调用。
 *
 * <p>前提：业务服务引入 {@code spring-ai-starter-mcp-client} 与 MCP Server 连接配置
 * （参考 Spring AI MCP 文档），再引入 {@code ddd4j-ai-extension-mcp}。
 *
 * @author ddd4j
 */
@Component
public class McpSample {

    private final McpToolProvider toolProvider;

    /**
     * 构造 McpSample。
     *
     * @param toolProvider 工具提供者
     */
    public McpSample(McpToolProvider toolProvider) {
        this.toolProvider = toolProvider;
    }

    /**
     * 列出全部可用 MCP 工具（供 LLM 提示词注入 / 诊断）。
     *
     * @return 结果列表
     */
    public List<ToolDefinition> availableTools() {
        return toolProvider.availableTools();
    }

    /**
     * 调用指定工具并返回执行结果。
     *
     * @param toolName 工具名称
     * @param arguments 工具入参
     * @return 执行结果
     * @throws Exception 执行过程中出现异常时抛出
     */
    public Object invoke(String toolName, Map<String, Object> arguments) throws Exception {
        ToolDefinition tool = definition(toolName);
        if (!McpJsonDefaults.getSchemaValidator().validate(tool.parameters(), arguments).valid()) {
            throw new IllegalArgumentException("参数不符合工具定义");
        }
        // 执行器在调用时通过 Ddd4j 重新解析权限，不留存调用者的工具目录。
        return tool.executor().execute(arguments);
    }

    ToolDefinition definition(String name) {
        return availableTools().stream().filter(tool -> tool.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知 MCP 工具"));
    }
}
