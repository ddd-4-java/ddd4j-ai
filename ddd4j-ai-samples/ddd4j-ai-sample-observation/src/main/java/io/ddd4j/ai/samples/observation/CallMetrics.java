package io.ddd4j.ai.samples.observation;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.tool.execution.ToolExecutionException;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

/** 所有名称和操作来自代码中的固定集合。错误仅归类，不写入异常原文和调用参数。 */
final class CallMetrics {

    private final MeterRegistry meters;
    private final Tracer tracer;
    private final LongAdder successes = new LongAdder();
    private final LongAdder failures = new LongAdder();

    CallMetrics(MeterRegistry meters, Tracer tracer) {
        this.meters = meters;
        this.tracer = tracer;
        meters.gauge("demo.model.success.ratio", successes, this::ratio);
        meters.gauge("demo.model.failure.ratio", failures, this::ratio);
    }

    private double ratio(LongAdder count) {
        long total = successes.sum() + failures.sum();
        return total == 0 ? 0.0 : count.doubleValue() / total;
    }

    <T> T time(String category, String operation, Supplier<T> action) {
        Measurement sample = new Measurement(category, operation);
        try (Scope ignored = sample.span.makeCurrent()) {
            T answer = action.get();
            sample.finish(null);
            return answer;
        } catch (RuntimeException | Error error) {
            sample.finish(error);
            throw error;
        }
    }

    <T> Flux<T> modelStream(String operation, Supplier<Flux<T>> source) {
        return Flux.defer(() -> {
            Measurement sample = new Measurement("model", operation);
            return Flux.defer(source)
                    .doOnComplete(() -> sample.finish(null))
                    .doOnError(sample::finish)
                    .doOnCancel(() -> sample.finish(new CancellationException()));
        });
    }

    void tokens(String operation, Usage usage) {
        if (Objects.nonNull(usage)) {
            tokens(operation, "input", usage.getPromptTokens());
            tokens(operation, "output", usage.getCompletionTokens());
            tokens(operation, "total", usage.getTotalTokens());
        }
    }

    private void tokens(String operation, String kind, Integer value) {
        if (Objects.nonNull(value) && value > 0) {
            meters.counter("demo.tokens", "operation", operation, "kind", kind).increment(value);
        }
    }

    void firstOutput(long started) {
        meters.timer("demo.stream.first").record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
    }

    void candidates(int count) {
        meters.summary("demo.rag.candidates").record(count);
    }

    void agentStep(String type) {
        meters.counter("demo.agent.steps", "kind", type).increment();
    }

    private static String reason(Throwable failure) {
        if (Objects.isNull(failure)) {
            return "none";
        }
        Throwable cause = failure;
        for (int i = 0; i < 12 && Objects.nonNull(cause); i++, cause = cause.getCause()) {
            if (cause instanceof TimeoutException || cause instanceof HttpTimeoutException) {
                return "timeout";
            }
            if (cause instanceof IOException) {
                return "transport";
            }
            if (cause instanceof CancellationException) {
                return "cancelled";
            }
            if (cause instanceof ToolExecutionException) {
                return "tool_error";
            }
            if (cause instanceof IllegalArgumentException) {
                return "invalid_argument";
            }
        }
        return "upstream";
    }

    private final class Measurement {
        private final Timer.Sample timer = Timer.start(meters);
        private final AtomicBoolean finished = new AtomicBoolean();
        private final String category;
        private final String operation;
        private final Span span;

        private Measurement(String category, String operation) {
            this.category = category;
            this.operation = operation;
            this.span = tracer.spanBuilder("demo." + category).setAttribute("operation", operation).startSpan();
        }

        private void finish(Throwable error) {
            if (!finished.compareAndSet(false, true)) {
                return;
            }
            boolean success = Objects.isNull(error);
            String reason = reason(error);
            if ("model".equals(category)) {
                (success ? successes : failures).increment();
            }
            timer.stop(meters.timer("demo." + category, "operation", operation, "reason", reason,
                    "outcome", success ? "success" : "failure"));
            span.setAttribute("reason", reason).setStatus(success ? StatusCode.OK : StatusCode.ERROR).end();
        }
    }
}
