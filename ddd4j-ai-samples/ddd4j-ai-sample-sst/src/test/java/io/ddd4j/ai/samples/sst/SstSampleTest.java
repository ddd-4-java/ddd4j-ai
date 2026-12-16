package io.ddd4j.ai.samples.sst;

import com.microsoft.cognitiveservices.speech.SpeechConfig;
import io.ddd4j.ai.extension.sst.service.SpeechService;
import io.ddd4j.ai.extension.sst.service.impl.FFmpegService;
import io.ddd4j.ai.extension.sst.vo.TTSResultVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SstSampleTest {

    @Test
    void refusesEmptyAudioBeforeSavingAFile(@Mock SpeechService<SpeechConfig> speech) throws Exception {
        SstSample sample = new SstSample(speech, new FFmpegService());
        when(speech.tts(null, "订单")).thenReturn(TTSResultVO.builder().audio(null).build(),
                TTSResultVO.builder().audio(new byte[]{1, 2}).build());
        assertThatThrownBy(() -> sample.speak("订单")).isInstanceOf(IllegalStateException.class);
        assertThat(sample.speak("订单")).containsExactly(1, 2);
    }
}
