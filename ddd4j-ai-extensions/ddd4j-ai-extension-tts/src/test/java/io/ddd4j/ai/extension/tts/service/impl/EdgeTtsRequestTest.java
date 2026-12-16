package io.ddd4j.ai.extension.tts.service.impl;

import io.github.whitemagic2014.tts.TTS;
import io.github.whitemagic2014.tts.bean.Voice;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.Mockito;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EdgeTtsRequestTest {

    @Test
    void passesTextAndFullVoiceToSdk() throws Exception {
        List<Object> args = new ArrayList<>();
        try (MockedConstruction<TTS> construction = Mockito.mockConstruction(TTS.class,
                Mockito.withSettings().defaultAnswer(Mockito.RETURNS_SELF), (sdk, context) -> {
                    args.addAll(context.arguments());
                    ByteArrayOutputStream sound = new ByteArrayOutputStream();
                    sound.write(42);
                    when(sdk.transToAudioStream()).thenReturn(sound);
                })) {
            byte[] audio = new EdgeTtsService("zh-CN-XiaoxiaoNeural").synthesize("订单已确认", null);
            assertThat(audio).containsExactly(42);
            assertThat(construction.constructed()).hasSize(1);
            assertThat(args).hasSize(2);
            assertThat(args.get(1)).isEqualTo("订单已确认");
            Voice voice = (Voice) args.get(0);
            assertThat(voice.getLocale()).isEqualTo("zh-CN");
            assertThat(voice.getName()).isEqualTo("Microsoft Server Speech Text to Speech Voice (zh-CN, XiaoxiaoNeural)");
            assertThat(voice.getShortName()).isEqualTo("zh-CN-XiaoxiaoNeural");
        }
    }

    @Test
    void overridesVoiceAndProsodyForStream() throws Exception {
        List<Object> args = new ArrayList<>();
        try (MockedConstruction<TTS> construction = Mockito.mockConstruction(TTS.class,
                Mockito.withSettings().defaultAnswer(Mockito.RETURNS_SELF), (sdk, context) -> {
                    args.addAll(context.arguments());
                    ByteArrayOutputStream sound = new ByteArrayOutputStream();
                    sound.write(42);
                    when(sdk.transToAudioStream()).thenReturn(sound);
                })) {
            EdgeTtsService service = new EdgeTtsService("zh-CN-XiaoxiaoNeural", 12, -10, 8);
            assertThat(service.streamSynthesize("Say <hello> & goodbye", "en-US-JennyNeural").blockFirst())
                    .containsExactly(42);
            assertThat(((Voice) args.get(0)).getLocale()).isEqualTo("en-US");
            assertThat(args.get(1)).isEqualTo("Say <hello> & goodbye");
            TTS sdk = construction.constructed().get(0);
            verify(sdk).voiceRate("+12%");
            verify(sdk).voiceVolume("-10%");
            verify(sdk).voicePitch("+8Hz");
        }
    }

    @Test
    void rejectsInvalidInputBeforeCallingSdk() {
        EdgeTtsService service = new EdgeTtsService("zh-CN-XiaoxiaoNeural");
        assertThatThrownBy(() -> service.synthesize(" ", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.synthesize("测试", "bad'/>")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdgeTtsService("zh-CN-XiaoxiaoNeural", -100, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdgeTtsService("zh-CN-XiaoxiaoNeural", 0, 101, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdgeTtsService("zh-CN-XiaoxiaoNeural", 0, 0, 101))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
