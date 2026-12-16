package io.ddd4j.ai.extension.tts.service.impl;

import io.ddd4j.ai.extension.tts.service.TtsService;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 显式选择的 macOS 本地合成服务。文本仅经标准输入交给系统 say，输出为 AIFF。
 * 不注册默认 Bean，不向其他语音服务回退。
 */
public final class LocalSayTtsService implements TtsService {

    private static final Path SAY = Path.of("/usr/bin/say");
    private static final int MAX_AUDIO_BYTES = 32 * 1024 * 1024;
    private static final Pattern VOICE = Pattern.compile("[\\p{L}][\\p{L}\\p{M}\\p{N} .()（）'_-]{0,79}");

    /** 创建使用系统本地语音的服务，无需密钥。 */
    public LocalSayTtsService() {
    }

    @Override
    public byte[] synthesize(String text, String voice) throws IOException, InterruptedException {
        if (!StringUtils.hasText(text) || text.length() > 1024 || text.contains("[[")
                || text.chars().anyMatch(c -> Character.isISOControl(c) && !Character.isWhitespace(c))) {
            throw new IllegalArgumentException("本机语音仅接受 1 至 1024 字符的纯文本，禁止嵌入朗读指令");
        }
        if (StringUtils.hasText(voice) && !VOICE.matcher(voice).matches()) {
            throw new IllegalArgumentException("请使用已安装的 macOS 音色名称");
        }
        if (!Files.isRegularFile(SAY) || !Files.isExecutable(SAY)) {
            throw new IOException("需要本机 macOS /usr/bin/say");
        }
        Path directory = Files.createTempDirectory("ddd4j-say-");
        Path audio = directory.resolve("speech.aiff");
        try {
            render(command(audio, voice).start(), text);
            return readAudio(audio);
        } finally {
            try {
                Files.deleteIfExists(audio);
            } finally {
                Files.deleteIfExists(directory);
            }
        }
    }

    @Override
    public Flux<byte[]> streamSynthesize(String text, String voice) {
        return Mono.fromCallable(() -> synthesize(text, voice))
                .subscribeOn(Schedulers.boundedElastic()).flux();
    }

    static ProcessBuilder command(Path output, String voice) {
        // 仅靠 .aiff 扩展名，部分系统语音实际生成 AIFC，需显式指定 AIFF。
        ProcessBuilder command = new ProcessBuilder(SAY.toString(), "--file-format=AIFF",
                "-o", output.toAbsolutePath().toString(), "-f", "-");
        if (StringUtils.hasText(voice)) {
            command.command().add("-v");
            command.command().add(voice);
        }
        command.environment().clear();
        command.redirectError(ProcessBuilder.Redirect.DISCARD);
        command.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        return command;
    }

    static void render(Process process, String text) throws IOException, InterruptedException {
        try {
            try (OutputStream input = process.getOutputStream()) {
                input.write(text.getBytes(StandardCharsets.UTF_8));
            }
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                throw new IOException("本地语音合成超时");
            }
            if (process.exitValue() != 0) {
                throw new IOException("本地语音合成失败，退出码 " + process.exitValue());
            }
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                if (!process.destroyForcibly().waitFor(2, TimeUnit.SECONDS)) {
                    throw new IOException("本地语音进程未能终止");
                }
            }
        }
    }

    private static byte[] readAudio(Path audio) throws IOException {
        if (!Files.isRegularFile(audio, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("本机未生成音频文件");
        }
        try (InputStream input = Files.newInputStream(audio, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_AUDIO_BYTES + 1);
            if (bytes.length == 0 || bytes.length > MAX_AUDIO_BYTES) {
                throw new IOException("本地音频为空或超过 32 MiB");
            }
            AudioFileFormat file = AudioSystem.getAudioFileFormat(new ByteArrayInputStream(bytes));
            if (!AudioFileFormat.Type.AIFF.equals(file.getType()) || file.getFrameLength() <= 0
                    || file.getFormat().getFrameSize() <= 0
                    || (long) file.getFrameLength() * file.getFormat().getFrameSize() > bytes.length) {
                throw new IOException("本地服务未生成有效的 AIFF 音频");
            }
            return bytes;
        } catch (UnsupportedAudioFileException ex) {
            throw new IOException("无法解析本机生成的 AIFF 音频", ex);
        }
    }
}
