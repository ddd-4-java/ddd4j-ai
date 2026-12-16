package io.ddd4j.ai.samples.observation;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.api.OpenTelemetry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.mock.env.MockEnvironment;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ObservationMetricsTest {

    @Test
    void recordsBothOutcomesAndOnlySafeTags() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        CallMetrics metrics = new CallMetrics(meters, OpenTelemetry.noop().getTracer("test"));
        metrics.time("model", "chat", () -> 1);
        metrics.tokens("chat", new DefaultUsage(7, 5));
        assertThatThrownBy(() -> metrics.time("model", "chat", () -> {
            throw new IllegalStateException("sensitive-payload");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(meters.get("demo.model").tag("outcome", "success").timer().count()).isEqualTo(1);
        assertThat(meters.get("demo.model").tag("outcome", "failure").timer().count()).isEqualTo(1);
        assertThat(meters.get("demo.tokens").tag("kind", "total").counter().count()).isEqualTo(12);
        assertThat(meters.getMeters()).allSatisfy(meter ->
                assertThat(meter.getId().toString()).doesNotContain("sensitive-payload"));
    }

    @Test
    void countsCancellationOnlyOnceAndIncludesItInFailureRate() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        CallMetrics metrics = new CallMetrics(meters, OpenTelemetry.noop().getTracer("test"));
        metrics.modelStream("agent", () -> Flux.just(1, 2)).take(1).blockLast();
        assertThat(meters.get("demo.model").tag("reason", "cancelled").timer().count()).isEqualTo(1);
        assertThat(meters.get("demo.model.failure.ratio").gauge().value()).isEqualTo(1);
        metrics.modelStream("agent", () -> Flux.just(1)).blockLast();
        assertThat(meters.get("demo.model.success.ratio").gauge().value()).isEqualTo(0.5);
        assertThat(meters.get("demo.model.failure.ratio").gauge().value()).isEqualTo(0.5);
    }

    @Test
    void rejectsRemotePlaintextAndEmbeddedSecretsBeforeCreatingExporter() {
        ObservationApplication app = new ObservationApplication();
        MockEnvironment env = new MockEnvironment().withProperty("LANGFUSE_PUBLIC_KEY", "example")
                .withProperty("LANGFUSE_SECRET_KEY", "placeholder");
        for (String endpoint : new String[]{"http://example.invalid/v1/traces", "https://bad@example.invalid/v1/traces",
                "https://example.invalid/v1/traces?key=placeholder"}) {
            env.setProperty("LANGFUSE_OTLP_ENDPOINT", endpoint);
            assertThatThrownBy(() -> app.langfuse(env)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("placeholder");
        }
    }
}
