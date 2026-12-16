package io.ddd4j.ai.extension.agent.agent;

import java.util.Map;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agent.StreamOptions;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.HarnessAgent;
import io.ddd4j.ai.extension.agent.service.AgentTask;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionRoutingTest {

    @Test
    void routesAllEntrypointsThroughExplicitContext() {
        HarnessAgent harness = mock(HarnessAgent.class);
        when(harness.call(any(Msg.class), any(RuntimeContext.class))).thenReturn(Mono.just(new AssistantMessage("answer")));
        when(harness.stream(anyList(), any(StreamOptions.class), any(RuntimeContext.class))).thenReturn(Flux.empty());
        when(harness.streamEvents(any(Msg.class), any(RuntimeContext.class))).thenReturn(Flux.empty());
        AgentScopeAgentAdapter adapter = new AgentScopeAgentAdapter(harness);
        AgentTask task = new AgentTask("hi", Map.of("userId", "forged"), "session-1");
        adapter.execute(task);
        adapter.executeAsync(task).block();
        adapter.stream(task).blockLast();
        adapter.streamEvents(task).blockLast();
        ArgumentCaptor<RuntimeContext> calls = ArgumentCaptor.forClass(RuntimeContext.class);
        verify(harness, times(2)).call(any(Msg.class), calls.capture());
        verify(harness).stream(anyList(), any(StreamOptions.class), calls.capture());
        verify(harness).streamEvents(any(Msg.class), calls.capture());
        assertThat(calls.getAllValues()).hasSize(4).allSatisfy(context -> {
            assertThat(context.getSessionId()).isEqualTo("session-1");
            assertThat(context.getUserId()).isNull();
        });
    }

    @Test
    void anonymousSubscriptionsAreIndependentAndUserIdentityIsExplicit() {
        HarnessAgent harness = mock(HarnessAgent.class);
        when(harness.call(any(Msg.class), any(RuntimeContext.class))).thenReturn(Mono.just(new AssistantMessage("ok")));
        AgentScopeAgentAdapter adapter = new AgentScopeAgentAdapter(harness);
        Mono<?> invocation = adapter.executeAsync(AgentTask.of("hello"));
        invocation.block();
        invocation.block();
        adapter.execute(new AgentTask("hi", Map.of(), "order", "alice"));
        adapter.execute(new AgentTask("hi", Map.of(), "order", "bob"));
        ArgumentCaptor<RuntimeContext> calls = ArgumentCaptor.forClass(RuntimeContext.class);
        verify(harness, times(4)).call(any(Msg.class), calls.capture());
        assertThat(calls.getAllValues().get(0).getSessionId()).isNotBlank()
                .isNotEqualTo(calls.getAllValues().get(1).getSessionId());
        assertThat(calls.getAllValues()).extracting(RuntimeContext::getUserId)
                .containsExactly(null, null, "alice", "bob");
        assertThatThrownBy(() -> new AgentTask("hi", Map.of(), "order", "alice/bob"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
