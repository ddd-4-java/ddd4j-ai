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

import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.samples.agent.web.Assistant;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.List;

@SpringBootApplication(scanBasePackages = "io.ddd4j.ai.samples.agent", proxyBeanMethods = false)
class DataApplication implements Assistant {

    private final DataAgentToolkit tools;

    DataApplication(DataAgentToolkit tools) {
        this.tools = tools;
    }

    public static void main(String[] args) {
        SpringApplication.run(DataApplication.class, args);
    }

    @Override
    public String title() {
        return "经营数据分析";
    }

    @Override
    public String instructions() {
        return "你是数据分析师。用工具获取真实统计结果，对比销售额和退款数据。简单单维度商品、月份或仓库汇总一律调用 run_sql_preview。数据按元统计，退款率为金额百分比。"
                + "多维度、筛选、排名或酒店问题用 run_query_plan，传入 plan 对象。订单月份为 2026-09 至 2026-11。"
                + "排除退款订单使用 refund EQ 0。仅换图调用 redraw_chart，改分组时保留前一轮筛选条件重新查询。"
                + "客户端已显示数据表和图表，直接用两三句话概括结论，不要重复表格，不得臆测因果。";
    }

    @Override
    public List<String> examples() {
        return List.of("按商品统计销售额和退款率，画图并给出结论。",
                "展示各月销售总额及趋势，指出下降月份。",
                "对比最近三个月各商品的销售额和退款率，按月份绘制折线图。",
                "排除退款订单后，各类商品的实际收入是多少？",
                "按酒店价格区间统计平均评分和酒店数量。",
                "有哪些数据表？查看订单表的结构和样本。");
    }

    @Override
    public void register(Toolkit toolkit) {
        toolkit.registerTool(tools);
    }
}
