package io.ddd4j.ai.samples.tools;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.util.Assert;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/** 每次交互单独创建。认证身份来自启动端，不接受模型提供的租户或用户。 */
final class Actions {
    private final String actor;
    private final String tenant;
    private final AtomicInteger calls = new AtomicInteger();
    private final Map<String, String> readings = Map.of("杭州", "晴 23°C", "南京", "多云 19°C");
    private String pending;
    private boolean cancelled;

    Actions(String actor, String tenant) {
        Assert.hasText(actor, "缺少用户");
        Assert.hasText(tenant, "缺少租户");
        this.actor = actor;
        this.tenant = tenant;
    }

    private void trace(String name) {
        Assert.state(calls.incrementAndGet() <= 8, "超出本次工具调用预算");
        System.out.println("执行工具 " + name);
    }

    @Tool(description = "获取当前 UTC 时间")
    public String now() {
        trace("now");
        return Instant.now().toString();
    }

    @Tool(description = "查询本地样例观测站的历史天气，非实况")
    public String weather(@ToolParam(description = "杭州或南京") String city,
                          @ToolParam(description = "日期 2026-05-01") String day) {
        trace("weather");
        Assert.isTrue("2026-05-01".equals(day) && readings.containsKey(city), "没有该城市或日期的记录");
        return day + " " + city + " " + readings.get(city);
    }

    @Tool(description = "查当前用户订单的单价和件数")
    public String order(@ToolParam(description = "订单号") String id) {
        trace("order");
        check(id);
        return id + " 单价 19.95，数量 3，状态 " + (cancelled ? "已取消" : "待发货");
    }

    private void check(String id) {
        Assert.isTrue("east".equals(tenant) && "alice".equals(actor) && "E-21".equals(id), "无权查询此订单");
    }

    @Tool(description = "使用单价和数量精确计算总价，返回元")
    public String total(@ToolParam(description = "单价字符串，如 19.95") String price,
                        @ToolParam(description = "数量") int count) {
        trace("total");
        Assert.isTrue(count > 0 && count <= 10000 && price.matches("[0-9]{1,7}(\\.[0-9]{1,2})?"), "金额或数量错误");
        return new BigDecimal(price).multiply(BigDecimal.valueOf(count)).setScale(2).toPlainString();
    }

    @Tool(description = "只生成取消订单的预览，不能确认。必须等待人工决定。")
    public synchronized String request(@ToolParam(description = "订单号") String id) {
        trace("request");
        check(id);
        Assert.state(!cancelled && Objects.isNull(pending), "此订单已经取消或等待确认");
        pending = id;
        return "等待人工审批，当前订单尚未取消";
    }

    boolean applied() {
        return cancelled;
    }

    boolean waiting() {
        return Objects.nonNull(pending);
    }

    // 不暴露为模型工具。仅处理来自本地终端的当次决定。
    synchronized String decide(String choice) {
        Assert.state(waiting(), "无待办或已处理");
        String id = pending;
        pending = null;
        if (!"yes".equals(choice)) {
            return "已取消申请，未修改订单";
        }
        check(id);
        cancelled = true;
        return order(id);
    }
}
