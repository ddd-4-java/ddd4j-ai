package io.ddd4j.ai.samples.mcp;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.message.ToolResultState;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** 单次任务只记成功完成的工具名，不留存模型消息和参数。 */
@Component
final class CallAudit implements MiddlewareBase {

    private final Set<String> calls = ConcurrentHashMap.newKeySet();

    @Override
    public Flux<AgentEvent> onActing(Agent agent, RuntimeContext context, ActingInput input,
                                     Function<ActingInput, Flux<AgentEvent>> next) {
        return next.apply(input).doOnNext(event -> {
            if (event instanceof ToolResultEndEvent end && end.getState() == ToolResultState.SUCCESS) {
                calls.add(end.getToolCallName());
            }
        });
    }

    Set<String> completed() {
        return Set.copyOf(calls);
    }
}
