package io.ddd4j.ai.samples.agent.coding;

import java.util.Locale;

/** 启动配置只选择固定任务，不接受模型指定的文件名、验收命令或工作目录。 */
enum CodingTask {
    BUGFIX("PriceCalculator", "修复金额精度", "使用 BigDecimal.valueOf 计算并保留 double 返回值"),
    FEATURE("OrderDiscount", "订单满减", "实现按分计价的订单满减，注意门槛、封顶和非正数"),
    TEST("BoundaryCases", "生成边界测试", "对免运费服务补充测试，覆盖 99、100、101，找出预置的门槛缺陷"),
    REVIEW("ImportReader", "只读代码审查", "对每个问题用 add_finding 记录行号、原因和建议，再调用 list_findings 核对"),
    REFACTOR("ShippingPolicy", "重构免运费规则", "抽取一个独立方法拆分条件，保持原始行为"),
    DIAGNOSE("QuantityParser", "异常堆栈诊断", "先读取 stacktrace.txt，给出异常位置和原因，再提出满足注释契约的修复");

    final String className;
    final String title;
    final String goal;

    CodingTask(String className, String title, String goal) {
        this.className = className;
        this.title = title;
        this.goal = goal;
    }

    static CodingTask select(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }

    String source() {
        return className + ".java";
    }

    String suite() {
        return this == REVIEW ? "review-criteria.txt" : className + "Test.java";
    }

    String files() {
        return source() + " 和 " + suite() + (this == DIAGNOSE ? " 以及 stacktrace.txt" : "");
    }
}
