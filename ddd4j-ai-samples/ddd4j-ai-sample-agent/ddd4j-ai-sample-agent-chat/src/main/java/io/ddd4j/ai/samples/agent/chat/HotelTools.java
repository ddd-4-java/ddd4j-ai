package io.ddd4j.ai.samples.agent.chat;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.ddd4j.ai.samples.agent.hotel.HotelRepository;
import io.ddd4j.ai.samples.agent.hotel.HotelRepository.Hotel;
import org.springframework.util.ConcurrentLruCache;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** 酒店工具只能检索启动时加载的快照。条件以可信的运行时会话隔离。 */
public final class HotelTools {
    private final HotelRepository repository;
    private final ConcurrentLruCache<String, AtomicReference<HotelSearchCriteria>> sessions =
            new ConcurrentLruCache<>(256, key -> new AtomicReference<>());

    HotelTools(HotelRepository repository) {
        this.repository = repository;
    }

    /**
     * 查询资料。每次返回合并条件、完整命中数和评分最高的八家酒店。
     * @param context 可信会话
     * @param criteria 新条件
     * @return 结构化结果
     */
    @Tool(name = "search_hotels", description = "检索酒店，叠加前次条件。新需求才设 reset=true，价格与评分包含边界。", readOnly = true)
    public Map<String, Object> search(RuntimeContext context,
            @ToolParam(name = "criteria", description = "JSON对象，按需给出 city、type、subway、facilities 字符串数组、minPrice、maxPrice、minRating、maxRating、reset 布尔值")
            Map<String, Object> criteria) {
        HotelSearchCriteria filters = sessions.get(context.getSessionId())
                .updateAndGet(old -> new HotelSearchCriteria(old, criteria));
        List<Hotel> matches = repository.all().stream().filter(filters::matches)
                .sorted(Comparator.comparing(Hotel::getRating).reversed().thenComparingInt(Hotel::getId)).toList();
        return Map.of("criteria", filters.fields(), "total", matches.size(),
                "hotels", matches.stream().limit(8).map(Hotel::card).toList());
    }

    /** 查询单家酒店的详细资料。
     * @param id 酒店编号
     * @return 对应的完整卡片
     */
    @Tool(name = "get_hotel_detail", description = "根据检索结果里的酒店编号查详情", readOnly = true)
    public Map<String, Object> detail(@ToolParam(name = "id", description = "酒店数字编号") int id) {
        return Map.of("hotels", List.of(repository.find(id).card()));
    }

    /** 核对多家酒店是否符合当前条件并返回对比资料。
     * @param context 可信会话
     * @param ids 候选编号
     * @return 候选酒店对比资料
     */
    @Tool(name = "compare_hotels", description = "对比当前条件下 2 至 5 家酒店的价格、评分、设施和地铁信息", readOnly = true)
    public Map<String, Object> compare(RuntimeContext context,
            @ToolParam(name = "ids", description = "酒店编号数组，来自检索结果") List<Integer> ids) {
        HotelSearchCriteria current = sessions.get(context.getSessionId()).get();
        if (Objects.isNull(ids) || ids.size() < 2 || ids.size() > 5 || new HashSet<>(ids).size() != ids.size()) {
            throw new IllegalArgumentException("请提供 2 至 5 个不同的酒店编号");
        }
        List<Hotel> selected = ids.stream().map(repository::find).toList();
        if (Objects.nonNull(current) && !selected.stream().allMatch(current::matches)) {
            throw new IllegalArgumentException("候选项不符合当前筛选条件");
        }
        return Map.of("hotels", selected.stream().map(Hotel::card).toList());
    }

    /** 按地铁站名追加筛选。
     * @param context 可信会话
     * @param station 地铁站名称或关键词
     * @return 检索结果
     */
    @Tool(name = "find_near_subway", description = "按地铁站名称或关键词筛选，沿用已知条件", readOnly = true)
    public Map<String, Object> subway(RuntimeContext context, @ToolParam(name = "station", description = "地铁站名") String station) {
        return search(context, Map.of("subway", station));
    }

    /** 按设施追加筛选。
     * @param context 可信会话
     * @param facilities 设施列表
     * @return 检索结果
     */
    @Tool(name = "search_by_facilities", description = "按设施筛选，每一项都必须具备，沿用已知条件", readOnly = true)
    public Map<String, Object> byFacilities(RuntimeContext context,
            @ToolParam(name = "facilities", description = "设施数组，如游泳池、健身房") List<String> facilities) {
        return search(context, Map.of("facilities", facilities));
    }
}
