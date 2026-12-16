package io.ddd4j.ai.samples.tts;

import io.ddd4j.ai.extension.tts.chunk.TextChunker;
import io.ddd4j.ai.extension.tts.service.impl.EdgeTtsService;
import io.ddd4j.ai.extension.tts.service.impl.LocalSayTtsService;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

class TtsApplication {

    private static final String DEFAULT_VOICE = "zh-CN-XiaoxiaoNeural";

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            TextChunker chunker = TextChunker.defaultChunker();
            for (String delta : List.of("订单已", "确认。", "预计明天下午", "送达。", "感谢您的耐心等待！")) {
                chunker.feed(delta).forEach(System.out::println);
            }
            String tail = chunker.flush();
            if (StringUtils.hasLength(tail)) {
                System.out.println(tail);
            }
            System.out.println("以上仅演示分句。调用 Edge 合成需要传入文本和新 MP3 文件路径。");
            return;
        }
        if (args.length == 1 && "--voices".equals(args[0])) {
            System.out.println("常用 Edge 音色示例（离线）");
            System.out.println(DEFAULT_VOICE + " 普通话 晓晓");
            System.out.println("zh-CN-YunxiNeural 普通话 云希");
            System.out.println("en-US-JennyNeural 英语 Jenny");
            return;
        }
        if ("--say".equals(args[0])) {
            if (args.length < 2 || args.length > 3) {
                throw new IllegalArgumentException("用法 标准输入文本 | --say 新文件.aiff [本机音色]");
            }
            System.out.println(say(System.in, Path.of(args[1]), args.length == 3 ? args[2] : null));
            return;
        }
        if (args.length < 2 || args.length > 6) {
            throw new IllegalArgumentException("用法 文本 新文件.mp3 [音色 [语速百分比 [音量百分比 [音高Hz]]]]");
        }
        String voice = args.length > 2 ? args[2] : DEFAULT_VOICE;
        TtsSample sample = new TtsSample(new EdgeTtsService(DEFAULT_VOICE, parameter(args, 3),
                parameter(args, 4), parameter(args, 5)));
        System.out.println(sample.save(args[0], voice, Path.of(args[1])));
    }

    static Path say(InputStream input, Path output, String voice) throws Exception {
        if (!output.toString().toLowerCase(Locale.ROOT).endsWith(".aiff")) {
            throw new IllegalArgumentException("本地 say 输出请使用 .aiff 文件");
        }
        byte[] data = input.readNBytes(4097);
        if (data.length > 4096) {
            throw new IllegalArgumentException("本地输入超过 4096 字节");
        }
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString().strip();
        return new TtsSample(new LocalSayTtsService()).save(text, voice, output);
    }

    private static int parameter(String[] args, int index) {
        try {
            return args.length > index ? Integer.parseInt(args[index]) : 0;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("语速、音量和音高需要填写整数增量");
        }
    }
}
