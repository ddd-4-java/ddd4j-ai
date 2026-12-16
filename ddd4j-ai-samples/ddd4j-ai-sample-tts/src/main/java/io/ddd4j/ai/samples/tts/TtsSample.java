package io.ddd4j.ai.samples.tts;

import io.ddd4j.ai.extension.tts.service.TtsService;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Objects;

/**
 * 文本转语音组件使用示例，支持 Edge MP3 和本地 say AIFF。
 *
 * <p>前提：引入 {@code ddd4j-ai-extension-tts}，默认音色
 * {@code ddd4j.ai.tts.edge.default-voice=zh-CN-XiaoxiaoNeural}，需外网访问 Edge 服务。
 *
 * @author ddd4j
 */
@Component
public class TtsSample {

    private final TtsService ttsService;

    /**
     * 构造 TtsSample。
     *
     * @param ttsService TTS 语音合成服务
     */
    public TtsSample(TtsService ttsService) {
        this.ttsService = ttsService;
    }

    /**
     * 合成完整音频字节。
     *
     * @param text 文本内容
     * @return 执行结果
     * @throws Exception 执行过程中出现异常时抛出
     */
    public byte[] speak(String text) throws Exception {
        return ttsService.synthesize(text, null);
    }

    /**
     * 流式合成（当前为整段单元素流）。
     *
     * @param text 文本内容
     * @return 响应式数据流
     */
    public Flux<byte[]> speakStream(String text) {
        return ttsService.streamSynthesize(text, null);
    }

    /**
     * 使用指定音色合成一次，按文件类型校验音频头后创建新文件。
     *
     * @param text 待播报的纯文本
     * @param voice 音色 shortName，为空时使用默认音色
     * @param output 目标文件
     * @return 实际写入的文件路径
     * @throws Exception 参数无效、合成失败或文件无法创建
     */
    public Path save(String text, String voice, Path output) throws Exception {
        if (!StringUtils.hasText(text) || text.length() > 4096) {
            throw new IllegalArgumentException("合成文本应为 1 到 4096 个字符");
        }
        if (!Files.notExists(output, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(output.toAbsolutePath().getParent())
                || !Files.isWritable(output.toAbsolutePath().getParent())) {
            throw new IllegalArgumentException("请在可写目录下指定尚不存在的音频文件");
        }
        byte[] audio = ttsService.synthesize(text, voice);
        if (Objects.isNull(audio) || audio.length < 4) {
            throw new IllegalStateException("语音服务未返回有效音频");
        }
        if (output.toString().toLowerCase(Locale.ROOT).endsWith(".aiff")) {
            AudioFileFormat file = AudioSystem.getAudioFileFormat(new ByteArrayInputStream(audio));
            if (!AudioFileFormat.Type.AIFF.equals(file.getType()) || file.getFrameLength() <= 0) {
                throw new IllegalStateException("缺少有效的 AIFF 音频帧");
            }
        } else {
            // JDK 自带的 Java Sound 不含 MP3 解码器，这里只做文件头检查。
            boolean id3 = audio[0] == 'I' && audio[1] == 'D' && audio[2] == '3';
            boolean frame = (audio[0] & 0xff) == 0xff && (audio[1] & 0xe6) == 0xe2;
            if (!id3 && !frame) {
                throw new IllegalStateException("音频缺少 ID3 或 MP3 帧头");
            }
        }
        return Files.write(output, audio, StandardOpenOption.CREATE_NEW);
    }
}
