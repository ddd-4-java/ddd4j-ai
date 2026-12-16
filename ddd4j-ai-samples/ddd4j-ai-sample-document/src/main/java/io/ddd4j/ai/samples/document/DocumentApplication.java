package io.ddd4j.ai.samples.document;

import io.ddd4j.ai.extension.document.Document;
import io.ddd4j.ai.extension.document.DocumentReader;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/** 解析本地文件并输出文档结构与分段。 */
@SpringBootApplication(proxyBeanMethods = false)
public class DocumentApplication {

    DocumentApplication() {
    }

    static List<String> sections(String markdown) {
        return Arrays.stream(markdown.replace("\\#", "#").split("(?m)(?=^#{1,6}\\s)")).map(String::strip)
                .filter(s -> !s.isEmpty()).toList();
    }

    /**
     * 解析本地文件并输出文档结构与分段。
     * @param args 可选的文件路径
     * @throws Exception 文档读取或解析失败
     */
    public static void main(String[] args) throws Exception {
        try (ConfigurableApplicationContext context = SpringApplication.run(DocumentApplication.class)) {
            DocumentReader reader = context.getBean(DocumentReader.class);
            byte[] example = "# 发货\n杭州仓在 48 小时内发货。\n\n# 售后\n签收后七天内可申请退货。".getBytes(StandardCharsets.UTF_8);
            Document doc = args.length == 0 ? reader.read(new ByteArrayInputStream(example), "policy.md")
                    : reader.read(Path.of(args[0]));
            System.out.printf("类型 %s，章节 %d，表格 %d，图片 %d%n", doc.mime(), doc.sections().size(),
                    doc.tables().size(), doc.images().size());
            List<String> chunks = sections(doc.fullMarkdown());
            if (chunks.isEmpty()) {
                throw new IllegalArgumentException("无可提取文本，扫描件请使用 OCR 示例");
            }
            for (int i = 0; i < chunks.size(); i++) {
                System.out.println("片段 " + (i + 1) + "\n" + chunks.get(i));
            }
        }
    }
}
