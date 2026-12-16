package io.ddd4j.ai.samples.rag;

import io.ddd4j.ai.extension.rag.service.GroundedRagService;
import io.ddd4j.ai.extension.rag.service.RagAnswer;
import io.ddd4j.ai.extension.rag.service.RagQuestion;
import io.ddd4j.ai.extension.rag.service.RagService;
import io.ddd4j.ai.extension.rag.service.Reranker;
import io.ddd4j.ai.extension.vectordb.service.VectorDbService;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import tools.jackson.databind.json.JsonMapper;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

@SpringBootApplication(proxyBeanMethods = false)
class RagApplication {

    public static void main(String[] args) {
        String[] settings = args.length > 0 && "sources".equals(args[0])
                ? new String[] {"--spring.ai.ollama.chat.options.temperature=0"} : new String[0];
        try (ConfigurableApplicationContext context = SpringApplication.run(RagApplication.class, settings)) {
            if (args.length > 0 && "evaluate".equals(args[0])) {
                evaluate(context.getBean(RagService.class), context.getBean(VectorDbService.class));
                return;
            }
            if (args.length > 0 && "sources".equals(args[0])) {
                RagService rag = context.getBean(RagService.class);
                if (!(rag instanceof GroundedRagService)) {
                    throw new IllegalStateException("当前检索实现不支持受限查询");
                }
                sources((GroundedRagService) rag, args.length > 1 ? args[1] : "杭州仓发货需要多久？");
                return;
            }
            RagSample sample = context.getBean(RagSample.class);
            sample.ingest("shipping", "杭州仓的现货订单会在付款后 48 小时内发出。");
            System.out.println(sample.ask(args.length == 0 ? "杭州仓付款后多久发货？" : String.join(" ", args)));
        }
    }

    @Bean
    VectorStore vectorStore(EmbeddingModel model) {
        return SimpleVectorStore.builder(model).build();
    }

    private static void sources(GroundedRagService rag, String question) {
        rag.ingest(List.of(rule("east", "售后", 2, "退换货须在签收后七天内申请。"),
                rule("east", "发货", 3, "杭州仓的现货订单在付款后 48 小时内发货。"),
                rule("north", "发货", 5, "北京仓的优先件 24 小时发货。")));
        RagAnswer result = rag.queryWithSources(new RagQuestion(question, "east", "shipping", "policy", 4, 0));
        System.out.println(JsonMapper.builder().build().writeValueAsString(result));
    }

    private static Document rule(String tenant, String chapter, int page, String text) {
        return new Document(text, Map.of("tenantId", tenant, "knowledgeId", "shipping", "category", "policy",
                "source", "仓库手册", "section", chapter, "page", page));
    }

    static List<Document> rank(String question, List<Document> candidates) {
        return candidates.stream().sorted(Comparator.comparing(doc -> {
            String section = String.valueOf(doc.getMetadata().getOrDefault("section", ""));
            return section.isBlank() || !question.contains(section);
        })).toList();
    }

    @Bean
    Reranker chapterPriority() {
        return (query, docs) -> {
            List<Document> ranked = rank(query, docs);
            System.out.println("重排前 " + docs.stream().map(d -> d.getMetadata().get("section")).toList());
            System.out.println("重排后 " + ranked.stream().map(d -> d.getMetadata().get("section")).toList());
            return ranked;
        };
    }

    static int rankOf(List<Document> matches, String expectedSection) {
        for (int i = 0; i < matches.size(); i++) {
            if (expectedSection.equals(matches.get(i).getMetadata().get("section"))) {
                return i + 1;
            }
        }
        return 0;
    }

    private static void evaluate(RagService rag, VectorDbService store) {
        rag.ingest(List.of(rule("east", "售后", 2, "退换货须在签收后七天内申请。"),
                rule("east", "发货", 3, "杭州仓的现货订单在付款后 48 小时内发货。"),
                rule("east", "自提", 4, "自提须在服务台出示取件码。"),
                rule("north", "发货", 5, "不同租户的配送时间。")));
        Map<String, String> expected = Map.of("什么时间发货？", "发货",
                "售后如何申请退货？", "售后", "自提时需要什么？", "自提");
        int hits = 0;
        int first = 0;
        int reranked = 0;
        for (Map.Entry<String, String> item : expected.entrySet()) {
            RagQuestion request = new RagQuestion(item.getKey(), "east", "shipping", "policy", 2, 0);
            List<Document> candidates = store.search(request.text(), request.topK(), request.filter()).stream()
                    .filter(request::accepts).toList();
            int before = rankOf(candidates, item.getValue());
            int after = rankOf(rank(request.text(), candidates), item.getValue());
            hits += before > 0 ? 1 : 0;
            first += before == 1 ? 1 : 0;
            reranked += after == 1 ? 1 : 0;
            System.out.printf("目标=%s，原排名=%d，重排后=%d%n", item.getValue(), before, after);
        }
        System.out.printf("查询数=%d Hit@2=%.3f Top1=%.3f RerankTop1=%.3f%n", expected.size(),
                (double) hits / expected.size(), (double) first / expected.size(), (double) reranked / expected.size());
    }
}
