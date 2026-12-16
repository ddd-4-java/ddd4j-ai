package io.ddd4j.ai.extension.tts.service.impl;

import com.alibaba.dashscope.legacy_2x.audio.qwen_tts_realtime.QwenTtsRealtime;
import com.alibaba.dashscope.legacy_2x.audio.qwen_tts_realtime.QwenTtsRealtimeCallback;
import com.alibaba.dashscope.legacy_2x.audio.qwen_tts_realtime.QwenTtsRealtimeConfig;
import com.alibaba.dashscope.legacy_2x.audio.qwen_tts_realtime.QwenTtsRealtimeParam;
import com.google.gson.JsonObject;
import org.springframework.util.StringUtils;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * {@link DashScopeRealtimeClient} 的 DashScope SDK 实现：包内可见，
 * 通过 {@link DashScopeRealtimeClient#create(String, String, String)} 工厂方法构造。
 *
 * <p>使用示例：
 * <pre>{@code
 * DashScopeRealtimeClient client = DashScopeRealtimeClient.create(
 *         System.getenv("DASHSCOPE_API_KEY"),
 *         "qwen3-tts-12hz-0.6b-customvoice",
 *         "Cherry");
 * client.onEvent(ev -> /* audio delta *\/);
 * client.onClose((code, reason) -> /* log *\/);
 * client.connect();
 * client.appendText("你好");
 * client.commit();
 * client.finish();
 * }</pre>
 *
 * @author ddd4j
 */
final class DashScopeSdkClient implements DashScopeRealtimeClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DashScopeSdkClient.class);

    private final String apiKey;
    private final String model;
    private final String voice;

    private final AtomicReference<Consumer<JsonObject>> eventHandler = new AtomicReference<>();
    private final AtomicReference<BiConsumer<Integer, String>> closeHandler = new AtomicReference<>();

    private volatile QwenTtsRealtime client;
    private long connectionId;

    DashScopeSdkClient(String apiKey, String model, String voice) {
        this.apiKey = Objects.requireNonNull(apiKey, "apiKey");
        this.model = Objects.requireNonNull(model, "model");
        this.voice = voice;
    }

    @Override
    public void connect() {
        // SDK 3 的通用 RealtimeSession.commit 提交音频。Qwen 实时合成仍使用专用的文本缓冲协议。
        QwenTtsRealtimeParam param = QwenTtsRealtimeParam.builder()
                .model(model)
                .apikey(apiKey)
                .build();
        QwenTtsRealtime socket = new QwenTtsRealtime(param, new QwenTtsRealtimeCallback() {
            @Override
            public void onEvent(JsonObject event) {
                Consumer<JsonObject> handler = eventHandler.get();
                if (Objects.nonNull(handler)) {
                    handler.accept(event);
                }
            }

            @Override
            public void onClose(int code, String reason) {
                BiConsumer<Integer, String> handler = closeHandler.get();
                if (Objects.nonNull(handler)) {
                    handler.accept(code, reason);
                }
            }
        });

        // 握手会阻塞。close() 在等待期间仍可作废本次连接，避免取消后继续发送文本。
        long attempt;
        synchronized (this) {
            attempt = ++connectionId;
        }
        try {
            socket.connect();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw connectionFailure(socket, interrupted);
        } catch (Exception ex) {
            throw connectionFailure(socket, ex);
        }

        synchronized (this) {
            if (connectionId != attempt) {
                socket.close();
                throw new IllegalStateException("DashScope Qwen3-TTS 连接已取消");
            }
            // updateSession 会立即发送帧，须在握手完成后、首次追加文本前配置。
            if (StringUtils.hasText(voice)) {
                try {
                    socket.updateSession(QwenTtsRealtimeConfig.builder().voice(voice).mode("commit").build());
                } catch (RuntimeException ex) {
                    log.warn("DashScope 音色配置失败，使用模型默认音色，异常类型为 {}", ex.getClass().getSimpleName());
                }
            }
            client = socket;
        }
    }

    private IllegalStateException connectionFailure(QwenTtsRealtime socket, Exception cause) {
        try {
            socket.close();
        } catch (RuntimeException closeFailure) {
            // SDK 在握手前失败时可能尚未创建连接，保留原始异常。
            cause.addSuppressed(closeFailure);
        }
        return new IllegalStateException("DashScope Qwen3-TTS WebSocket 连接失败", cause);
    }

    @Override
    public void appendText(String text) {
        ensureConnected().appendText(text);
    }

    @Override
    public void commit() {
        ensureConnected().commit();
    }

    @Override
    public void finish() {
        ensureConnected().finish();
    }

    @Override
    public void close() {
        QwenTtsRealtime c;
        synchronized (this) {
            connectionId++;
            c = client;
            client = null;
        }
        if (Objects.nonNull(c)) {
            c.close();
        }
    }

    @Override
    public void onEvent(Consumer<JsonObject> handler) {
        eventHandler.set(Objects.requireNonNull(handler, "handler"));
    }

    @Override
    public void onClose(BiConsumer<Integer, String> handler) {
        closeHandler.set(Objects.requireNonNull(handler, "handler"));
    }

    private QwenTtsRealtime ensureConnected() {
        QwenTtsRealtime c = client;
        if (Objects.isNull(c)) {
            throw new IllegalStateException("DashScope 客户端未连接，请先调用 connect()");
        }
        return c;
    }
}
