package io.ddd4j.ai.extension.asr.service.impl;

import io.ddd4j.ai.extension.asr.service.AudioFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WhisperCliAsrServiceTest {

    @TempDir
    Path folder;

    private static Path javaBinary() {
        return Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
    }

    @Test
    void limitsExecutableModelAndAudioBeforeStartingProcess() throws Exception {
        Path model = Files.writeString(folder.resolve("model file.bin"), "lmgg");
        Path invalid = Files.writeString(folder.resolve("invalid.wav"), "not audio");
        assertThatThrownBy(() -> new WhisperCliAsrService(Path.of("relative"), model))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WhisperCliAsrService(javaBinary(), folder.resolve("missing")))
                .isInstanceOf(IllegalArgumentException.class);
        WhisperCliAsrService service = new WhisperCliAsrService(javaBinary(), model);
        assertThatThrownBy(() -> service.transcribe(invalid.toFile())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.transcribe(new byte[0], AudioFormat.wav44100Stereo16()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.transcribe(new byte[16 * 1024 * 1024 + 1], AudioFormat.wav44100Stereo16()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.transcribe(new byte[24], new AudioFormat(1, 1, 16, true)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void normalizesPcmAndRespectsWavMetadataBeforeFallback() throws Exception {
        Path wav = folder.resolve("speech input.wav");
        WhisperCliAsrService.writeWave(new byte[44100 * 2 * 2], AudioFormat.wav44100Stereo16(), wav);
        Path copy = folder.resolve("second.wav");
        byte[] content = Files.readAllBytes(wav);
        WhisperCliAsrService.writeWave(content, AudioFormat.wav44100Stereo16(), copy);
        try (AudioInputStream input = AudioSystem.getAudioInputStream(copy.toFile())) {
            assertThat(input.getFormat().getSampleRate()).isEqualTo(16000f);
            assertThat(input.getFormat().getChannels()).isEqualTo(1);
            assertThat(input.getFormat().getSampleSizeInBits()).isEqualTo(16);
            assertThat(input.getFrameLength()).isBetween(15995L, 16005L);
        }
        assertThatThrownBy(() -> WhisperCliAsrService.writeWave(Arrays.copyOf(content, 128),
                AudioFormat.wav44100Stereo16(), copy)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void returnsStdoutWithoutMixingDiagnosticsOrExposingErrors() throws Exception {
        assertThat(WhisperCliAsrService.collect(start("ok"), Duration.ofSeconds(20))).isEqualTo("订单已确认");
        assertThatThrownBy(() -> WhisperCliAsrService.collect(start("failed"), Duration.ofSeconds(20)))
                .isInstanceOf(IOException.class).hasMessageContaining("17").hasMessageNotContaining("private");
        assertThatThrownBy(() -> WhisperCliAsrService.collect(start("empty"), Duration.ofSeconds(20)))
                .isInstanceOf(IOException.class).hasMessageContaining("空");
    }

    @Test
    void terminatesLongRunningAndUnboundedProcesses() throws Exception {
        Process waiting = start("sleep");
        assertThatThrownBy(() -> WhisperCliAsrService.collect(waiting, Duration.ofMillis(100)))
                .isInstanceOf(IOException.class).hasMessageContaining("超时");
        assertThat(waiting.isAlive()).isFalse();
        Process large = start("large");
        assertThatThrownBy(() -> WhisperCliAsrService.collect(large, Duration.ofSeconds(20)))
                .isInstanceOf(IOException.class).hasMessageContaining("超出");
        assertThat(large.isAlive()).isFalse();
    }

    private static Process start(String mode) throws Exception {
        Path classes = Path.of(Child.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return new ProcessBuilder(javaBinary().toString(), "-cp", classes.toString(), Child.class.getName(), mode)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
    }

    static class Child {

        public static void main(String[] args) throws Exception {
            System.err.println("private diagnostic");
            switch (args[0]) {
                case "ok":
                    System.out.println("  订单已确认 ");
                    break;
                case "failed":
                    System.out.println("private");
                    System.exit(17);
                    break;
                case "large":
                    System.out.write(new byte[1024 * 1024]);
                    System.out.flush();
                    Thread.sleep(30000);
                    break;
                case "sleep":
                    Thread.sleep(30000);
                    break;
                default:
                    break;
            }
        }
    }
}
