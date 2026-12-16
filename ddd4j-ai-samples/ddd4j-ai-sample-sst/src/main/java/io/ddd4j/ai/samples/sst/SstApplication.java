package io.ddd4j.ai.samples.sst;

import io.ddd4j.ai.extension.sst.properties.AzureSpeechProperties;
import io.ddd4j.ai.extension.sst.service.impl.AzureSpeechService;
import io.ddd4j.ai.extension.sst.service.impl.FFmpegService;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

@SpringBootApplication(proxyBeanMethods = false)
@Import({AzureSpeechProperties.class, AzureSpeechService.class, FFmpegService.class})
class SstApplication {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("Azure Speech 需要设置 AZURE_SPEECH_KEY 和 AZURE_SPEECH_REGION，再传入文本和新 MP3 路径。");
            return;
        }
        if (args.length != 2 || !StringUtils.hasText(System.getenv("AZURE_SPEECH_KEY"))
                || !StringUtils.hasText(System.getenv("AZURE_SPEECH_REGION"))) {
            throw new IllegalArgumentException("请配置 Azure Speech 环境变量并提供合成文本和新 MP3 路径");
        }
        try (ConfigurableApplicationContext context = SpringApplication.run(SstApplication.class)) {
            byte[] audio = context.getBean(SstSample.class).speak(args[0]);
            System.out.println(Files.write(Path.of(args[1]), audio, StandardOpenOption.CREATE_NEW));
        }
    }
}
