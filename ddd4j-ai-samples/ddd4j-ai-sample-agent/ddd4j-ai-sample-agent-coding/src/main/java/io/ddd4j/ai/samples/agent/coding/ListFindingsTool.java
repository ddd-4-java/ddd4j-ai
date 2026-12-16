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
// DDD4J 改编自 AgentScope Java agentscope-codingagent，变更见本模块 README。
package io.ddd4j.ai.samples.agent.coding;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import org.springframework.util.StringUtils;

import io.agentscope.core.agent.RuntimeContext;
import java.util.List;
import java.util.Map;

/** 列出当前会话中模型实际记录的问题。 */
public final class ListFindingsTool {
    private final Map<String, List<Finding>> findings;
    private final CodingTask task;

    ListFindingsTool(Map<String, List<Finding>> findings, CodingTask task) {
        this.task = task;
        this.findings = findings;
    }

    /**
     * 列出当前评审中的问题和修复建议。
     *
     * @param context 会话上下文
     * @return 格式化的评审意见
     */
    @Tool(name = "list_findings", description = "列出本地评审意见", readOnly = true)
    public ToolResultBlock listFindings(RuntimeContext context) {
        List<Finding> entries = findings.getOrDefault(context.getSessionId(), List.of());
        if (entries.isEmpty()) {
            return ToolResultBlock.text("当前没有评审意见。");
        }
        StringBuilder sb = new StringBuilder("共 " + entries.size() + " 条评审意见\n\n");
        for (Finding f : entries) {
            sb.append("- **[").append(f.getSeverity()).append("]** ");
            sb.append(f.getFile()).append(":").append(f.getStartLine()).append("\n");
            sb.append("  ").append(f.getDescription()).append("\n");
            if (StringUtils.hasText(f.getSuggestion())) {
                sb.append("  建议 ").append(f.getSuggestion()).append("\n");
            }
        }
        if (task == CodingTask.REVIEW) {
            // 验收规则在已打包的应用中，模型不能通过修改工作区内同名文件改变答案。
            boolean leak = entries.stream().anyMatch(f -> f.getStartLine() == 9
                    && f.getDescription().matches("(?is).*(资源|未关闭|泄漏|泄露|close|leak).*")
                    && f.getSuggestion().matches("(?is).*(关闭|try|close).*"));
            boolean npe = entries.stream().anyMatch(f -> f.getStartLine() == 10
                    && f.getDescription().matches("(?is).*(null|空指针|空文件|NPE).*")
                    && f.getSuggestion().matches("(?is).*(null|空|判断|检查|Optional).*"));
            sb.append("固定评审样例命中 ").append((leak ? 1 : 0) + (npe ? 1 : 0)).append("/2");
        }
        return ToolResultBlock.text(sb.toString().strip());
    }
}
