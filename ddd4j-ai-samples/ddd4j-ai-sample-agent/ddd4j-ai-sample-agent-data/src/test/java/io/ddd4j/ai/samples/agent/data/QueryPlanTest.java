package io.ddd4j.ai.samples.agent.data;

import io.agentscope.core.agent.RuntimeContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryPlanTest {
    private final RuntimeContext session = RuntimeContext.builder().sessionId("session").build();
    private final DataAgentToolkit tools = new DataAgentToolkit();

    private Map<String, Object> plan() {
        return new HashMap<>(Map.of("dataset", "orders", "dimensions", List.of("product", "month"),
                "metrics", List.of("sales_amount", "refund_rate"), "limit", 10, "chart", "line",
                "filters", List.of(Map.of("field", "month", "operator", "EQ", "value", "2026-10")),
                "sort", List.of(Map.of("field", "refund_rate", "direction", "DESC"))));
    }

    @Test
    void onlyParametersCarryValuesAndTheChartIsBoundToTheSession() throws Exception {
        JsonNode result = parse(tools.run(session, plan()));
        assertThat(result.path("sql").asString()).contains("?").doesNotContain("2026-10");
        assertThat(result.path("rows").size()).isEqualTo(2);
        assertThat(result.at("/rows/0/product").asString()).isEqualTo("键盘");
        assertThat(result.at("/rows/0/refund_rate").asDouble()).isEqualTo(25);
        JsonNode again = parse(tools.redraw(session, "bar"));
        assertThat(again.path("rows")).isEqualTo(result.path("rows"));
        assertThat(again.path("chart").asString()).isEqualTo("bar");
        assertThatThrownBy(() -> tools.redraw(RuntimeContext.builder().sessionId("other").build(), "line"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.redraw(session, "evil")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exclusionsAndHotelBandsUseOnlyKnownValues() throws Exception {
        Map<String, Object> sales = Map.of("dataset", "orders", "dimensions", List.of("product"),
                "metrics", List.of("net_income"), "filters", List.of(Map.of("field", "refund", "operator", "EQ", "value", 0)));
        assertThat(tools.run(session, sales).toString()).contains("220", "150");
        Map<String, Object> hotels = Map.of("dataset", "hotels", "dimensions", List.of("price_band"),
                "metrics", List.of("avg_rating", "hotel_count"));
        JsonNode rows = parse(tools.run(session, hotels)).path("rows");
        int count = 0;
        for (JsonNode row : rows) {
            count += row.path("hotel_count").asInt();
        }
        assertThat(count).isEqualTo(6);
    }

    @Test
    void unsafeIdentifiersOperatorsLimitsAndExtraFieldsAreRejected() {
        for (Map.Entry<String, Object> value : Map.<String, Object>of("dataset", "users", "dimensions", List.of("month;DROP"),
                "metrics", List.of("order_id"), "filters", List.of(Map.of("field", "month", "operator", "LIKE", "value", "%")),
                "limit", 51, "sort", List.of(Map.of("field", "sales_amount", "direction", "DESC, 1")), "sql", "SELECT 1",
                "chart", "script").entrySet()) {
            Map<String, Object> bad = plan();
            bad.put(value.getKey(), value.getValue());
            assertThatThrownBy(() -> tools.run(session, bad)).as(value.getKey()).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private JsonNode parse(Map<String, Object> json) {
        return JsonMapper.builder().build().valueToTree(json);
    }
}
