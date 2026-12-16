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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import org.springframework.core.io.ClassPathResource;

final class WorkspaceScaffolder {

    private static final String RESOURCE_ROOT = "scaffold/default";

    /** 每次启动仅补齐缺失的示例资料，保留用户的工作空间。 */
    static final List<String> SKILLS = List.of("daily-report", "weekly-report", "synthesize-report",
            "meeting-summary", "knowledge-search", "project-review");

    private WorkspaceScaffolder() {}

    /**
     * Materializes the workspace folder for an agent. Safe to call repeatedly: only files that do
     * not already exist are created.
     *
     * @param workspace target workspace directory (will be created if missing)
     * @param displayName human-readable agent name substituted into the AGENTS.md heading
     * @param sysPrompt optional system-prompt body substituted into AGENTS.md (may be {@code null})
     */
    public static void scaffold(Path workspace, String displayName, String sysPrompt)
            throws IOException {
        List<String> directories = new ArrayList<>(List.of("", "documents", "outputs", "memory", "skills",
                "schedules", "schedules/history"));
        SKILLS.forEach(name -> directories.add("skills/" + name));
        for (String directory : directories) {
            Path target = workspace.resolve(directory);
            if (Files.isSymbolicLink(target)) {
                throw new IOException("工作空间目录不允许符号链接");
            }
            Files.createDirectories(target);
        }

        writeIfMissing(workspace.resolve("AGENTS.md"), renderAgentsMd(displayName, sysPrompt));
        writeIfMissing(workspace.resolve("documents/project.md"), readResource(RESOURCE_ROOT + "/documents/project.md"));
        for (String name : SKILLS) {
            String rel = "skills/" + name + "/SKILL.md";
            writeIfMissing(workspace.resolve(rel), readResource(RESOURCE_ROOT + "/" + rel));
        }
    }

    private static String renderAgentsMd(String displayName, String sysPrompt) throws IOException {
        return readResource(RESOURCE_ROOT + "/AGENTS.md.template")
                .replace("{{DISPLAY_NAME}}", displayName).replace("{{SYSPROMPT}}", sysPrompt);
    }

    private static String readResource(String resource) throws IOException {
        return new ClassPathResource(resource).getContentAsString(StandardCharsets.UTF_8);
    }

    private static void writeIfMissing(Path file, String content) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardOpenOption.CREATE_NEW);
        }
    }
}
