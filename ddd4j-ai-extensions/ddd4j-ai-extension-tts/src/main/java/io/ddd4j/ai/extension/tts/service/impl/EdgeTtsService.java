package io.ddd4j.ai.extension.tts.service.impl;

import io.ddd4j.ai.extension.tts.service.TtsService;
import io.github.whitemagic2014.tts.TTS;
import io.github.whitemagic2014.tts.bean.Voice;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

import java.io.ByteArrayOutputStream;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Edge TTS 实现：调用微软免费在线合成服务（无需密钥），输出 mp3 流。
 *
 * <p><b>关于流式语义</b>：whitemagic tts-edge-java 不暴露 mp3 帧级回调，因此
 * {@link #streamSynthesize(String, String)} 当前实现是先阻塞合成完整 mp3，再以
 * <b>单元素</b> {@code Flux<byte[]} 返回。若业务方需要真正帧级流式，应改用
 * {@link DashScopeRealtimeTtsService}（基于 DashScope WebSocket Realtime API，TTFA ~97ms）。
 *
 * <p>本类保留此实现是作为：
 * <ul>
 *   <li>无 DashScope API key 时的兜底后端</li>
 *   <li>{@code FallbackTtsRouter} 链路中的次选</li>
 * </ul>
 *
 * @author ddd4j
 */
@Slf4j
public class EdgeTtsService implements TtsService {

    private static final Pattern SHORT_NAME = Pattern.compile(
            "([a-z]{2,3}-(?:[A-Z]{2}|[0-9]{3})(?:-[a-zA-Z]{2,20})?)-([A-Za-z0-9]+Neural)");

    private final String defaultVoice;
    private final String rate;
    private final String volume;
    private final String pitch;

    /**
     * 创建 Edge TTS 实现。
     *
     * @param defaultVoice 默认音色 shortName（voice 为空时使用）
     */
    public EdgeTtsService(String defaultVoice) {
        this(defaultVoice, 0, 0, 0);
    }

    /**
     * 创建带语音参数的 Edge 实现。每次合成独立构建 SDK 客户端。
     *
     * @param defaultVoice 默认音色 shortName
     * @param ratePercent 语速增量，-99 到 100
     * @param volumePercent 音量增量，-100 到 100
     * @param pitchHz 音高增量，-100 到 100 赫兹
     */
    public EdgeTtsService(String defaultVoice, int ratePercent, int volumePercent, int pitchHz) {
        if (ratePercent < -99 || ratePercent > 100 || volumePercent < -100 || volumePercent > 100
                || pitchHz < -100 || pitchHz > 100) {
            throw new IllegalArgumentException("语速需为 -99 到 100，音量和音高需为 -100 到 100");
        }
        this.defaultVoice = defaultVoice;
        this.rate = String.format(Locale.ROOT, "%+d%%", ratePercent);
        this.volume = String.format(Locale.ROOT, "%+d%%", volumePercent);
        this.pitch = String.format(Locale.ROOT, "%+dHz", pitchHz);
    }

    @Override
    public byte[] synthesize(String text, String voice) throws Exception {
        if (!StringUtils.hasText(text)) {
            throw new IllegalArgumentException("待合成文本不能为空");
        }
        String shortName = StringUtils.hasText(voice) ? voice : defaultVoice;
        Matcher parts = SHORT_NAME.matcher(Objects.toString(shortName, ""));
        if (!parts.matches()) {
            throw new IllegalArgumentException("请提供有效的 Edge 音色 shortName");
        }
        // SDK 的 SSML 使用 locale 和 name，仅传 shortName 会在请求中写入 null。
        Voice target = new Voice();
        target.setShortName(shortName);
        target.setLocale(parts.group(1));
        target.setName("Microsoft Server Speech Text to Speech Voice (" + parts.group(1) + ", " + parts.group(2) + ")");
        TTS sdk = new TTS(target, text).formatMp3().voiceRate(rate).voiceVolume(volume).voicePitch(pitch);
        try (ByteArrayOutputStream out = sdk.transToAudioStream()) {
            if (Objects.isNull(out) || out.size() == 0) {
                throw new IllegalStateException("Edge 未返回音频");
            }
            return out.toByteArray();
        }
    }

    @Override
    public Flux<byte[]> streamSynthesize(String text, String voice) {
        // Edge TTS 客户端限制：整段合成后才返回 mp3 字节，因此用单元素 Flux 暴露
        // 真正的帧级流式请用 DashScopeRealtimeTtsService
        log.debug("EdgeTtsService.streamSynthesize：单元素流（whitemagic SDK 不支持帧级流式）");
        return Flux.defer(() -> {
            try {
                return Flux.just(synthesize(text, voice));
            } catch (Exception e) {
                return Flux.error(e);
            }
        });
    }
}
