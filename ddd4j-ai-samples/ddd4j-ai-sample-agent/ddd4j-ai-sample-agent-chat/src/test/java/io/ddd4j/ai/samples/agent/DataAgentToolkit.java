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
// DDD4J 改编自 AgentScope Java agentscope-dataagent，变更见本模块 README。
package io.ddd4j.ai.samples.agent;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import org.springframework.util.StringUtils;

import java.util.List;

/** 仅返回允许公开的目录信息，数据源连接与 SQL 执行不在该工具内。 */
public final class DataAgentToolkit {
    private final List<DataSource> sources;

    DataAgentToolkit(List<DataSource> sources) {
        this.sources = List.copyOf(sources);
    }

    /**
     * 列出可选数据源及标签。
     *
     * @return 可供智能体选择的数据目录
     */
    @Tool(name = "list_data_sources", description = "列出已配置的数据源", readOnly = true)
    public ToolResultBlock listDataSources() {
        if (sources.isEmpty()) {
            return ToolResultBlock.text("没有可用的数据源");
        }
        StringBuilder sb = new StringBuilder();
        for (DataSource ds : sources) {
            sb.append(ds.id()).append(" | ").append(ds.kind()).append(" | ").append(ds.label());
            if (StringUtils.hasText(ds.description())) {
                sb.append(" — ").append(ds.description());
            }
            if (!ds.tags().isEmpty()) {
                sb.append(" (").append(String.join(",", ds.tags())).append(")");
            }
            sb.append('\n');
        }
        return ToolResultBlock.text(sb.toString().stripTrailing());
    }
}
