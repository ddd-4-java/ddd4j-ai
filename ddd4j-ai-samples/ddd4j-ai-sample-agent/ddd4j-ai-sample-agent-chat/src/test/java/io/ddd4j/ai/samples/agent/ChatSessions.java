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
// DDD4J 改编自 AgentScope Java agentscope-chat，变更见本模块 README。
package io.ddd4j.ai.samples.agent;

import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;

import java.nio.file.Path;
import java.util.List;

/** 每次运行独占临时工作目录，关闭 Shell、文件读写和持久化。 */
final class ChatSessions {

    private ChatSessions() {
    }

    static HarnessAgent create(Path workspace) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new DemoTools());
        toolkit.registerTool(new ListFindingsTool(List.of(
                new Finding("Checkout.java", 42, "high", "金额计算使用了浮点数", "改用 BigDecimal 并声明舍入规则"))));
        toolkit.registerTool(new DataAgentToolkit(List.of(
                new DataSource("sales", "订单明细", "每天更新的脱敏订单", "CSV", List.of("交易", "只读")),
                new DataSource("stock", "库存快照", "各仓库可用库存", "CSV", List.of("履约", "只读")))));
        toolkit.registerTool(new SessionFreshnessEvaluator(30));
        return HarnessAgent.builder()
                .name("DDD4J")
                .model(new DemoChatModel())
                .workspace(workspace.toAbsolutePath())
                .toolkit(toolkit)
                .disableShellTool()
                .disableFilesystemTools()
                .disableSubagents()
                .disableDynamicSubagents()
                .disableDynamicSkills()
                .disableDefaultWorkspaceSkills()
                .disableMemoryTools()
                .disableMemoryHooks()
                .disableToolsConfig()
                .disableWorkspaceContext()
                .disableAtPathExpansion()
                // 2.0.2 的默认状态库独立于 workspace，相同名称可能读到上次运行的消息。
                .stateStore(new InMemoryAgentStateStore())
                .maxIters(5)
                .build();
    }
}
