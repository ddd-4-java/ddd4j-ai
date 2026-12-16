package io.ddd4j.ai.extension.tts.service.impl;

import com.google.gson.JsonObject;
import io.ddd4j.ai.extension.tts.metrics.TtsMetrics;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link DashScopeRealtimeTtsService} 单元测试：通过 {@link FakeDashScopeRealtimeClient}
 * 控制 SDK 行为，验证流式音频桥接 / TTFA 记录 / 异常传播。
 *
 * @author ddd4j
 */
class DashScopeRealtimeTtsServiceTest {

    private static final Duration VERIFY_TIMEOUT = Duration.ofSeconds(5);

    private static byte[] audioBytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static JsonObject audioDeltaEvent(byte[] bytes) {
        JsonObject ev = new JsonObject();
        ev.addProperty("type", "response.audio.delta");
        JsonObject audio = new JsonObject();
        audio.addProperty("delta", Base64.getEncoder().encodeToString(bytes));
        ev.add("audio", audio);
        return ev;
    }

    private static JsonObject responseDoneEvent() {
        JsonObject ev = new JsonObject();
        ev.addProperty("type", "response.done");
        return ev;
    }

    @Test
    void streamSynthesize_emitsEachAudioChunkAndCompletes() {
        byte[] first = audioBytes("hello ");
        byte[] second = audioBytes("world");
        FakeDashScopeRealtimeClient client = new FakeDashScopeRealtimeClient(
                audioDeltaEvent(first), audioDeltaEvent(second), responseDoneEvent());
        TtsMetrics metrics = new TtsMetrics();
        DashScopeRealtimeTtsService service = new DashScopeRealtimeTtsService(client, metrics, "Cherry");

        Flux<byte[]> audio = service.streamSynthesize("hello world", "Cherry");
        StepVerifier.create(audio)
                .expectNextMatches(arr -> Arrays.equals(arr, first))
                .expectNextMatches(arr -> Arrays.equals(arr, second))
                .expectComplete()
                .verify(VERIFY_TIMEOUT);

        // TTFA 应被记录（一次）
        assertThat(metrics.sampleCount()).isEqualTo(1);
        // 驱动序列正确
        assertThat(client.connectCalls.get()).isEqualTo(1);
        assertThat(client.appendedTexts).containsExactly("hello world");
        assertThat(client.commitCalls.get()).isEqualTo(1);
        assertThat(client.finishCalls.get()).isEqualTo(1);
    }

    @Test
    void streamSynthesize_recordsTtfaOnce() {
        FakeDashScopeRealtimeClient client = new FakeDashScopeRealtimeClient(
                audioDeltaEvent(audioBytes("a")), audioDeltaEvent(audioBytes("b")), responseDoneEvent());
        TtsMetrics metrics = new TtsMetrics();
        DashScopeRealtimeTtsService service = new DashScopeRealtimeTtsService(client, metrics, "Cherry");

        StepVerifier.create(service.streamSynthesize("ab", "Cherry"))
                .expectNextCount(2)
                .expectComplete()
                .verify(VERIFY_TIMEOUT);

        // 多次 audio delta 仍只产生 1 次 TTFA 采样
        assertThat(metrics.sampleCount()).isEqualTo(1);
    }

    @Test
    void streamSynthesize_usesDefaultVoiceWhenVoiceBlank() {
        byte[] a = audioBytes("a");
        FakeDashScopeRealtimeClient client = new FakeDashScopeRealtimeClient(audioDeltaEvent(a), responseDoneEvent());
        TtsMetrics metrics = new TtsMetrics();
        DashScopeRealtimeTtsService service = new DashScopeRealtimeTtsService(client, metrics, "Cherry");

        StepVerifier.create(service.streamSynthesize("hi", null))
                .expectNextMatches(arr -> Arrays.equals(arr, a))
                .expectComplete()
                .verify(VERIFY_TIMEOUT);

        assertThat(service.getDefaultVoice()).isEqualTo("Cherry");
    }

