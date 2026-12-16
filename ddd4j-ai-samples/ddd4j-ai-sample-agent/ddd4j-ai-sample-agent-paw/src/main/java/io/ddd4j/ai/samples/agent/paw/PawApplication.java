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
// DDD4J 基于 AgentScope Java agentscope-paw 改编，项目差异见 README。
package io.ddd4j.ai.samples.agent.paw;

import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.samples.agent.web.Assistant;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.List;

@SpringBootApplication(scanBasePackages = "io.ddd4j.ai.samples.agent", proxyBeanMethods = false)
class PawApplication implements Assistant {

    private final PawTools tools;

    PawApplication(PawTools tools) {
        this.tools = tools;
    }

    public static void main(String[] args) {
        SpringApplication.run(PawApplication.class, args);
    }

    @Override
    public String title() {
        return "个人工作助理";
    }

    @Override
    public String instructions() {
        return "你是本机个人助理。根据用户目标使用工作区、偏好记忆、任务和技能工具。回答偏好问题先调用 read_memory。整理报告先调用 read_memory、读取资料和对应技能。"
                + "周报定时用 schedule_weekly，里程碑用 schedule_reminder。修改或取消前先调 list_tasks 确认编号，"
                + "再调 update_task 或 cancel_task，不要通过重复创建修改。问最近执行结果用 task_history。"
                + "整理今天新增资料先查 today_documents，逐份读取。用户明确要求记住、创建任务或生成报告时调用相应建议工具，由用户最终确认。每次只提交一个建议。";
    }

    @Override
    public List<String> examples() {
        return List.of("请记住我的偏好，技术总结使用中文，优先用表格。",
                "读取工作区的项目资料和日报技能，按照我的偏好生成日报并提交保存预览。",
                "帮我创建一项每天 18:00 整理工作区资料的任务。",
                "每周五下午五点生成项目周报。", "以后周报改成每周四下午五点。", "取消之前创建的周报任务。",
                "查看最近几次定时任务的时间和结果。");
    }

    @Override
    public void register(Toolkit toolkit) {
        toolkit.registerTool(tools);
    }
}
