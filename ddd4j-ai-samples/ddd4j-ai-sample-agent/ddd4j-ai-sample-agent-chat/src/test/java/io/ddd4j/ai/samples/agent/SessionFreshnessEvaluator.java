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
// DDD4J 改编自 AgentScope Java agentscope-paw，变更见本模块 README。
package io.ddd4j.ai.samples.agent;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

/** Paw 空闲策略，正好到达界限仍可继续原会话。 */
public final class SessionFreshnessEvaluator {
    private final int idleMinutes;

    SessionFreshnessEvaluator(int idleMinutes) {
        if (idleMinutes <= 0) {
            throw new IllegalArgumentException("会话空闲上限必须为正数");
        }
        this.idleMinutes = idleMinutes;
    }

    /**
     * 根据距上次交互的时间决定是否延续上下文。
     *
     * @param minutes 空闲分钟数
     * @return 会话处理建议
     */
    @Tool(name = "session_freshness", description = "按空闲时长判断能否复用会话", readOnly = true)
    public ToolResultBlock evaluate(@ToolParam(name = "minutes", description = "空闲分钟数") int minutes) {
        if (minutes < 0) {
            throw new IllegalArgumentException("空闲时长不能为负数");
        }
        return ToolResultBlock.text(minutes > idleMinutes ? "新会话" : "沿用会话");
    }
}
