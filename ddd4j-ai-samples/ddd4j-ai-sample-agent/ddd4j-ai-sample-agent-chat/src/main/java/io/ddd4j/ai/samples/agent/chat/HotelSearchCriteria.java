package io.ddd4j.ai.samples.agent.chat;

import io.ddd4j.ai.samples.agent.hotel.HotelRepository.Hotel;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 追问只覆盖本轮提供的条件，设施取并集。新查询必须显式 reset。 */
final class HotelSearchCriteria {
    private static final Set<String> KEYS = Set.of("city", "type", "subway", "facilities",
            "minPrice", "maxPrice", "minRating", "maxRating", "reset");
    private final Map<String, Object> fields;
    private final Set<String> facilities;

    HotelSearchCriteria(HotelSearchCriteria previous, Map<String, Object> patch) {
        if (Objects.isNull(patch) || !KEYS.containsAll(patch.keySet())
                || !(patch.getOrDefault("reset", false) instanceof Boolean)) {
            throw new IllegalArgumentException("酒店筛选参数不合法");
        }
        boolean reset = Objects.isNull(previous) || Boolean.TRUE.equals(patch.get("reset"));
        fields = reset ? new LinkedHashMap<>() : new LinkedHashMap<>(previous.fields);
        facilities = reset ? new LinkedHashSet<>() : new LinkedHashSet<>(previous.facilities);
        for (Map.Entry<String, Object> entry : patch.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            switch (key) {
                case "city", "type", "subway" -> fields.put(key, text(value));
                case "minPrice", "maxPrice", "minRating", "maxRating" -> {
                    if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())
                            || number.doubleValue() < 0 || number.doubleValue() > (key.endsWith("Rating") ? 5 : 1000000)) {
                        throw new IllegalArgumentException("价格须非负，评分在 0 到 5 之间");
                    }
                    fields.put(key, new BigDecimal(number.toString()));
                }
                case "facilities" -> {
                    if (!(value instanceof List<?> items) || items.isEmpty() || items.size() > 10) {
                        throw new IllegalArgumentException("请提供 1 至 10 项设施");
                    }
                    items.forEach(item -> facilities.add(text(item)));
                    if (facilities.size() > 10) {
                        throw new IllegalArgumentException("设施条件过多，请重置");
                    }
                    fields.put(key, List.copyOf(facilities));
                }
                default -> { /* reset 已在合并前处理 */ }
            }
        }
        for (String key : List.of("Price", "Rating")) {
            if (fields.containsKey("min" + key) && fields.containsKey("max" + key)
                    && bound("min" + key).compareTo(bound("max" + key)) > 0) {
                throw new IllegalArgumentException("筛选区间的下限不能高于上限");
            }
        }
    }

    private String text(Object value) {
        if (!(value instanceof String token) || !StringUtils.hasText(token) || token.length() > 60) {
            throw new IllegalArgumentException("条件须为 1 至 60 个字符");
        }
        return token.trim();
    }

    private BigDecimal bound(String key) {
        return (BigDecimal) fields.get(key);
    }

    private boolean within(String key, BigDecimal value) {
        if (!fields.containsKey("min" + key) && !fields.containsKey("max" + key)) {
            return true;
        }
        return value.signum() >= 0 && (!fields.containsKey("min" + key) || value.compareTo(bound("min" + key)) >= 0)
                && (!fields.containsKey("max" + key) || value.compareTo(bound("max" + key)) <= 0);
    }

    boolean matches(Hotel hotel) {
        return within("Price", hotel.getPrice()) && within("Rating", hotel.getRating())
                && hotel.getAddress().contains((String) fields.getOrDefault("city", ""))
                && hotel.getSubway().contains((String) fields.getOrDefault("subway", ""))
                && hotel.getType().equals(fields.getOrDefault("type", hotel.getType()))
                && facilities.stream().allMatch(requested -> hotel.getFacilities().stream()
                        .anyMatch(facility -> facility.contains(requested)));
    }

    Map<String, Object> fields() {
        return Map.copyOf(fields);
    }
}
