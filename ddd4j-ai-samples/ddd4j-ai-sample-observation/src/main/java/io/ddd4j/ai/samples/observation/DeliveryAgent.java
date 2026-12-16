package io.ddd4j.ai.samples.observation;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** 一次请求一个会话。分别在推理事件、模型订阅和工具实际执行时计数，失败重试也可见。 */
final class DeliveryAgent implements MiddlewareBase {

    private final CallMetrics metrics;
    private final Model model;
    private final AtomicBoolean answered = new AtomicBoolean();

    DeliveryAgent(CallMetrics metrics, Model model) {
        this.metrics = metrics;
        this.model = model;
    }

    boolean run() {
        Toolkit toolkit = new Toolkit();
        toolkit.registerAgentTool(new DeliveryTool());
        try (ReActAgent agent = ReActAgent.builder().name("delivery").sysPrompt("必须先查询工具，按工具结果回答，不猜测。")
                .toolkit(toolkit).model(model).middleware(this).stateStore(new InMemoryAgentStateStore())
                .maxIters(4).maxRetries(1).enableTaskList(false).enableMetaTool(false).build()) {
            if (!agent.getToolkit().getToolNames().equals(Set.of("delivery_days"))) {
                throw new IllegalStateException("工具授权范围异常");
            }
            Msg answer = agent.call("请调用 delivery_days，查询杭州的配送天数。").block(Duration.ofMinutes(2));
            if (!answered.get() || Objects.isNull(answer) || !StringUtils.hasText(answer.getTextContent())) {
                throw new IllegalStateException("未取得有效工具结果和回答");
            }
            return true;
        }
    }

    @Override
    public Flux<AgentEvent> onReasoning(Agent agent, RuntimeContext context, ReasoningInput input,
                                        Function<ReasoningInput, Flux<AgentEvent>> next) {
        metrics.agentStep("round");
        return next.apply(input);
    }

    @Override
    public Flux<AgentEvent> onModelCall(Agent agent, RuntimeContext context, ModelCallInput input,
                                        Function<ModelCallInput, Flux<AgentEvent>> next) {
        return metrics.modelStream("agent", () -> {
            metrics.agentStep("model");
            return next.apply(input).doOnNext(event -> {
                if (event instanceof ModelCallEndEvent end && Objects.nonNull(end.getUsage())) {
                    ChatUsage usage = end.getUsage();
                    metrics.tokens("agent", new DefaultUsage(usage.getInputTokens(), usage.getOutputTokens(),
                            usage.getTotalTokens()));
                }
            });
        });
    }

    private final class DeliveryTool implements AgentTool {
        @Override
        public String getName() {
            return "delivery_days";
        }

        @Override
        public String getDescription() {
            return "查询城市配送天数";
        }

        @Override
        public Map<String, Object> getParameters() {
            return Map.of("type", "object", "required", List.of("city"), "additionalProperties", false,
                    "properties", Map.of("city", Map.of("type", "string", "enum", List.of("杭州", "上海"))));
        }

        @Override
        public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
            return Mono.fromSupplier(() -> metrics.time("tool", getName(), () -> {
                metrics.agentStep("tool");
                Map<String, Object> args = param.getInput();
                if (Objects.isNull(args) || args.size() != 1 || !(args.get("city") instanceof String city)
                        || !Set.of("杭州", "上海").contains(city)) {
                    throw new IllegalArgumentException("城市不在可查询范围");
                }
                answered.set(true);
                return ToolResultBlock.text("杭州".equals(city) ? "配送需要 2 天" : "配送需要 1 天");
            })).onErrorResume(IllegalArgumentException.class, error -> Mono.just(ToolResultBlock.error("城市无效")));
        }
    }
}
