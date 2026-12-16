package io.ddd4j.ai.samples.agent.chat;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.samples.agent.hotel.HotelRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HotelToolsTest {
    private final RuntimeContext first = RuntimeContext.builder().sessionId("first").build();
    private final RuntimeContext other = RuntimeContext.builder().sessionId("other").build();

    @Test
    void criteriaAccumulateInOneSessionAndUnknownPricesNeverMeetPriceBounds() throws Exception {
        HotelTools tools = new HotelTools(new HotelRepository(""));
        assertThat(total(tools.byFacilities(first, List.of("游泳池")))).isEqualTo(5);
        assertThat(total(tools.search(first, Map.of("maxPrice", 500)))).isEqualTo(3);
        assertThat(total(tools.search(first, Map.of("minRating", 4.5)))).isEqualTo(2);
        assertThat(tools.compare(first, List.of(101, 102)).toString()).contains("儿童乐园", "亲子房");
        assertThatThrownBy(() -> tools.compare(first, List.of(101, 103))).isInstanceOf(IllegalArgumentException.class);
        assertThat(tools.detail(104).toString()).contains("未知");
        assertThat(total(tools.search(other, Map.of("type", "经济型")))).isPositive();
        assertThat(total(tools.subway(first, "玉泉站"))).isEqualTo(1);
        assertThat(total(tools.search(first, Map.of("facilities", List.of("高尔夫球场"))))).isZero();
        assertThat(total(tools.search(first, Map.of("reset", true, "maxPrice", 500, "minPrice", 500)))).isEqualTo(1);
        assertThatThrownBy(() -> tools.search(first, Map.of("minPrice", 501))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.search(first, Map.of("minRating", 6))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.search(first, Map.of("unknown", "字段"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.search(first, Map.of("facilities", List.of("")))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.detail(999)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyHotelToolsAreSentToHotelModelAndInvalidDataFailsClosed(@TempDir Path dir) throws Exception {
        Toolkit toolkit = new Toolkit();
        new ChatApplication(new OrderTools(), "hotel", "").register(toolkit);
        assertThat(toolkit.getToolNames()).containsExactlyInAnyOrder("search_hotels", "get_hotel_detail", "compare_hotels",
                "find_near_subway", "search_by_facilities");
        assertThatThrownBy(() -> new ChatApplication(new OrderTools(), "missing", "")).isInstanceOf(IllegalArgumentException.class);
        Path data = Files.writeString(dir.resolve("bad.json"), "[{}]");
        assertThatThrownBy(() -> new HotelRepository(data.toString())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HOTEL_DATA_PATH", matches = ".+")
    void optedInDatasetMatchesDeterministicBusinessRules() throws Exception {
        HotelRepository hotels = new HotelRepository(System.getenv("HOTEL_DATA_PATH"));
        assertThat(hotels.all()).hasSize(1133);
        HotelTools tools = new HotelTools(hotels);
        assertThat(total(tools.byFacilities(first, List.of("游泳池")))).isEqualTo(154);
        assertThat(total(tools.search(first, Map.of("maxPrice", 500)))).isEqualTo(13);
        assertThat(total(tools.search(other, Map.of("maxPrice", 500)))).isEqualTo(619);
        assertThat(total(tools.search(other, Map.of("minPrice", 400)))).isEqualTo(130);
        assertThat(total(tools.search(other, Map.of("minRating", 4.5)))).isEqualTo(47);
    }

    private int total(Map<String, Object> content) {
        return (int) content.get("total");
    }
}
