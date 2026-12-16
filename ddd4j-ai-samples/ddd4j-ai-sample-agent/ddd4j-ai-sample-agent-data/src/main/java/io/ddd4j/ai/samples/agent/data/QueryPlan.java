package io.ddd4j.ai.samples.agent.data;

import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;

/** 只允许选择已授权的表达式。标识符、运算符、排序规则均来自常量，值全部绑定。 */
final class QueryPlan {
    private static final String AMOUNT = "CAST(amount AS DECIMAL(18,2))";
    private static final String REFUND = "CAST(refund AS DECIMAL(18,2))";
    private static final String RATE = "ROUND(100 * SUM(" + REFUND + ") / NULLIF(SUM(" + AMOUNT + "), 0), 2)";
    private static final String BAND = "CASE WHEN price < 400 THEN '1. 400元以下' "
            + "WHEN price <= 500 THEN '2. 400至500元' ELSE '3. 500元以上' END";
    private static final Map<String, String> ORDER_DIMENSIONS =
            Map.of("month", "period", "warehouse", "warehouse", "product", "product");
    private static final Map<String, String> ORDER_METRICS = Map.of(
            "sales_amount", "SUM(" + AMOUNT + ")", "refund_amount", "SUM(" + REFUND + ")",
            "refund_rate", RATE, "order_count", "COUNT(*)", "net_income", "SUM(" + AMOUNT + " - " + REFUND + ")");
    private static final Map<String, String> HOTEL_DIMENSIONS = Map.of("type", "hotel_type", "price_band", BAND);
    private static final Map<String, String> HOTEL_METRICS = Map.of("avg_price", "ROUND(AVG(price), 2)",
            "avg_rating", "ROUND(AVG(rating), 2)", "hotel_count", "COUNT(*)");
    private static final Map<String, String> ALLOWED_OPERATORS =
            Map.of("EQ", "=", "NE", "<>", "GT", ">", "LT", "<", "GTE", ">=", "LTE", "<=");
    private static final Set<String> FIELDS = Set.of("dataset", "dimensions", "metrics", "filters", "sort", "limit", "chart");

    final boolean hotels;
    final String sql;
    final List<Object> parameters = new ArrayList<>();
    final List<String> dimensions;
    final List<String> metrics;
    final String chart;

    QueryPlan(Map<String, Object> plan) {
        if (Objects.isNull(plan) || !FIELDS.containsAll(plan.keySet())) {
            throw new IllegalArgumentException("查询仅允许 dataset、dimensions、metrics、filters、sort、limit、chart");
        }
        hotels = "hotels".equals(plan.get("dataset"));
        if (!hotels && !"orders".equals(plan.get("dataset"))) {
            throw new IllegalArgumentException("只允许分析 orders 或 hotels");
        }
        chart = chartType(plan.getOrDefault("chart", "bar"));
        Map<String, String> groups = hotels ? HOTEL_DIMENSIONS : ORDER_DIMENSIONS;
        Map<String, String> sums = hotels ? HOTEL_METRICS : ORDER_METRICS;
        dimensions = selected(plan.get("dimensions"), groups, 3);
        metrics = selected(plan.get("metrics"), sums, 5);
        StringJoiner projection = new StringJoiner(", ");
        dimensions.forEach(key -> projection.add(groups.get(key) + " AS " + alias(key)));
        metrics.forEach(key -> projection.add(sums.get(key) + " AS " + alias(key)));
        String source = hotels
                ? "TABLE(hotel_type VARCHAR=?, price DECIMAL(18,2)=?, rating DECIMAL(4,2)=?)"
                : "CSVREAD('classpath:/data/orders.csv')";
        StringJoiner where = new StringJoiner(" AND ");
        if (hotels) {
            where.add("price >= 0");
        }
        for (Object item : list(plan.getOrDefault("filters", List.of()), 8)) {
            where.add(filter(item));
        }
        String order = sort(list(plan.getOrDefault("sort", List.of()), 4));
        Object limit = plan.getOrDefault("limit", 50);
        if (!(limit instanceof Integer rows) || rows < 1 || rows > 50) {
            throw new IllegalArgumentException("limit 必须为 1 至 50 的整数");
        }
        parameters.add(rows);
        sql = "SELECT " + projection + " FROM " + source + (where.length() > 0 ? " WHERE " + where : "")
                + " GROUP BY " + String.join(", ", dimensions.stream().map(groups::get).toList())
                + " ORDER BY " + order + " LIMIT ?";
    }

