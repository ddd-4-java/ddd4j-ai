package io.ddd4j.ai.extension.tts.service.impl;

import com.alibaba.dashscope.legacy_2x.audio.qwen_tts_realtime.QwenTtsRealtime;
import com.alibaba.dashscope.legacy_2x.audio.qwen_tts_realtime.QwenTtsRealtimeCallback;
import com.alibaba.dashscope.legacy_2x.audio.qwen_tts_realtime.QwenTtsRealtimeConfig;
import com.alibaba.dashscope.legacy_2x.audio.qwen_tts_realtime.QwenTtsRealtimeParam;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedConstruction;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class DashScopeSdkClientTest {

    @Test
    void connectsBeforeVoiceUpdateAndForwardsQwenEvents() throws Exception {
        AtomicReference<QwenTtsRealtimeCallback> callback = new AtomicReference<>();
        try (MockedConstruction<QwenTtsRealtime> sockets = mockConstruction(QwenTtsRealtime.class,
                (socket, context) -> {
                    QwenTtsRealtimeParam params = (QwenTtsRealtimeParam) context.arguments().get(0);
                    assertThat(params.getModel()).isEqualTo("qwen3-tts-flash-realtime");
                    callback.set((QwenTtsRealtimeCallback) context.arguments().get(1));
                })) {
            DashScopeRealtimeClient client = create("Cherry");
            List<JsonObject> events = new ArrayList<>();
            List<Integer> closed = new ArrayList<>();
            client.onEvent(events::add);
            client.onClose((code, reason) -> closed.add(code));
            client.connect();
            client.appendText("你好");
            client.commit();
            client.finish();
            JsonObject event = new JsonObject();
            event.addProperty("type", "response.done");
            callback.get().onEvent(event);
            client.close();
            client.close();
            callback.get().onClose(1000, "bye");

            QwenTtsRealtime socket = sockets.constructed().get(0);
            InOrder order = inOrder(socket);
            order.verify(socket).connect();
            order.verify(socket).updateSession(argThat(config -> "Cherry".equals(config.getVoice())
                    && "commit".equals(config.getMode())));
            order.verify(socket).appendText("你好");
            order.verify(socket).commit();
            order.verify(socket).finish();
            order.verify(socket).close();
            order.verifyNoMoreInteractions();
            assertThat(events).containsExactly(event);
            assertThat(closed).containsExactly(1000);
            assertThatThrownBy(client::commit).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void usesServerDefaultWhenVoiceIsAbsent() {
        try (MockedConstruction<QwenTtsRealtime> sockets = mockConstruction(QwenTtsRealtime.class)) {
            DashScopeRealtimeClient client = create(null);
            client.connect();
            verify(sockets.constructed().get(0), never()).updateSession(any(QwenTtsRealtimeConfig.class));
            client.close();
        }
    }

    @Test
    void closingDuringHandshakeMustNotReopenTheCancelledSocket() throws Exception {
        DashScopeRealtimeClient client = create("Cherry");
        try (MockedConstruction<QwenTtsRealtime> sockets = mockConstruction(QwenTtsRealtime.class,
                (socket, context) -> doAnswer(call -> {
                    client.close();
                    return null;
                }).when(socket).connect())) {
            assertThatThrownBy(client::connect).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(client::commit).isInstanceOf(IllegalStateException.class);
            verify(sockets.constructed().get(0)).close();
            verify(sockets.constructed().get(0), never()).updateSession(any(QwenTtsRealtimeConfig.class));
        }
    }

    @Test
    void interruptedConnectionCannotReceiveText() throws Exception {
        try (MockedConstruction<QwenTtsRealtime> sockets = mockConstruction(QwenTtsRealtime.class,
                (socket, context) -> doThrow(new InterruptedException()).when(socket).connect())) {
            DashScopeRealtimeClient client = create("Cherry");
            assertThatThrownBy(client::connect).isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.interrupted()).isTrue();
            assertThatThrownBy(() -> client.appendText("文本")).isInstanceOf(IllegalStateException.class);
            verify(sockets.constructed().get(0)).close();
            verify(sockets.constructed().get(0), never()).updateSession(any(QwenTtsRealtimeConfig.class));
        } finally {
            Thread.interrupted();
        }
    }

    private DashScopeRealtimeClient create(String voice) {
        return DashScopeRealtimeClient.create("test", "qwen3-tts-flash-realtime", voice);
    }
}
