package io.ddd4j.ai.samples.asr;

import io.ddd4j.ai.extension.asr.service.AudioFormat;
import io.ddd4j.ai.extension.asr.service.impl.WavConverter;
import io.ddd4j.ai.extension.asr.service.impl.WhisperCliAsrService;
import io.ddd4j.ai.extension.asr.service.impl.WhisperCppAsrService;

import java.nio.file.Files;
import java.nio.file.Path;

class AsrApplication {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            byte[] silence = new byte[44100 * 2 * 2];
            float[] samples = WavConverter.toFloatMono16k(silence, AudioFormat.wav44100Stereo16());
            System.out.println("预处理演示，1 秒静音转为单声道采样点数 = " + samples.length);
            System.out.println("实际转写需要两个参数，依次为 ggml 模型文件和 WAV 音频文件。");
            return;
        }
        if ("--cli".equals(args[0])) {
            if (args.length != 4) {
                throw new IllegalArgumentException("用法 --cli whisper-cli绝对路径 ggml模型 WAV文件");
            }
            WhisperCliAsrService service = new WhisperCliAsrService(Path.of(args[1]), Path.of(args[2]));
            System.out.println(service.transcribe(Path.of(args[3]).toFile()));
            return;
        }
        if (args.length != 2 || !Files.isRegularFile(Path.of(args[0])) || !Files.isRegularFile(Path.of(args[1]))) {
            throw new IllegalArgumentException("请提供可读取的模型文件和 WAV 文件");
        }
        AsrSample sample = new AsrSample(new WhisperCppAsrService(args[0]));
        System.out.println(sample.transcribeFile(Path.of(args[1]).toFile()));
    }
}
