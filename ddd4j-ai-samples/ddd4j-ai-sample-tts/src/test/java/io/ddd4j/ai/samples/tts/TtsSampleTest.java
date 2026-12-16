package io.ddd4j.ai.samples.tts;

import io.ddd4j.ai.extension.tts.service.TtsService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class TtsSampleTest {

    @Test
    void preservesVoiceAndNeverOverwritesExistingFile(@TempDir Path folder) throws Exception {
        TtsService service = mock(TtsService.class);
        byte[] mp3 = {(byte) 0xff, (byte) 0xf3, 0x61, 0x00};
        when(service.synthesize("发货", "zh-CN-YunxiNeural")).thenReturn(mp3);
        TtsSample sample = new TtsSample(service);
        Path file = folder.resolve("answer.mp3");
        assertThat(sample.save("发货", "zh-CN-YunxiNeural", file)).hasBinaryContent(mp3);
        assertThatThrownBy(() -> sample.save("再次合成", null, file)).isInstanceOf(IllegalArgumentException.class);
        verify(service).synthesize("发货", "zh-CN-YunxiNeural");
        verifyNoMoreInteractions(service);
    }

    @Test
    void rejectsEmptyOrNonAudioResponsesAndInvalidOptions(@TempDir Path folder) throws Exception {
        TtsService service = mock(TtsService.class);
        when(service.synthesize("发货", null)).thenReturn(new byte[0], new byte[]{1, 2, 3, 4});
        TtsSample sample = new TtsSample(service);
        Path file = folder.resolve("answer.mp3");
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> sample.save("发货", null, file)).isInstanceOf(IllegalStateException.class);
            assertThat(file).doesNotExist();
        }
        assertThatThrownBy(() -> TtsApplication.main(new String[]{"发货", file.toString(), "zh-CN-YunxiNeural", "200"}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(file).doesNotExist();
    }

    @Test
    void localModeChecksOutputAndBoundsInputBeforeLaunching(@TempDir Path folder) {
        assertThatThrownBy(() -> TtsApplication.say(new ByteArrayInputStream("test".getBytes(StandardCharsets.UTF_8)),
                folder.resolve("file.mp3"), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TtsApplication.say(new ByteArrayInputStream(new byte[4097]),
                folder.resolve("file.aiff"), null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(folder.resolve("file.aiff")).doesNotExist();
    }
}