    @Test
    void streamSynthesize_ignoresNonAudioEvents() {
        byte[] a = audioBytes("a");
        JsonObject sessionCreated = new JsonObject();
        sessionCreated.addProperty("type", "session.created");
        FakeDashScopeRealtimeClient client = new FakeDashScopeRealtimeClient(
                sessionCreated, audioDeltaEvent(a), responseDoneEvent());
        TtsMetrics metrics = new TtsMetrics();
        DashScopeRealtimeTtsService service = new DashScopeRealtimeTtsService(client, metrics, "Cherry");

        StepVerifier.create(service.streamSynthesize("hi", "Cherry"))
                .expectNextMatches(arr -> Arrays.equals(arr, a))
                .expectComplete()
                .verify(VERIFY_TIMEOUT);
        assertThat(metrics.sampleCount()).isEqualTo(1);
    }

    @Test
    void synthesize_aggregatesAllBytes() throws Exception {
        FakeDashScopeRealtimeClient client = new FakeDashScopeRealtimeClient(
                audioDeltaEvent(audioBytes("foo")), audioDeltaEvent(audioBytes("bar")), responseDoneEvent());
        TtsMetrics metrics = new TtsMetrics();
        DashScopeRealtimeTtsService service = new DashScopeRealtimeTtsService(client, metrics, "Cherry");

        byte[] result = service.synthesize("foobar", "Cherry");

        assertThat(new String(result, StandardCharsets.UTF_8)).isEqualTo("foobar");
        assertThat(metrics.sampleCount()).isEqualTo(1);
    }

    @Test
    void streamSynthesize_propagatesCloseEvent() {
        FakeDashScopeRealtimeClient client = new FakeDashScopeRealtimeClient(1000, "normal");
        TtsMetrics metrics = new TtsMetrics();
        DashScopeRealtimeTtsService service = new DashScopeRealtimeTtsService(client, metrics, "Cherry");

        StepVerifier.create(service.streamSynthesize("hi", "Cherry"))
                .expectComplete()
                .verify(VERIFY_TIMEOUT);
    }

    /**
     * 由服务的异步驱动触发响应。收到 {@link #finish()} 后才发送预设事件，
     * 让流完成信号与客户端调用建立明确的先后关系。
     */
    static final class FakeDashScopeRealtimeClient implements DashScopeRealtimeClient {

        final List<String> appendedTexts = new CopyOnWriteArrayList<>();
        private final AtomicInteger connectCalls = new AtomicInteger();
        private final AtomicInteger commitCalls = new AtomicInteger();
        private final AtomicInteger finishCalls = new AtomicInteger();
        private final AtomicInteger closeCalls = new AtomicInteger();

        private final Runnable response;
        private Consumer<JsonObject> eventHandler;
        private BiConsumer<Integer, String> closeHandler;

        FakeDashScopeRealtimeClient(JsonObject... events) {
            this.response = () -> {
                for (JsonObject event : events) {
                    eventHandler.accept(event);
                }
            };
        }

        FakeDashScopeRealtimeClient(int closeCode, String reason) {
            this.response = () -> closeHandler.accept(closeCode, reason);
        }

        @Override
        public void connect() {
            connectCalls.incrementAndGet();
        }

        @Override
        public void appendText(String text) {
            appendedTexts.add(text);
        }

        @Override
        public void commit() {
            commitCalls.incrementAndGet();
        }

        @Override
        public void finish() {
            finishCalls.incrementAndGet();
            response.run();
        }

        @Override
        public void close() {
            closeCalls.incrementAndGet();
        }

        @Override
        public void onEvent(Consumer<JsonObject> handler) {
            this.eventHandler = handler;
        }

        @Override
        public void onClose(BiConsumer<Integer, String> handler) {
            this.closeHandler = handler;
        }

    }
}
