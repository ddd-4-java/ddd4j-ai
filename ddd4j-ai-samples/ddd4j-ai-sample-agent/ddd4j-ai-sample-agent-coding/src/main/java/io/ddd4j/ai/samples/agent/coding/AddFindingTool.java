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
// DDD4J 基于 AgentScope Java agentscope-codingagent 改编，项目差异见 README。
package io.ddd4j.ai.samples.agent.coding;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** 评审意见只保存在本次服务进程的会话内，不向代码托管平台发布。 */
public final class AddFindingTool {
    private final Map<String, List<Finding>> findings;
    private final CodingTask task;

    AddFindingTool(Map<String, List<Finding>> findings, CodingTask task) {
        this.task = task;
        this.findings = findings;
    }

    /**
     * 记录模型评审的发现。
     * @param context 会话上下文
     * @param severity 严重级别
     * @param file 文件名
     * @param startLine 起始行
     * @param description 问题
     * @param suggestion 修复建议
     * @return 已记录的文件与行号
     */
    @Tool(name = "add_finding", description = "将实际阅读源码后发现的问题和建议写入本次会话的评审列表")
    public String addFinding(RuntimeContext context,
            @ToolParam(name = "severity", description = "low, medium, high") String severity,
            @ToolParam(name = "file", description = "源文件名") String file,
            @ToolParam(name = "start_line", description = "行号，从 1 开始") int startLine,
            @ToolParam(name = "description", description = "问题描述") String description,
            @ToolParam(name = "suggestion", description = "建议") String suggestion) {
        if (!task.source().equals(file) || startLine < 1 || startLine > 16384
                || !StringUtils.hasText(description) || !StringUtils.hasText(suggestion)
                || description.length() > 2000 || suggestion.length() > 2000
                || !List.of("low", "medium", "high").contains(severity)) {
            throw new IllegalArgumentException("请使用当前源文件、正整数行号、有效级别和具体原因、建议");
        }
        Finding finding = new Finding(file, startLine, severity, description, suggestion);
        findings.computeIfAbsent(context.getSessionId(), key -> new CopyOnWriteArrayList<>()).add(finding);
        return "Finding added: " + severity + " " + file + ":" + startLine;
    }
}
