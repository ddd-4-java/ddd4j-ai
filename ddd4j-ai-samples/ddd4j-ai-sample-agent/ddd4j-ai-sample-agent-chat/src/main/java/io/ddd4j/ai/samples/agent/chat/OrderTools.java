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
// DDD4J 基于 AgentScope Java agentscope-chat 改编，项目差异见 README。
package io.ddd4j.ai.samples.agent.chat;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** 从随包订单台账检索，模型决定查什么以及下一步参数。 */
@Component
public final class OrderTools {
    private final Properties rows = new Properties();

    OrderTools() throws IOException {
        try (Reader reader = new InputStreamReader(new ClassPathResource("orders.properties").getInputStream(),
                StandardCharsets.UTF_8)) {
            rows.load(reader);
        }
    }

    /**
     * 查询订单。
     * @param id 订单编号
     * @return 订单状态
     */
    @Tool(name = "query_order", description = "按订单号查询仓库、状态和物流号", readOnly = true)
    public String order(@ToolParam(name = "id", description = "订单编号") String id) {
        return rows.getProperty("order." + id, "未找到该订单，请核实编号");
    }

    /**
     * 查询物流。
     * @param number 物流编号
     * @return 物流进度
     */
    @Tool(name = "query_logistics", description = "使用订单返回的物流号查询配送进度", readOnly = true)
    public String shipping(@ToolParam(name = "number", description = "物流号") String number) {
        return rows.getProperty("logistics." + number, "暂无该物流单的记录");
    }

    /**
     * 查询仓库发货规则。
     * @param warehouse 仓库名
     * @return 发货时效
     */
    @Tool(name = "search_shipping_policy", description = "按仓库名查询发货规则和时效", readOnly = true)
    public String rules(@ToolParam(name = "warehouse", description = "仓库所在城市") String warehouse) {
        return rows.getProperty("policy." + warehouse.replace("仓", ""), "未知仓库，没有可用时效");
    }
}
