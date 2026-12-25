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

import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.samples.agent.web.Assistant;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

import io.ddd4j.ai.samples.agent.hotel.HotelRepository;
import org.springframework.beans.factory.annotation.Value;

import java.io.IOException;
import java.util.List;

@Import(OrderTools.class)
@SpringBootApplication(scanBasePackages = "io.ddd4j.ai.samples.agent", proxyBeanMethods = false)
class ChatApplication implements Assistant {

    private final Object tools;

    ChatApplication(OrderTools orders, @Value("${sample.scene}") String scene,
                    @Value("${sample.hotels}") String hotelPath) throws IOException {
        tools = switch (scene) {
            case "order" -> orders;
            case "hotel" -> new HotelTools(new HotelRepository(hotelPath));
            default -> throw new IllegalArgumentException("CHAT_SCENE 仅允许 order 或 hotel");
        };
    }

    public static void main(String[] args) {
        SpringApplication.run(ChatApplication.class, args);
    }

    @Override
    public String title() {
        return tools instanceof HotelTools ? "酒店推荐助手" : "订单与配送助手";
    }

    @Override
    public String scope() {
        return tools instanceof HotelTools ? "hotel" : "";
    }

    @Override
    public String instructions() {
        if (tools instanceof HotelTools) {
            return "只根据工具结果推荐酒店，用户提出新条件时调用 search_hotels，criteria 为对象。"
                    + "例如查北京泳池酒店用 {\"city\":\"北京\",\"facilities\":[\"游泳池\"]}。"
                    + "追问只补充本轮字段，沿用前面的条件，用户明确重查时才重置。比较时调用 compare_hotels。"
                    + "未知价格不能当免费。按编号、价格、评分、设施解释推荐，空结果时询问用户要放宽哪个条件，不能虚构库存或距离。";
        }
        return OrderTools.INSTRUCTIONS;
    }

    @Override
    public List<String> examples() {
        if (tools instanceof HotelTools) {
            return List.of("帮我找北京有游泳池的酒店。", "价格控制在 500 元以内。", "再筛选评分 4.5 以上的。",
                    "比较这几家，哪家更适合带孩子？");
        }
        return List.of("查一下订单 DDD20260001 的物流和发货时效。",
                "查询订单 DDD20260002，为什么还没发货？",
                "我想查一笔订单，需要告诉你什么？");
    }

    @Override
    public void register(Toolkit toolkit) {
        toolkit.registerTool(tools);
    }
}
