package io.ddd4j.ai.extension.rag.service;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/** 显式限定检索范围。租户、知识库与类别须由调用端先鉴权。 */
public final class RagQuestion {
    private final String question;
    private final String tenant;
    private final String knowledge;
    private final String category;
    private final int topK;
    private final double threshold;

    /**
     * 创建一次隔离检索的参数。
     * @param question 非空问题
     * @param tenant 已授权租户
     * @param knowledge 已授权知识库
     * @param category 文档类别
     * @param topK 最大候选数，1 至 100
     * @param threshold 最小相似度，0 至 1，0 表示允许无分值的后端
     */
    public RagQuestion(String question, String tenant, String knowledge, String category, int topK, double threshold) {
        Assert.hasText(question, "问题不能为空");
        Assert.hasText(tenant, "必须指定租户");
        Assert.hasText(knowledge, "必须指定知识库");
        Assert.hasText(category, "必须指定类别");
        Assert.isTrue(topK >= 1 && topK <= 100, "候选数超出范围");
        Assert.isTrue(threshold >= 0 && threshold <= 1, "阈值超出范围");
        this.question = question;
        this.tenant = tenant;
        this.knowledge = knowledge;
        this.category = category;
        this.topK = topK;
        this.threshold = threshold;
    }

    /** {@return 用户问题} */
    public String text() {
        return question;
    }

    /** {@return 最大候选数} */
    public int topK() {
        return topK;
    }

    /** {@return 下推到向量存储的结构化过滤条件} */
    public Filter.Expression filter() {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        return b.and(b.eq("tenantId", tenant), b.and(b.eq("knowledgeId", knowledge),
                b.eq("category", category))).build();
    }

    /**
     * 后端返回结果仍须校验权限范围和分值。
     * @param doc 实际命中片段
     * @return 是否允许进入重排和模型
     */
    public boolean accepts(Document doc) {
        Double score = doc.getScore();
        return tenant.equals(doc.getMetadata().get("tenantId"))
                && knowledge.equals(doc.getMetadata().get("knowledgeId"))
                && category.equals(doc.getMetadata().get("category"))
                && StringUtils.hasText(doc.getText())
                && (score == null ? threshold == 0 : Double.isFinite(score) && score >= threshold);
    }
}
