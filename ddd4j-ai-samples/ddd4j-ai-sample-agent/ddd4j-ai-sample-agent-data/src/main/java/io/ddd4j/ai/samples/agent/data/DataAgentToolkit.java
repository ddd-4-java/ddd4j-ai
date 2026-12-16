/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// DDD4J 基于 AgentScope Java agentscope-dataagent 改编，项目差异见 README。
package io.ddd4j.ai.samples.agent.data;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.PreparedStatement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import io.agentscope.core.agent.RuntimeContext;
import io.ddd4j.ai.samples.agent.hotel.HotelRepository;
import io.ddd4j.ai.samples.agent.hotel.HotelRepository.Hotel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.ConcurrentLruCache;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.util.JsonUtils;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** 只读查询本地经营和酒店快照，不接收模型生成的 SQL 或任意文件地址。 */
@Component
public final class DataAgentToolkit {
    private final DataSourceRegistry registry = new InMemoryDataSourceRegistry(List.of(
            new DataSource("orders", "订单", "order_id,customer_id,product,period,warehouse,amount,refund", "CSV", List.of("只读")),
            new DataSource("customers", "客户", "customer_id,tier", "CSV", List.of("只读")),
            new DataSource("products", "商品", "product_id,product", "CSV", List.of("只读")),
            new DataSource("order_items", "明细", "order_id,product_id,quantity", "CSV", List.of("只读")),
            new DataSource("payments", "实付", "order_id,amount", "CSV", List.of("只读")),
            new DataSource("refunds", "退款", "order_id,refund", "CSV", List.of("只读")),
            new DataSource("hotels", "酒店", "type,price,rating", "JSON", List.of("只读", "只统计已知价格")),
            new DataSource("inventory", "库存", "product,stock", "CSV", List.of("只读"))));

    private final ConcurrentLruCache<String, AtomicReference<Map<String, Object>>> last =
            new ConcurrentLruCache<>(256, key -> new AtomicReference<>());
    private final String[] hotelTypes;
    private final BigDecimal[] hotelPrices;
    private final BigDecimal[] hotelRatings;

    DataAgentToolkit() {
        this("");
    }

    @Autowired
    DataAgentToolkit(@Value("${sample.hotels}") String path) {
        try {
            List<Hotel> hotels = new HotelRepository(path).all();
            hotelTypes = hotels.stream().map(Hotel::getType).toArray(String[]::new);
            hotelPrices = hotels.stream().map(Hotel::getPrice).toArray(BigDecimal[]::new);
            hotelRatings = hotels.stream().map(Hotel::getRating).toArray(BigDecimal[]::new);
        } catch (IOException error) {
            throw new UncheckedIOException("无法读取酒店快照", error);
        }
    }

    /**
     * 获取可用的数据源及字段。
     * @return 可用的数据源及字段
     */
    @Tool(name = "list_data_sources", description = "列出只读经营、酒店数据集、用途与字段", readOnly = true)
    public String listDataSources() {
        List<DataSource> all = registry.list();
        if (all.isEmpty()) {
            return "没有可用数据集";
        }
        StringBuilder sb = new StringBuilder();
        for (DataSource ds : all) {
            sb.append(ds.id()).append(" | ").append(ds.kind()).append(" | ").append(ds.label());
            if (StringUtils.hasText(ds.description())) {
                sb.append(" — ").append(ds.description());
            }
            if (!ds.tags().isEmpty()) {
                sb.append(" (").append(String.join(",", ds.tags())).append(")");
            }
            sb.append('\n');
        }
        return sb.toString().stripTrailing();
    }

    /**
     * 读取表的实际字段与前三行样本。
     * @param table 已注册表名
     * @return 结构与样本
     * @throws SQLException 查询失败
     */
    @Tool(name = "describe_table", description = "查看已登记数据表的列和三行真实样本", readOnly = true)
    public String describeTable(@ToolParam(name = "table", description = "数据表名，如 orders") String table)
            throws SQLException {
        DataSource source = registry.findById(table).orElseThrow(() -> new IllegalArgumentException("未知数据表"));
        boolean hotels = "hotels".equals(source.id());
        String sql = hotels ? "SELECT hotel_type AS type, price, rating FROM "
                + "TABLE(hotel_type VARCHAR=?, price DECIMAL(18,2)=?, rating DECIMAL(4,2)=?) WHERE price >= 0 LIMIT 3"
                : "SELECT * FROM CSVREAD('classpath:/data/" + source.id() + ".csv') LIMIT 3";
        return JsonUtils.getJsonCodec().toJson(Map.of("sql", sql, "rows", execute(sql, List.of(), hotels)));
    }

    /**
     * 保留原始单维度入口和原始字段名称，支持后续重新绘图。
     * @param context 可信会话
     * @param dimension product、month 或 warehouse
     * @return 查询、统计结果及图表数据
     * @throws SQLException 查询失败
     */
    @Tool(name = "run_sql_preview", description = "按单一商品、月份或仓库维度同时汇总销售额、退款金额、退款率并绘图", readOnly = true)
    public ToolResultBlock report(RuntimeContext context,
            @ToolParam(name = "dimension", description = "只能是 product、month 或 warehouse") String dimension)
            throws SQLException {
        return ToolResultBlock.text(JsonUtils.getJsonCodec().toJson(remember(context, preview(dimension))));
    }

