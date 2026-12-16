package io.ddd4j.ai.samples.observation;

import io.agentscope.core.model.Model;
import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.rag.service.Reranker;
import io.ddd4j.ai.extension.vectordb.service.VectorDbService;
import io.ddd4j.ai.extension.vectordb.service.impl.VectorStoreAdapter;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** 使用固定的合成问题，API 仅返回执行状态。所有依赖在收到对应请求后才调用。 */
@RestController
final class ObservationController {

    private static final String QUESTION = "杭州仓付款后多久发货？";
    private final CallMetrics metrics;
    private final ChatModel chat;
    private final EmbeddingModel embedding;
    private final McpToolProvider tools;
    private final ObjectProvider<Model> agentModel;

    ObservationController(CallMetrics metrics, ChatModel chat, EmbeddingModel embedding,
                          McpToolProvider tools, ObjectProvider<Model> agentModel) {
        this.metrics = metrics;
        this.chat = chat;
        this.embedding = embedding;
        this.tools = tools;
        this.agentModel = agentModel;
    }

    @PostMapping("/observe/{scenario}")
    ResponseEntity<Map<String, String>> observe(@PathVariable String scenario) {
        try {
            switch (scenario) {
                case "chat" -> ask("chat", "用一句话介绍杭州。");
                case "stream" -> stream();
                case "rag" -> rag();
                case "agent" -> metrics.time("agent", "delivery", () ->
                        new DeliveryAgent(metrics, agentModel.getObject()).run());
                case "mcp" -> order("ORD-1001");
                case "mcp-missing" -> order("ORD-9999");
                default -> {
                    return ResponseEntity.badRequest().body(Map.of("status", "unknown_scenario"));
                }
            }
            return ResponseEntity.ok(Map.of("status", "success"));
        } catch (RuntimeException error) {
            // 供应商的异常可能包含请求、响应或密钥。具体类别只保留在有限枚举的指标标签中。
            return ResponseEntity.status(502).body(Map.of("status", "failure"));
        }
    }

    private void order(String orderId) {
        metrics.time("mcp", "discover", () -> tools.availableTools().stream()
                .filter(tool -> "local_order".equals(tool.name())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("订单工具不可用")));
        metrics.time("tool", "local_order", () -> metrics.time("mcp", "invoke", () -> {
            try {
                return tools.invokeTool("local_order", Map.of("orderId", orderId));
            } catch (Exception error) {
                throw new IllegalStateException("订单查询失败", error);
            }
        }));
    }

    private void rag() {
        // 每次示例的向量库单独创建，写入耗时与检索耗时分开。
        VectorDbService index = new VectorStoreAdapter(SimpleVectorStore.builder(embedding).build(), 2);
        metrics.time("rag", "index", () -> {
            index.add(List.of(new Document("上海仓在付款后 24 小时内发货。", Map.of("warehouse", "上海仓")),
                    new Document("杭州仓在付款后 48 小时内发货。", Map.of("warehouse", "杭州仓"))));
            return index;
        });
        List<Document> candidates = metrics.time("rag", "retrieve", () -> index.search(QUESTION, 2, null));
        metrics.candidates(candidates.size());
        Reranker priority = (query, docs) -> docs.stream().sorted(Comparator.comparing(
                doc -> !query.contains((String) doc.getMetadata().get("warehouse")))).toList();
        List<Document> ranked = metrics.time("rag", "rerank", () -> priority.rerank(QUESTION, candidates));
        if (ranked.isEmpty()) {
            throw new IllegalStateException("无检索结果");
        }
        ask("rag", "根据规定回答问题。规定：" + ranked.get(0).getText() + "。问题：" + QUESTION);
    }

    private void ask(String operation, String question) {
        metrics.time("model", operation, () -> {
            ChatResponse reply = chat.call(new Prompt(question));
            if (!visible(reply)) {
                throw new IllegalStateException("未收到模型文本");
            }
            metrics.tokens(operation, reply.getMetadata().getUsage());
            return reply;
        });
    }

    private void stream() {
        metrics.time("model", "stream", () -> metrics.time("stream.total", "stream", () -> {
            long start = System.nanoTime();
            AtomicBoolean output = new AtomicBoolean();
            AtomicReference<Usage> totals = new AtomicReference<>();
            chat.stream(new Prompt("用两句话介绍杭州。")).doOnNext(chunk -> {
                if (visible(chunk) && output.compareAndSet(false, true)) {
                    metrics.firstOutput(start);
                }
                // Ollama 末帧带总量，空元数据和早期帧不能重复累计。
                Usage usage = chunk.getMetadata().getUsage();
                if (Objects.nonNull(usage) && Objects.nonNull(usage.getTotalTokens()) && usage.getTotalTokens() > 0) {
                    totals.set(usage);
                }
            }).blockLast(Duration.ofMinutes(2));
            if (!output.get()) {
                throw new IllegalStateException("流式调用没有输出文本");
            }
            metrics.tokens("stream", totals.get());
            return true;
        }));
    }

    private static boolean visible(ChatResponse response) {
        return Objects.nonNull(response) && Objects.nonNull(response.getResult())
                && StringUtils.hasText(response.getResult().getOutput().getText());
    }
}
