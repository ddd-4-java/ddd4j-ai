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
package io.ddd4j.ai.samples.agent.data;

import java.util.List;
import java.util.Objects;

/** 面向工具的只读描述，不向模型提供地址、账号或连接参数。 */
final class DataSource {
    private final String id;
    private final String label;
    private final String description;
    private final String kind;
    private final List<String> tags;

    DataSource(String id, String label, String description, String kind, List<String> tags) {
        this.id = Objects.requireNonNull(id, "id");
        this.label = Objects.requireNonNull(label, "label");
        this.description = description;
        this.kind = Objects.requireNonNull(kind, "kind");
        this.tags = List.copyOf(tags);
    }

    String id() {
        return id;
    }

    String label() {
        return label;
    }

    String description() {
        return description;
    }

    String kind() {
        return kind;
    }

    List<String> tags() {
        return tags;
    }
}
