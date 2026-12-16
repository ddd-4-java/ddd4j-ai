package io.ddd4j.ai.samples.embedding;

import io.ddd4j.ai.extension.document.Document;
import io.ddd4j.ai.extension.document.DocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SimpleVectorStore.EmbeddingMath;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** 同一文档试验定长、令牌和章节切分，并核对每个向量与原文的对应关系。 */
final class DocumentVectors {
    private DocumentVectors() {
    }

    static List<String> split(String text, String strategy) {
        switch (strategy) {
            case "chapter":
                return Arrays.stream(text.replace("\\#", "#").split("(?m)(?=^#{1,6}\\s)"))
                        .map(String::strip).filter(part -> !part.isEmpty()).toList();
            case "token":
                return TokenTextSplitter.builder().withChunkSize(128).withMinChunkSizeChars(1).build()
                        .split(new org.springframework.ai.document.Document(text))
                        .stream().map(org.springframework.ai.document.Document::getText).toList();
            case "fixed":
                // 160 个 Unicode 码点，与令牌或 UTF-16 代码单元不同。
                List<String> parts = new ArrayList<>();
                int start = 0;
                int remaining = text.codePointCount(0, text.length());
                while (remaining > 0) {
                    int count = Math.min(160, remaining);
                    int end = text.offsetByCodePoints(start, count);
                    parts.add(text.substring(start, end));
                    start = end;
                    remaining -= count;
                }
                return parts;
            default:
                throw new IllegalArgumentException("切分策略为 fixed、token 或 chapter");
        }
    }

    static double score(float[] query, float[] vector) {
        Assert.isTrue(query.length == vector.length && query.length > 0, "查询与片段维度不一致");
        Assert.isTrue(EmbeddingMath.norm(query) > 0 && EmbeddingMath.norm(vector) > 0, "零向量无法比较");
        double similarity = EmbeddingMath.cosineSimilarity(query, vector);
        Assert.isTrue(Double.isFinite(similarity), "相似度无效");
        return similarity;
    }

    static void report(DocumentReader reader, EmbeddingSample sample, Path file, String strategy,
                       String question, String section) throws Exception {
        Document document = reader.read(file);
        String text = document.fullMarkdown();
        Assert.hasText(text, "文档没有文本层，请先执行 OCR");
        List<String> parts = split(text, strategy);
        Assert.isTrue(!parts.isEmpty() && parts.size() <= 256, "本示例仅接受 1 至 256 个片段");
        boolean search = StringUtils.hasText(question);
        Assert.isTrue(!StringUtils.hasText(section) || search && "chapter".equals(strategy),
                "限定标题需要 chapter 分段和查询文本");
        float[] query = search ? sample.embed(question) : new float[0];
        if (search) {
            System.out.printf("查询维度=%d 前四项=%s%n", query.length,
                    Arrays.toString(Arrays.copyOf(query, Math.min(4, query.length))));
        }
        double best = Double.NEGATIVE_INFINITY;
        String snippet = null;
        for (int offset = 0; offset < parts.size(); offset += 16) {
            List<String> batch = parts.subList(offset, Math.min(offset + 16, parts.size()));
            List<float[]> vectors = sample.embedBatch(batch);
            Assert.state(vectors.size() == batch.size(), "向量数量与片段不一致");
            for (int i = 0; i < vectors.size(); i++) {
                String title = batch.get(i).lines().findFirst().orElse("");
                if (StringUtils.hasText(section) && !title.replaceFirst("^#{1,6}\\s+", "").equals(section)) {
                    continue;
                }
                String details = "";
                if (search) {
                    double similarity = score(query, vectors.get(i));
                    details = String.format(Locale.ROOT, " 相似度=%.5f", similarity);
                    if (similarity > best) {
                        best = similarity;
                        snippet = batch.get(i);
                    }
                }
                System.out.printf("来源=%s 分段=%s id=%d 维度=%d 摘要=%.64s%s%n", file.getFileName(), strategy,
                        offset + i + 1, vectors.get(i).length, title, details);
            }
        }
        if (search) {
            System.out.printf("最相关片段 %.320s%n", Objects.requireNonNullElse(snippet, "无匹配章节"));
        }
    }
}