    static String chartType(Object value) {
        if (!"bar".equals(value) && !"line".equals(value)) {
            throw new IllegalArgumentException("图表类型仅允许 bar 或 line");
        }
        return value.toString();
    }

    private static List<?> list(Object value, int max) {
        if (!(value instanceof List<?> values) || values.size() > max) {
            throw new IllegalArgumentException("需要数组，最多 " + max + " 项");
        }
        return values;
    }

    private static List<String> selected(Object value, Map<String, String> permitted, int max) {
        Set<String> picked = new LinkedHashSet<>();
        for (Object candidate : list(value, max)) {
            if (!(candidate instanceof String field) || !permitted.containsKey(field) || !picked.add(field)) {
                throw new IllegalArgumentException("字段重复或未授权，可用字段 " + permitted.keySet());
            }
        }
        if (picked.isEmpty()) {
            throw new IllegalArgumentException("至少选择一个维度和一个指标");
        }
        return List.copyOf(picked);
    }

    private String filter(Object item) {
        if (!(item instanceof Map<?, ?> filter) || !filter.keySet().equals(Set.of("field", "operator", "value"))
                || !(filter.get("field") instanceof String field) || !(filter.get("operator") instanceof String operator)
                || !ALLOWED_OPERATORS.containsKey(operator)) {
            throw new IllegalArgumentException("过滤条件必须包含 field、operator、value，运算符仅支持 EQ/NE/GT/LT/GTE/LTE");
        }
        Object raw = filter.get("value");
        Map<String, String> numeric = hotels ? Map.of("price", "price", "rating", "rating")
                : Map.of("amount", AMOUNT, "refund", REFUND);
        String column = numeric.get(field);
        if (Objects.nonNull(column)) {
            if (!(raw instanceof Number value) || !Double.isFinite(value.doubleValue())
                    || value.doubleValue() < 0 || value.doubleValue() > ("rating".equals(field) ? 5 : 10000000)) {
                throw new IllegalArgumentException("金额或评分须为有效数字");
            }
            parameters.add(new BigDecimal(value.toString()));
        } else {
            column = (hotels ? HOTEL_DIMENSIONS : ORDER_DIMENSIONS).get(field);
            if (Objects.isNull(column) || !(raw instanceof String text) || !StringUtils.hasText(text) || text.length() > 60) {
                throw new IllegalArgumentException("过滤字段未授权或条件值不合法");
            }
            if ("month".equals(field)) {
                try {
                    YearMonth.parse(text);
                } catch (DateTimeParseException error) {
                    throw new IllegalArgumentException("月份应为 yyyy-MM");
                }
            }
            parameters.add(text);
        }
        return column + " " + ALLOWED_OPERATORS.get(operator) + " ?";
    }

    // month 在 H2 中为保留字。别名此前已由选择列表校验。
    private String alias(String field) {
        return "\"" + field + "\"";
    }

    private String sort(List<?> items) {
        StringJoiner order = new StringJoiner(", ");
        Set<String> ordered = new LinkedHashSet<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> entry) || !entry.keySet().equals(Set.of("field", "direction"))
                    || !(entry.get("field") instanceof String field) || !ordered.add(field)
                    || (!dimensions.contains(field) && !metrics.contains(field))
                    || !(entry.get("direction") instanceof String direction)
                    || !("ASC".equals(direction) || "DESC".equals(direction))) {
                throw new IllegalArgumentException("排序只允许已选字段和 ASC、DESC");
            }
            order.add(alias(field) + " " + direction);
        }
        dimensions.stream().filter(key -> !ordered.contains(key)).map(this::alias).forEach(order::add);
        return order.toString();
    }
}
