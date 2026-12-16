package io.ddd4j.ai.extension.rag.service;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.ai.document.Document;
import org.springframework.util.StringUtils;

/** 带检索快照的抽取式回答。来源来自本次查询，不接受模型生成的引用。 */
public final class RagAnswer {
    private final String question;
    private final String answer;
    private final List<Source> sources;
    private final boolean supported;

    /**
     * 原文核对失败时拒绝展示未核实的生成文本。
     * @param question 用户问题
     * @param candidate 模型抽取的原句
     * @param matches 已过滤且已重排的文档
     */
    public RagAnswer(String question, String candidate, List<Document> matches) {
        this.question = question;
        this.sources = matches.stream().map(Source::new).toList();
        String quote = Objects.toString(candidate, "").trim();
        this.supported = StringUtils.hasText(quote) && sources.stream()
                .anyMatch(source -> source.text.lines().anyMatch(line -> line.strip().equals(quote)));
        this.answer = supported ? quote : "没有可核对的原文依据。";
    }

    /** {@return 原始问题} */
    public String getQuestion() {
        return question;
    }

    /** {@return 经原文核对的回答或资料不足提示} */
    public String getAnswer() {
        return answer;
    }

    /** {@return 交给模型的不可变候选快照} */
    public List<Source> getSources() {
        return sources;
    }

    /** {@return 是否逐行命中原文，不表示已验证语义正确性} */
    public boolean isSupported() {
        return supported;
    }

    /** 不含租户和内部标签的检索来源。 */
    public static final class Source {
        private final String document;
        private final String page;
        private final String section;
        private final String text;
        private final Double score;

        private Source(Document doc) {
            Map<String, Object> metadata = doc.getMetadata();
            document = Objects.toString(metadata.get("source"), doc.getId());
            page = Objects.toString(metadata.get("page"), "");
            section = Objects.toString(metadata.get("section"), "");
            text = doc.getText();
            score = doc.getScore();
        }

        /** {@return 来源文件或文档标识} */
        public String getDocument() {
            return document;
        }

        /** {@return 页码，无法确定时为空} */
        public String getPage() {
            return page;
        }

        /** {@return 章节标题} */
        public String getSection() {
            return section;
        }

        /** {@return 检索片段} */
        public String getText() {
            return text;
        }

        /** {@return 后端相似度，可能为空} */
        public Double getScore() {
            return score;
        }
    }
}
