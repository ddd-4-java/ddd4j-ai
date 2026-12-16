package io.ddd4j.ai.samples.agent.hotel;

import lombok.Getter;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 客服和经营分析共用的只读酒店快照。只保留业务字段，不读取电话等联系方式。 */
public final class HotelRepository {
    private final Map<Integer, Hotel> hotels = new LinkedHashMap<>();

    /**
     * 仅启动配置可选择本地文件，模型不能指定路径。
     * @param configuredPath 空值时读取原创样例
     * @throws IOException 本地文件不可读
     */
    public HotelRepository(String configuredPath) throws IOException {
        try (InputStream input = open(configuredPath)) {
            JsonNode dataset = JsonMapper.builder().build().readTree(input);
            if (!dataset.isArray() || dataset.isEmpty() || dataset.size() > 10000) {
                throw new IllegalArgumentException("酒店数据应为 1 至 10000 行的数组");
            }
            for (JsonNode row : dataset) {
                Hotel hotel = new Hotel(row);
                if (Objects.nonNull(hotels.putIfAbsent(hotel.id, hotel))) {
                    throw new IllegalArgumentException("酒店编号重复");
                }
            }
        }
    }

    private InputStream open(String name) throws IOException {
        if (!StringUtils.hasText(name)) {
            return new ClassPathResource("sample-hotels.json").getInputStream();
        }
        Path path = Path.of(name);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 8 * 1024 * 1024) {
            throw new IllegalArgumentException("酒店文件必须是 8 MiB 以内的本地普通文件");
        }
        return Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
    }

    /** 加载酒店快照。
     * @return 按文件顺序排列的只读酒店资料
     */
    public List<Hotel> all() {
        return List.copyOf(hotels.values());
    }

    /** 按编号查找酒店。
     * @param id 数据来源提供的酒店编号
     * @return 对应酒店资料，找不到时拒绝使用猜测的编号
     */
    public Hotel find(int id) {
        Hotel result = hotels.get(id);
        if (Objects.isNull(result)) {
            throw new IllegalArgumentException("找不到该酒店编号");
        }
        return result;
    }

    /** 价格为负表示未知，禁止把未知价格计入预算或排序为最低价。 */
    @Getter
    public static final class Hotel {
        private final int id;
        private final String name;
        private final String address;
        private final String type;
        private final String subway;
        private final List<String> facilities;
        private final BigDecimal price;
        private final BigDecimal rating;

        private Hotel(JsonNode row) {
            JsonNode key = row.path("hotel_id");
            if (!key.isIntegralNumber() || !key.canConvertToInt() || key.asInt() < 0
                    || !row.path("price").isNumber() || !row.path("rating").isNumber()) {
                throw new IllegalArgumentException("酒店编号、价格或评分格式错误");
            }
            id = key.asInt();
            name = text(row, "name");
            type = text(row, "type");
            address = text(row, "address");
            subway = text(row, "subway");
            String amenities = text(row, "facilities").replaceFirst("^酒店提供的设施[:：]", "");
            facilities = List.of(StringUtils.tokenizeToStringArray(amenities, ";；"));
            price = row.path("price").decimalValue();
            rating = row.path("rating").decimalValue();
            if (rating.signum() < 0 || rating.compareTo(BigDecimal.valueOf(5)) > 0 || price.precision() > 12
                    || price.scale() < -8 || price.scale() > 2 || rating.scale() > 2 || rating.scale() < -2) {
                throw new IllegalArgumentException("酒店价格或评分超出有效范围");
            }
        }

        private String text(JsonNode row, String field) {
            JsonNode value = row.path(field);
            if (!value.isString() || !StringUtils.hasText(value.asString()) || value.asString().length() > 512) {
                throw new IllegalArgumentException("酒店字段缺失或过长 " + field);
            }
            return value.asString();
        }

        /** 生成可供推荐与对比的酒店卡片。
         * @return 适合交给模型和页面的资料，明确标识未知价格
         */
        public Map<String, Object> card() {
            return Map.of("id", id, "name", name, "type", type, "address", address, "subway", subway,
                    "facilities", facilities, "price", price.signum() < 0 ? "未知" : price, "rating", rating);
        }
    }
}
