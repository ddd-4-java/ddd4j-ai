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

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.util.JsonUtils;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import reactor.core.publisher.Flux;

/** 用确定性模型演示工具循环。回答从实际的 ToolResultBlock 生成。 */
final class DemoChatModel implements Model {

    private static final String LOOKUP = "/lookup ";

    @Override
    public String getModelName() {
        return "demo";
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        int start = messages.size() - 1;
        while (start > 0 && messages.get(start).getRole() != MsgRole.USER) {
            start--;
        }
        String prompt = messages.get(start).getTextContent().trim();
        List<ToolResultBlock> results = messages.subList(start, messages.size()).stream()
                .flatMap(message -> message.getContentBlocks(ToolResultBlock.class).stream())
                .toList();
        if (!results.isEmpty()) {
            if ("demo_lookup".equals(results.get(results.size() - 1).getName())) {
                return call("demo_verify", Map.of("topic", prompt.substring(LOOKUP.length()).trim()));
            }
            String answer = results.stream().flatMap(result -> result.getOutput().stream())
                    .filter(TextBlock.class::isInstance)
                    .map(TextBlock.class::cast)
                    .map(TextBlock::getText)
                    .collect(Collectors.joining("\n"));
            return text(answer, UUID.randomUUID().toString(), Duration.ofMillis(2));
        }
        if ("/review".equals(prompt)) {
            return call("list_findings", Map.of());
        }
        if ("/data".equals(prompt)) {
            return call("list_data_sources", Map.of());
        }
        if (prompt.startsWith(LOOKUP)) {
            return call("demo_lookup", Map.of("topic", prompt.substring(LOOKUP.length()).trim()));
        }
        if (prompt.startsWith("/paw")) {
            if (!prompt.matches("/paw [0-9]{1,8}")) {
                return text("用法 /paw 35（非负空闲分钟数）", UUID.randomUUID().toString(), Duration.ZERO);
            }
            return call("session_freshness", Map.of("minutes", Integer.parseInt(prompt.substring(5))));
        }
        List<Msg> users = messages.stream().filter(message -> message.getRole() == MsgRole.USER).toList();
        String first = users.get(0).getTextContent();
        return text("第 " + users.size() + " 轮，离线对话收到「" + prompt + "」。最早的消息是「" + first + "」。",
                UUID.randomUUID().toString(), Duration.ofMillis(2));
    }

    private Flux<ChatResponse> call(String name, Map<String, Object> arguments) {
        ToolUseBlock call = ToolUseBlock.builder()
                .id(UUID.randomUUID().toString())
                .name(name)
                .input(arguments)
                .content(JsonUtils.getJsonCodec().toJson(arguments))
                .build();
        return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString())
                .content(List.of(call)).finishReason("tool_calls").build());
    }

    private Flux<ChatResponse> text(String reply, String responseId, Duration delay) {
        List<String> chunks =
                reply.codePoints().mapToObj(cp -> new String(Character.toChars(cp))).toList();
        return Flux.fromIterable(chunks)
                .delayElements(delay)
                .map(
                        chunk ->
                                ChatResponse.builder()
                                        .id(responseId)
                                        .content(List.of(TextBlock.builder().text(chunk).build()))
                                        .build());
    }
}
