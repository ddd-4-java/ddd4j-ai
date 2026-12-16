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

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolEmitter;
import io.agentscope.core.tool.ToolParam;
import java.time.Duration;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 只读查询与复核工具，进度通过 AgentScope 的工具发射器上报。 */
public final class DemoTools {
    private final Duration stepDelay = Duration.ofMillis(10);

    DemoTools() {
    }

    /**
     * 查询资料并报告进度。
     *
     * @param topic 查询主题
     * @param emitter 工具进度接收端
     * @return 工具结果
     */
    @Tool(
            name = "demo_lookup",
            description = "Look up a local demo topic with progress updates",
            readOnly = true)
    public Mono<ToolResultBlock> lookup(
            @ToolParam(name = "topic", description = "Topic to look up") String topic,
            ToolEmitter emitter) {
        return Flux.range(1, 4)
                .delayElements(stepDelay)
                .doOnNext(
                        step ->
                                emitter.emit(
                                        ToolResultBlock.text(topic + "：已读取 " + step + "/4 段资料\n")))
                .then(Mono.fromSupplier(() -> ToolResultBlock.text(topic + "：已读取本地示例资料。")));
    }

    /**
     * 核对资料并报告进度。
     *
     * @param topic 核对主题
     * @param emitter 工具进度接收端
     * @return 核对结果
     */
    @Tool(
            name = "demo_verify",
            description = "Verify the local demo findings with progress updates",
            readOnly = true)
    public Mono<ToolResultBlock> verify(
            @ToolParam(name = "topic", description = "Finding to verify") String topic,
            ToolEmitter emitter) {
        return Flux.range(1, 4)
                .delayElements(stepDelay)
                .doOnNext(
                        step ->
                                emitter.emit(
                                        ToolResultBlock.text("核对 " + topic + "：" + step + "/4\n")))
                .then(
                        Mono.fromSupplier(
                                () -> ToolResultBlock.text("已核对本地资料。")));
    }
}
