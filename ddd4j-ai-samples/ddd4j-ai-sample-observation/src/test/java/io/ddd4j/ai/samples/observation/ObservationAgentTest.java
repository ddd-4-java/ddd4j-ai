package io.ddd4j.ai.samples.observation;

import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.Model;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.api.OpenTelemetry;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ObservationAgentTest {

    @Test
    void countsActualIterationsModelSubscriptionsAndToolExecution() {
        Model model = mock(Model.class);
        when(model.getModelName()).thenReturn("test");
        ToolUseBlock call = ToolUseBlock.builder().id("request").name("delivery_days")
                .input(Map.of("city", "杭州")).content("{\"city\":\"杭州\"}").build();
        ChatResponse invoke = ChatResponse.builder().id("first").content(List.of(call))
                .usage(new ChatUsage(7, 5, 0.1)).finishReason("tool_calls").build();
        ChatResponse answer = ChatResponse.builder().id("second")
                .content(List.of(TextBlock.builder().text("2 天").build()))
                .usage(new ChatUsage(8, 4, 0.1)).finishReason("stop").build();
        when(model.stream(any(), any(), any())).thenReturn(Flux.just(invoke)).thenReturn(Flux.just(answer));

        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CallMetrics metrics = new CallMetrics(registry, OpenTelemetry.noop().getTracer("test"));
        assertThat(new DeliveryAgent(metrics, model).run()).isTrue();
        assertThat(registry.get("demo.agent.steps").tag("kind", "round").counter().count()).isEqualTo(2);
        assertThat(registry.get("demo.agent.steps").tag("kind", "model").counter().count()).isEqualTo(2);
        assertThat(registry.get("demo.agent.steps").tag("kind", "tool").counter().count()).isEqualTo(1);
        assertThat(registry.get("demo.tool").tag("operation", "delivery_days").timer().count()).isEqualTo(1);
        assertThat(registry.get("demo.tokens").tag("kind", "total").counter().count()).isEqualTo(24);
    }
}