    String query(String dimension) throws SQLException {
        return JsonUtils.getJsonCodec().toJson(preview(dimension));
    }

    private Map<String, Object> preview(String dimension) throws SQLException {
        String column = switch (dimension) {
            case "product" -> "product";
            case "month" -> "period";
            case "warehouse" -> "warehouse";
            default -> throw new IllegalArgumentException("不支持的维度");
        };
        String sql = "SELECT " + column + " AS label, SUM(CAST(amount AS DECIMAL(18,2))) AS sales, "
                + "SUM(CAST(refund AS DECIMAL(18,2))) AS refunds, "
                + "ROUND(100 * SUM(CAST(refund AS DECIMAL(18,2))) / NULLIF(SUM(CAST(amount AS DECIMAL(18,2))), 0), 2) AS refund_pct "
                + "FROM CSVREAD('classpath:/data/orders.csv') GROUP BY " + column
                + ("period".equals(column) ? " ORDER BY label" : " ORDER BY sales DESC, label");
        return Map.of("sql", sql, "rows", execute(sql, List.of(), false), "chart", "bar", "dimensions", List.of("label"),
                "metrics", List.of("sales", "refunds", "refund_pct"));
    }

    /**
     * 按受限计划执行只读查询。
     * @param context 可信会话
     * @param plan 受约束的统计请求
     * @return 实际使用的 SQL、绑定值、结果和绘图字段
     * @throws SQLException 查询失败
     */
    @Tool(name = "run_query_plan", description = "多维、筛选、排序或酒店分析。orders 维度 product/month/warehouse，指标 "
            + "sales_amount/refund_amount/refund_rate/net_income/order_count，另可过滤 amount/refund。"
            + "hotels 维度 price_band/type，指标 avg_price/avg_rating/hotel_count，另可过滤 price/rating。", readOnly = true)
    public Map<String, Object> run(RuntimeContext context,
            @ToolParam(name = "plan", description = "JSON对象，必填 dataset 和字符串数组 dimensions、metrics。可选 "
                    + "filters 数组元素为 field/operator(EQ,NE,GT,LT,GTE,LTE)/value，sort 数组元素为 field/direction(ASC,DESC)，"
                    + "limit 为 1 至 50，chart 为 bar 或 line") Map<String, Object> plan) throws SQLException {
        QueryPlan query = new QueryPlan(plan);
        List<Map<String, Object>> rows = execute(query.sql, query.parameters, query.hotels);
        return remember(context, Map.of("sql", query.sql, "parameters", query.parameters,
                "dimensions", query.dimensions, "metrics", query.metrics, "chart", query.chart, "rows", rows));
    }

    /**
     * 单纯换图时只用上次真实结果，不接收模型编造的数据。
     * @param context 可信会话
     * @param chart 图表样式
     * @return 原数据与新图表样式
     */
    @Tool(name = "redraw_chart", description = "只对本会话上次成功的结果换图。改变分组或筛选条件需重新运行查询", readOnly = true)
    public Map<String, Object> redraw(RuntimeContext context,
            @ToolParam(name = "chart", description = "line 折线图或 bar 柱状图") String chart) {
        Map<String, Object> result = last.get(context.getSessionId()).get();
        if (Objects.isNull(result)) {
            throw new IllegalArgumentException("当前会话还没有查询结果，请先查询");
        }
        Map<String, Object> copy = new LinkedHashMap<>(result);
        copy.put("chart", QueryPlan.chartType(chart));
        return copy;
    }

    private Map<String, Object> remember(RuntimeContext context, Map<String, Object> result) {
        last.get(context.getSessionId()).set(result);
        return result;
    }

    private List<Map<String, Object>> execute(String sql, List<Object> parameters, boolean hotels) throws SQLException {
        // 每个请求独享只读查询所用的内存连接。酒店数据作为三个数组传入，文件路径不会进入 SQL。
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:");
        try (Connection db = source.getConnection();
             PreparedStatement statement = db.prepareStatement(sql)) {
            int index = 1;
            if (hotels) {
                statement.setArray(index++, db.createArrayOf("VARCHAR", hotelTypes));
                statement.setArray(index++, db.createArrayOf("DECIMAL", hotelPrices));
                statement.setArray(index++, db.createArrayOf("DECIMAL", hotelRatings));
            }
            for (Object parameter : parameters) {
                statement.setObject(index++, parameter);
            }
            statement.setMaxRows(50);
            statement.setQueryTimeout(3);
            try (ResultSet result = statement.executeQuery()) {
                List<Map<String, Object>> rows = new ArrayList<>();
                ResultSetMetaData meta = result.getMetaData();
                while (result.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        row.put(meta.getColumnLabel(i).toLowerCase(Locale.ROOT), result.getObject(i));
                    }
                    rows.add(row);
                }
                return rows;
            }
        }
    }
}
