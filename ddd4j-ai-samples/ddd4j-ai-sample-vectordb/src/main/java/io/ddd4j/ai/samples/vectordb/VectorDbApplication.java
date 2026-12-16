package io.ddd4j.ai.samples.vectordb;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.util.Assert;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@SpringBootApplication(proxyBeanMethods = false)
class VectorDbApplication {
    public static void main(String[] args) {
        try (ConfigurableApplicationContext context = SpringApplication.run(VectorDbApplication.class)) {
            VectorDbSample sample = context.getBean(VectorDbSample.class);
            String backend = context.getEnvironment().getRequiredProperty("sample.vector.backend");
            checkBackend(backend, context.getBean(VectorStore.class).getClass().getSimpleName());
            boolean fixture = "simple".equals(backend) || "isolated".equals(System.getenv("VECTOR_FIXTURE"));
            String tenant = fixture ? "east-" + UUID.randomUUID() : System.getenv("VECTOR_TENANT");
            Assert.hasText(tenant, "外部只读查询须显式提供 VECTOR_TENANT");
            String query = args.length == 0 ? "仓库发货时效" : String.join(" ", args);
            Document east = new Document("杭州仓发货时效 48 小时", Map.of("tenantId", tenant));
            Document north = new Document("北京仓发货时效 24 小时", Map.of("tenantId", "north"));
            try {
                if (fixture) {
                    sample.save(List.of(east, north));
                }
                long start = System.nanoTime();
                List<Document> matches = sample.searchWithTenant(query, 2, tenant);
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                Assert.state(matches.stream().allMatch(doc -> tenant.equals(doc.getMetadata().get("tenantId"))),
                        "后端未按租户过滤，拒绝展示结果");
                if (fixture) {
                    Assert.state(matches.size() == 1 && matches.get(0).getId().equals(east.getId()),
                            "未精准命中隔离测试数据，请检查索引、维度和过滤能力");
                }
                System.out.printf("backend=%s hits=%d searchMs=%d%n", backend, matches.size(), elapsed);
                matches.forEach(doc -> System.out.println(doc.getScore() + " " + doc.getText()));
            } finally {
                if (fixture) {
                    sample.delete(List.of(east.getId(), north.getId()));
                }
            }
            if (fixture) {
                int count = sample.searchWithTenant(query, 2, tenant).size();
                System.out.println("删除后 east 命中数 = " + count);
                Assert.state(count == 0, "清理后仍检索到样例数据");
            }
        }
    }

    static void checkBackend(String backend, String type) {
        String expected = backend.replace("-", "").replace("mongodbatlas", "mongodb").toLowerCase(Locale.ROOT);
        Assert.hasText(expected, "未指定后端");
        Assert.state(type.toLowerCase(Locale.ROOT).contains(expected),
                "实际存储 " + type + " 与请求的 " + backend + " 不符，请按对应 Maven profile 打包");
    }

    @Bean
    @Profile("simple")
    VectorStore vectorStore(EmbeddingModel model) {
        return SimpleVectorStore.builder(model).build();
    }
}
