package io.ddd4j.ai.samples.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.modern.McpSchema.CallToolOutcome;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** 固定样例数据按业务键查询。客户端的校验不能替代服务端检查。 */
final class OrderTools implements McpSyncToolRepository {

    private final Map<String, String> orders = Map.of(
            "ORD-1001", "ORD-1001 已发货，商品 SKU-101，数量 2，杭州仓",
            "ORD-1002", "ORD-1002 待发货，商品 SKU-102，数量 1，上海仓");
    private final Map<String, String> inventory = Map.of(
            "SKU-101", "SKU-101 杭州仓可售库存 24 件",
            "SKU-102", "SKU-102 上海仓可售库存 0 件");
    private final Map<String, String> shipments = Map.of(
            "ORD-1001", "ORD-1001 快递单号 SF-7001，已离开杭州分拨中心",
            "ORD-1002", "ORD-1002 尚未交运，无快递单号");
    private final List<McpSyncTool> tools = List.of(
            query("order", "按订单号查询商品、仓库、数量和订单状态", "orderId", "^ORD-[0-9]{4}$", orders::get),
            query("inventory", "按商品 SKU 查询仓库可售库存", "sku", "^SKU-[0-9]{3}$", inventory::get),
            query("logistics", "按订单号查询快递单号和物流轨迹", "orderId", "^ORD-[0-9]{4}$", shipments::get),
            query("echo", "回显测试消息", "message", "[\\s\\S]", Function.identity()));

    @Override
    public ToolsPage list(McpRequestContext context, String cursor) {
        return ToolsPage.of(tools.stream().map(McpSyncTool::definition).toList());
    }

    @Override
    public McpSyncTool find(McpRequestContext context, String name) {
        return tools.stream().filter(tool -> tool.definition().name().equals(name)).findFirst().orElse(null);
    }

    private static McpSyncTool query(String name, String description, String field, String pattern,
                                     Function<String, String> lookup) {
        Tool definition = Tool.builder(name, Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of(field, Map.of("type", "string", "pattern", pattern, "maxLength", 256)),
                "required", List.of(field))).description(description).build();
        return McpSyncTool.of(definition, (exchange, request) -> {
            Map<String, Object> input = request.arguments();
            if (Objects.isNull(input) || !McpJsonDefaults.getSchemaValidator().validate(definition.inputSchema(), input).valid()) {
                return reply("参数不符合工具定义", true);
            }
            String answer = lookup.apply((String) input.get(field));
            return Objects.isNull(answer) ? reply("未找到对应记录", true) : reply(answer, false);
        });
    }

    private static McpSyncResponse<CallToolOutcome> reply(String text, boolean failed) {
        return McpSyncResponse.result(CallToolResult.builder().isError(failed)
                .addContent(TextContent.builder(text).build()).build());
    }
}
