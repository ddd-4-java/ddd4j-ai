package io.ddd4j.ai.samples.embedding;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

import io.ddd4j.ai.extension.document.DocumentReader;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

@SpringBootApplication(proxyBeanMethods = false)
class EmbeddingApplication {

    public static void main(String[] args) throws Exception {
        List<String> texts = args.length == 0 ? List.of("杭州仓", "南京仓") : Arrays.asList(args);
        try (ConfigurableApplicationContext context = SpringApplication.run(EmbeddingApplication.class)) {
            EmbeddingSample sample = context.getBean(EmbeddingSample.class);
            if (args.length >= 2 && "file".equals(args[0])) {
                if (args.length > 5) {
                    throw new IllegalArgumentException("file 路径 [切分方式 [问题 [标题]]]");
                }
                DocumentVectors.report(context.getBean(DocumentReader.class), sample, Path.of(args[1]),
                        args.length > 2 ? args[2] : "chapter", args.length > 3 ? args[3] : "",
                        args.length > 4 ? args[4] : "");
                return;
            }
            List<float[]> vectors = sample.embedBatch(texts);
            for (int i = 0; i < vectors.size(); i++) {
                System.out.println(texts.get(i) + " 维度 = " + vectors.get(i).length);
            }
        }
    }
}
