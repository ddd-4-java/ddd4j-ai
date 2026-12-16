package io.ddd4j.ai.extension.asr.service.impl;

import io.ddd4j.ai.extension.asr.service.AsrService;
import io.ddd4j.ai.extension.asr.service.AudioFormat;
import org.springframework.util.StringUtils;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat.Encoding;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 在独立进程中运行本地 whisper-cli，避免 Java 原生绑定与本机动态库版本不匹配。
 * 可执行文件和模型路径应由受信任的应用配置提供。每次调用只处理一段短语音。
 */
public final class WhisperCliAsrService implements AsrService {

    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_OUTPUT = 64 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(90);
    private final Path executable;
    private final Path model;

    /**
     * 绑定本地可执行文件和模型，允许 Homebrew 等包管理器提供的可执行文件软链接。
     *
     * @param executable whisper-cli 绝对路径
     * @param model 本地 ggml 模型路径
     */
    public WhisperCliAsrService(Path executable, Path model) {
        if (Objects.isNull(executable) || !executable.isAbsolute() || !Files.isRegularFile(executable)
                || !Files.isExecutable(executable)) {
            throw new IllegalArgumentException("需要本地 whisper-cli 可执行文件的绝对路径");
        }
        if (Objects.isNull(model) || !Files.isRegularFile(model) || !Files.isReadable(model)) {
            throw new IllegalArgumentException("需要可读取的本地 ggml 模型");
        }
        try {
            this.executable = executable.toRealPath();
            this.model = model.toRealPath();
        } catch (IOException ex) {
            throw new IllegalArgumentException("无法解析本地语音识别程序或模型的路径", ex);
        }
    }

    /**
     * 按 WAV 元数据识别语音，拒绝无文件头的字节。
     *
     * @param wav 带 WAV 头的本地普通文件
     * @return 去除首尾空白的转写文本
     * @throws IOException 读取文件或本地识别失败
     * @throws InterruptedException 当前调用被中断
     */
    public String transcribe(File wav) throws IOException, InterruptedException {
        return transcribe(wav, null);
    }

    @Override
    public String transcribe(File audio, AudioFormat format) throws IOException, InterruptedException {
        if (Objects.isNull(audio) || !Files.isRegularFile(audio.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("语音输入必须是本地普通文件");
        }
        byte[] bytes;
        try (InputStream input = Files.newInputStream(audio.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(MAX_BYTES + 1);
        }
        return transcribe(bytes, format);
    }

    @Override
    public String transcribe(byte[] audio, AudioFormat format) throws IOException, InterruptedException {
        if (Objects.isNull(audio) || audio.length == 0 || audio.length > MAX_BYTES) {
            throw new IllegalArgumentException("音频不能为空且不能超过 16 MiB");
        }
        Path wav = Files.createTempFile("ddd4j-whisper-", ".wav");
        try {
            writeWave(audio, format, wav);
            ProcessBuilder command = new ProcessBuilder(executable.toString(), "-m", model.toString(),
                    "-l", "auto", "-f", wav.toAbsolutePath().toString(), "-np", "-nt", "-ng");
            // 本地命令不继承应用密钥。诊断输出可能包含音频路径或片段，仅接收转写结果。
            command.environment().clear();
            command.redirectError(ProcessBuilder.Redirect.DISCARD);
            return collect(command.start(), TIMEOUT);
        } finally {
            Files.deleteIfExists(wav);
        }
    }

    static void writeWave(byte[] bytes, AudioFormat fallback, Path output) throws IOException {
        try (AudioInputStream source = openAudio(bytes, fallback)) {
            javax.sound.sampled.AudioFormat format = source.getFormat();
            int channels = format.getChannels();
            int bits = format.getSampleSizeInBits();
            float rate = format.getSampleRate();
            long frames = source.getFrameLength();
            if (!Float.isFinite(rate) || rate < 8000 || rate > 48000 || channels < 1 || channels > 2
                    || (bits != 8 && bits != 16 && bits != 24) || format.getFrameSize() != channels * bits / 8
                    || (!Encoding.PCM_SIGNED.equals(format.getEncoding())
                        && !Encoding.PCM_UNSIGNED.equals(format.getEncoding()))
                    || frames <= 0 || frames > rate * 120 || frames * format.getFrameSize() > source.available()) {
                throw new IllegalArgumentException("需要完整的 8 至 48 kHz 单声道或双声道 PCM，最长 120 秒");
            }
            javax.sound.sampled.AudioFormat target = new javax.sound.sampled.AudioFormat(
                    WavConverter.TARGET_SAMPLE_RATE, 16, 1, true, false);
            try (AudioInputStream normalized = AudioSystem.getAudioInputStream(target, source)) {
                AudioSystem.write(normalized, AudioFileFormat.Type.WAVE, output.toFile());
            }
        } catch (UnsupportedAudioFileException ex) {
            throw new IllegalArgumentException("无法读取 WAV 文件头");
        }
    }

    private static AudioInputStream openAudio(byte[] bytes, AudioFormat fallback)
            throws IOException, UnsupportedAudioFileException {
        ByteArrayInputStream source = new ByteArrayInputStream(bytes);
        if (bytes.length >= 4 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F') {
            return AudioSystem.getAudioInputStream(source);
        }
        if (Objects.isNull(fallback)) {
            throw new IllegalArgumentException("裸 PCM 需要显式指定音频格式");
        }
        javax.sound.sampled.AudioFormat raw = new javax.sound.sampled.AudioFormat(fallback.sampleRate(),
                fallback.bitsPerSample(), fallback.channels(), fallback.signed(), false);
        int stride = raw.getFrameSize();
        if (stride <= 0 || bytes.length % stride != 0) {
            throw new IllegalArgumentException("裸 PCM 长度与采样格式不匹配");
        }
        return new AudioInputStream(source, raw, bytes.length / stride);
    }

    static String collect(Process child, Duration timeout) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        FutureTask<byte[]> result = new FutureTask<>(() -> {
            try (InputStream output = child.getInputStream()) {
                return output.readNBytes(MAX_OUTPUT + 1);
            }
        });
        Thread reader = new Thread(result, "whisper-cli-output");
        reader.setDaemon(true);
        try {
            child.getOutputStream().close();
            reader.start();
            byte[] bytes = result.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (bytes.length > MAX_OUTPUT) {
                throw new IOException("whisper-cli 输出超出 64 KiB");
            }
            if (!child.waitFor(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                throw new TimeoutException();
            }
            if (child.exitValue() != 0) {
                throw new IOException("whisper-cli 退出码 " + child.exitValue());
            }
            String text = new String(bytes, StandardCharsets.UTF_8).strip();
            if (!StringUtils.hasText(text)) {
                throw new IOException("whisper-cli 返回空文本");
            }
            return text;
        } catch (TimeoutException ex) {
            throw new IOException("whisper-cli 识别超时", ex);
        } catch (ExecutionException ex) {
            throw new IOException("无法读取 whisper-cli 输出", ex.getCause());
        } finally {
            result.cancel(true);
            if (child.isAlive()) {
                child.descendants().forEach(ProcessHandle::destroyForcibly);
                if (!child.destroyForcibly().waitFor(2, TimeUnit.SECONDS)) {
                    throw new IOException("whisper-cli 进程未能终止");
                }
            }
        }
    }
}
