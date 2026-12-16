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
package io.ddd4j.ai.samples.agent.web;

import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;

import java.util.Map;
import java.util.Objects;

/** 将细粒度事件投影为浏览器所需的字段，不传输私有推理或原始协议载荷。 */
final class ChatItems {
    private ChatItems() {
    }

    static Map<String, String> from(AgentEvent event) {
        if (event instanceof TextBlockDeltaEvent text) {
            return item("text", "", text.getDelta());
        }
        if (event instanceof ToolCallStartEvent tool) {
            return item("call", tool.getToolCallName(), tool.getToolCallId());
        }
        if (event instanceof ToolCallDeltaEvent delta) {
            return item("args", delta.getToolCallName(), delta.getDelta());
        }
        if (event instanceof ToolResultTextDeltaEvent tool) {
            return item("output", tool.getToolCallName(), tool.getDelta());
        }
        if (event instanceof ToolResultEndEvent result) {
            return item("tool", result.getToolCallName(), String.valueOf(result.getState()));
        }
        if (event instanceof ModelCallEndEvent end && Objects.nonNull(end.getUsage())) {
            return item("usage", "tokens", String.valueOf(end.getUsage().getTotalTokens()));
        }
        if (event instanceof ExceedMaxItersEvent) {
            return item("error", "", "已达到工具迭代上限，请缩小任务范围");
        }
        if (event instanceof AgentResultEvent result && Objects.nonNull(result.getResult())) {
            return item("answer", "", result.getResult().getTextContent());
        }
        return Map.of();
    }

    static Map<String, String> item(String type, String name, String value) {
        return Map.of("type", type, "name", Objects.toString(name, ""), "value", Objects.toString(value, ""));
    }
}
