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
package io.ddd4j.ai.samples.agent;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import org.springframework.util.StringUtils;

import java.util.List;

/** 展示预置的评审结果，不访问仓库或发布评论。 */
public final class ListFindingsTool {
    private final List<Finding> findings;

    ListFindingsTool(List<Finding> findings) {
        this.findings = List.copyOf(findings);
    }

    /**
     * 列出当前评审中的问题和修复建议。
     *
     * @return 格式化的评审意见
     */
    @Tool(name = "list_findings", description = "列出本地评审意见", readOnly = true)
    public ToolResultBlock listFindings() {
        if (findings.isEmpty()) {
            return ToolResultBlock.text("当前没有评审意见。");
        }
        StringBuilder sb = new StringBuilder("共 " + findings.size() + " 条评审意见\n\n");
        for (Finding f : findings) {
            sb.append("- **[").append(f.getSeverity()).append("]** ");
            sb.append(f.getFile()).append(":").append(f.getStartLine()).append("\n");
            sb.append("  ").append(f.getDescription()).append("\n");
            if (StringUtils.hasText(f.getSuggestion())) {
                sb.append("  建议 ").append(f.getSuggestion()).append("\n");
            }
        }
        return ToolResultBlock.text(sb.toString().strip());
    }
}
