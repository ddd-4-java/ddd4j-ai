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

import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.samples.agent.web.Assistant;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.List;

@SpringBootApplication(scanBasePackages = "io.ddd4j.ai.samples.agent", proxyBeanMethods = false)
class CodingAgentApplication implements Assistant {

    private final CodingTools tools;

    CodingAgentApplication(CodingTools tools) {
        this.tools = tools;
    }

    public static void main(String[] args) {
        SpringApplication.run(CodingAgentApplication.class, args);
    }

    @Override
    public String title() {
        return "代码评审与修复 · " + tools.task().title;
    }

    @Override
    public String scope() {
        return tools.task() == CodingTask.BUGFIX ? "" : tools.task().name();
    }

    @Override
    public String instructions() {
        CodingTask task = tools.task();
        return "你是 Java 工程师。当前任务为 " + task.title + "。先实际读取 " + task.files() + "。"
                + task.goal + "。评审时用 add_finding 记录具体问题。禁止直接执行命令。"
                + (task == CodingTask.REVIEW ? "当前只有阅读和记录意见权限。"
                        : "需要修改时调用 propose_patch 建议替换 " + task.source() + "。必须在用户确认后才会应用并运行测试。");
    }

    @Override
    public List<String> examples() {
        CodingTask task = tools.task();
        return List.of("读取 " + task.files() + "，" + task.goal + (task == CodingTask.REVIEW ? "。" : "并提交补丁预览。"),
                "阅读 " + task.source() + "，记录一条具体的评审意见。",
                "列出本次会话已经记录的评审意见。");
    }

    @Override
    public void register(Toolkit toolkit) {
        toolkit.registerTool(tools);
        if (tools.task() == CodingTask.REVIEW) {
            toolkit.removeTool("propose_patch");
        }
        tools.registerReview(toolkit);
    }
}
