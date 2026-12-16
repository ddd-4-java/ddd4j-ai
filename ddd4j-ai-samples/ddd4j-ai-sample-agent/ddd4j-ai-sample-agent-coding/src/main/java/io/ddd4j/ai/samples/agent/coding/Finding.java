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

/** 本地代码评审意见，不携带远端评论 ID 和发布状态。 */
final class Finding {
    private final String file;
    private final Integer startLine;
    private final String severity;
    private final String description;
    private final String suggestion;

    Finding(String file, int startLine, String severity, String description, String suggestion) {
        this.file = file;
        this.startLine = startLine;
        this.severity = severity;
        this.description = description;
        this.suggestion = suggestion;
    }

    String getFile() {
        return file;
    }

    Integer getStartLine() {
        return startLine;
    }

    String getSeverity() {
        return severity;
    }

    String getDescription() {
        return description;
    }

    String getSuggestion() {
        return suggestion;
    }
}
