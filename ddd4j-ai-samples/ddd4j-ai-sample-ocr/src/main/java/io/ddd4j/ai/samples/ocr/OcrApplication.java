package io.ddd4j.ai.samples.ocr;

import io.ddd4j.ai.extension.ocr.service.VisionOcrService;
import io.ddd4j.ai.extension.ocr.service.impl.CompositeOcrService;
import io.ddd4j.ai.extension.ocr.service.impl.PdfBoxOcrService;
import io.ddd4j.ai.extension.ocr.service.impl.TikaOcrService;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.ArrayList;

@SpringBootApplication(proxyBeanMethods = false)
class OcrApplication {

    public static void main(String[] args) throws Exception {
        if (args.length <= 1) {
            extractLocal(args);
            return;
        }
        if (args.length != 3) {
            throw new IllegalArgumentException("用法 [文件.pdf] 或 模型 任务 图片");
        }
        OcrProfile profile = OcrProfile.select(args[0]);
        String model = System.getenv().getOrDefault("OLLAMA_OCR_MODEL", profile.defaultModel());
        if (!StringUtils.hasText(model)) {
            throw new IllegalArgumentException("OLLAMA_OCR_MODEL 不能为空");
        }
        List<String> settings = new ArrayList<>();
        settings.add("--spring.ai.ollama.chat.options.model=" + model);
        if (List.of("invoice", "fields", "json").contains(args[1])) {
            settings.add("--spring.ai.ollama.chat.options.format=json");
        }
        try (ConfigurableApplicationContext context = SpringApplication.run(OcrApplication.class,
                settings.toArray(String[]::new))) {
            VisionOcrService service = new VisionOcrService(context.getBean(ChatModel.class));
            System.out.println(profile.recognize(service, args[1], Path.of(args[2])));
        }
    }

    private static void extractLocal(String[] args) throws Exception {
        OcrSample sample = new OcrSample(new CompositeOcrService(new PdfBoxOcrService(), new TikaOcrService(false)));
        if (args.length == 0) {
            byte[] html = "<html><body><h1>Order 217</h1></body></html>".getBytes(StandardCharsets.UTF_8);
            sample.extractDocuments(html, MediaType.TEXT_HTML).forEach(doc -> System.out.println(doc.getText()));
            return;
        }
        Path pdf = Path.of(args[0]);
        if (!Files.isRegularFile(pdf, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("请提供普通 PDF 文件");
        }
        int limit = 32 * 1024 * 1024;
        try (InputStream input = Files.newInputStream(pdf, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) {
                throw new IllegalArgumentException("本地示例只读取不超过 32 MiB 的 PDF");
            }
            System.out.println(sample.extractPdfText(bytes));
        }
    }
}
