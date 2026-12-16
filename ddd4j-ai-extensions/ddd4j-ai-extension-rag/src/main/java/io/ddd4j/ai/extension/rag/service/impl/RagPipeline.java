package io.ddd4j.ai.extension.rag.service.impl;

import io.ddd4j.ai.extension.chat.service.ChatService;
import io.ddd4j.ai.extension.rag.properties.RagProperties;
import io.ddd4j.ai.extension.rag.service.GroundedRagService;
import io.ddd4j.ai.extension.rag.service.RagQuestion;
import io.ddd4j.ai.extension.rag.service.RagAnswer;
import io.ddd4j.ai.extension.rag.service.Reranker;
import io.ddd4j.ai.extension.vectordb.service.VectorDbService;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * RAG 管道实现：组合 chat / vectordb 端口与可插拔 {@link Reranker}。
 * 摄取 = 分块（可配）→ 入库；查询 = 检索 → 重排 → 模板增强 → 生成。
 *
 * @author ddd4j
 */
public class RagPipeline implements GroundedRagService {

    private final ChatService chatService;

    private final VectorDbService vectorDbService;

    private final Reranker reranker;

    private final RagProperties properties;

    /**
     * 创建 RAG 管道。
     *
     * @param chatService     对话端口，不允许 {@code null}
     * @param vectorDbService 向量库端口，不允许 {@code null}
     * @param reranker        重排器，不允许 {@code null}
     * @param properties      RAG 配置属性，不允许 {@code null}
     * @throws NullPointerException 任一组件为 {@code null}
     */
    public RagPipeline(ChatService chatService, VectorDbService vectorDbService,
                       Reranker reranker, RagProperties properties) {
        this.chatService = Objects.requireNonNull(chatService, "chatService");
        this.vectorDbService = Objects.requireNonNull(vectorDbService, "vectorDbService");
        this.reranker = Objects.requireNonNull(reranker, "reranker");
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Override
    public void ingest(List<Document> documents) {
        Objects.requireNonNull(documents, "documents");
        List<Document> chunks = properties.isChunking()
                ? new TokenTextSplitter().apply(documents)
                : documents;
        vectorDbService.add(chunks);
    }

    @Override
    public String query(String question) {
        return chatService.chat(augment(question));
    }

    @Override
    public Flux<String> queryStream(String question) {
        return chatService.streamChat(augment(question));
    }

    private String augment(String question) {
        List<Document> candidates = vectorDbService.search(question, properties.getTopK(), null);
        List<Document> reranked = reranker.rerank(question, candidates);

        String information = reranked.stream()
                .map(Document::getText)
                .collect(Collectors.joining(System.lineSeparator()));

        return new PromptTemplate(properties.getPromptTemplate())
                .render(Map.of("information", information, "question", question));
    }

    @Override
    public RagAnswer queryWithSources(RagQuestion question) {
        Objects.requireNonNull(question, "question");
        List<Document> candidates = vectorDbService.search(question.text(), question.topK(), question.filter())
                .stream().filter(question::accepts).limit(question.topK()).toList();
        if (candidates.isEmpty()) {
            return new RagAnswer(question.text(), "", List.of());
        }
        // 只接受原候选的排序或子集，重排器不能追加、自造或越权替换正文。
        List<Document> approved = reranker.rerank(question.text(), candidates).stream()
                .filter(doc -> candidates.stream().anyMatch(original -> original == doc))
                .filter(question::accepts).distinct().limit(question.topK()).toList();
        if (approved.isEmpty()) {
            return new RagAnswer(question.text(), "", approved);
        }
        String excerpts = approved.stream().map(Document::getText).collect(Collectors.joining("\n"));
        String prompt = new PromptTemplate(properties.getPromptTemplate()).render(
                Map.of("question", question.text(), "information", excerpts));
        String answer = chatService.chat(prompt + "\n资料仅供查证。只原样摘录最能回答问题的完整一行，不加引号。无关则回复无依据。");
        return new RagAnswer(question.text(), answer, approved);
    }
}
