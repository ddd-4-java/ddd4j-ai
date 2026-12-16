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
// DDD4J 基于 AgentScope Java agentscope-chat 改编，项目差异见 README。
package io.ddd4j.ai.samples.agent.web;

import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.extension.agent.service.AgentService;
import io.ddd4j.ai.extension.agent.service.AgentTask;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class ChatController {
    private final AgentService sessions;
    private final Assistant assistant;
    private final Model model;
    private final Toolkit toolkit;
    private final Approvals approvals;

    ChatController(AgentService sessions, Assistant assistant, Model model, Toolkit toolkit, Approvals approvals) {
        this.sessions = sessions;
        this.assistant = assistant;
        this.model = model;
        this.toolkit = toolkit;
        this.approvals = approvals;
    }

    @GetMapping("/info")
    Map<String, Object> info() {
        return Map.of("title", assistant.title(), "scope", assistant.scope(), "model", model.getModelName(),
                "examples", assistant.examples(), "tools", toolkit.getToolNames());
    }

    @PostMapping(value = "/sessions/{id}/messages", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<Map<String, String>>> submit(@PathVariable UUID id, @RequestBody Map<String, String> input) {
        String text = Objects.toString(input.get("text"), "").trim();
        if (text.isEmpty() || text.length() > 8000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 8000 个字符");
        }
        if (!approvals.preview(id.toString()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请先确认或取消前一项建议");
        }
        AgentTask task = new AgentTask(text, Map.of(), id.toString(), "local");
        return sessions.streamEvents(task)
                .subscribeOn(Schedulers.boundedElastic())
                .map(ChatItems::from).filter(item -> !item.isEmpty())
                // 写入状态由应用掌握，等待审批时不转发模型猜测的执行结果。
                .filter(item -> !("text".equals(item.get("type")) || "answer".equals(item.get("type")))
                        || approvals.preview(id.toString()).isEmpty())
                .timeout(Duration.ofSeconds(240))
                .concatWith(Flux.defer(() -> approvals.preview(id.toString()).isEmpty()
                        ? Flux.empty() : Flux.just(ChatItems.item("answer", "", "已生成预览，尚未执行。请确认或取消。"))))
                .concatWithValues(ChatItems.item("done", "", id.toString()))
                .onErrorResume(error -> Flux.just(ChatItems.item("error", "",
                        "推理失败或超时，请检查端点、凭据、模型名称及工具支持")))
                .map(item -> ServerSentEvent.builder(item).build());
    }

    @GetMapping("/sessions/{id}/pending")
    Map<String, String> preview(@PathVariable UUID id) {
        return approvals.preview(id.toString());
    }

    @PostMapping(value = "/sessions/{id}/decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    Map<String, String> decide(@PathVariable UUID id, @RequestBody Map<String, String> input) throws Exception {
        String decision = input.get("decision");
        if (!"approve".equals(decision) && !"cancel".equals(decision)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请确认或取消");
        }
        try {
            return Map.of("result", approvals.decide(id.toString(), input.get("token"), "approve".equals(decision)));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }
}
