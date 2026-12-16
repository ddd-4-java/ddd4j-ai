package io.ddd4j.ai.extension.tts.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LocalSayTtsServiceTest {

    @Test
    void rejectsEmptyLargeMarkupAndInvalidVoiceBeforeLaunching() {
        LocalSayTtsService speech = new LocalSayTtsService();
        for (String text : List.of(" ", "中".repeat(1025), "示例[[slnc 999999]]", "hello\u0000there")) {
            assertThatThrownBy(() -> speech.synthesize(text, null)).isInstanceOf(IllegalArgumentException.class);
        }
        for (String voice : List.of("-f", "--output-file=test", "-n remote", "../elsewhere", "?", "X\n-v Y")) {
            assertThatThrownBy(() -> speech.synthesize("订单", voice)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void passesTextOnlyViaStdinAndDoesNotAcceptOptionsInVoice() throws Exception {
        Path path = Path.of("private-folder", "voice.aiff").toAbsolutePath();
        ProcessBuilder builder = LocalSayTtsService.command(path, "Bad News");
        assertThat(builder.command()).containsExactly("/usr/bin/say", "--file-format=AIFF", "-o",
                path.toString(), "-f", "-", "-v", "Bad News");
        assertThat(LocalSayTtsService.command(path, "  ").command()).doesNotContain("-v");
        assertThat(builder.environment()).isEmpty();
        Process process = mock(Process.class);
        ByteArrayOutputStream input = new ByteArrayOutputStream();
        when(process.getOutputStream()).thenReturn(input);
        when(process.waitFor(anyLong(), eq(TimeUnit.SECONDS))).thenReturn(true);
        LocalSayTtsService.render(process, "-o /tmp/not-an-option 中文");
        assertThat(input.toString(StandardCharsets.UTF_8)).isEqualTo("-o /tmp/not-an-option 中文");
    }

    @Test
    void killsTimedOutProcessAndRejectsNonzeroExit() throws Exception {
        Process process = mock(Process.class);
        when(process.getOutputStream()).thenReturn(new ByteArrayOutputStream());
        when(process.waitFor(anyLong(), eq(TimeUnit.SECONDS))).thenReturn(false, true, true);
        when(process.isAlive()).thenReturn(true, false);
        when(process.descendants()).thenReturn(Stream.empty());
        when(process.destroyForcibly()).thenReturn(process);
        assertThatThrownBy(() -> LocalSayTtsService.render(process, "生成语音"))
                .isInstanceOf(IOException.class).hasMessageContaining("超时");
        verify(process).destroyForcibly();
        when(process.exitValue()).thenReturn(5);
        assertThatThrownBy(() -> LocalSayTtsService.render(process, "生成语音"))
                .isInstanceOf(IOException.class).hasMessageContaining("5");
    }

    @Test
    @EnabledOnOs(OS.MAC)
    void rendersRealAiffWithSystemVoiceAndSingleElementStream() throws Exception {
        LocalSayTtsService service = new LocalSayTtsService();
        byte[] audio = service.synthesize("Hello, the order is confirmed.", null);
        assertAudio(audio);
        byte[] streamed = service.streamSynthesize("Hello.", null).single().block(Duration.ofSeconds(60));
        assertAudio(streamed);
    }

    private static void assertAudio(byte[] bytes) throws Exception {
        AudioFileFormat file = AudioSystem.getAudioFileFormat(new ByteArrayInputStream(bytes));
        assertThat(file.getType()).isEqualTo(AudioFileFormat.Type.AIFF);
        assertThat(file.getFrameLength()).isPositive();
    }
}
