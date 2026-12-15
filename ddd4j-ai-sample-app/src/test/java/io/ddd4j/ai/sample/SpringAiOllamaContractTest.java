package io.ddd4j.ai.sample;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.ddd4j.ai.extension.chat.service.ChatService;
import io.ddd4j.ai.extension.memory.service.MemoryService;
import io.ddd4j.ai.extension.rag.service.RagService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 使用本机 HTTP 端点验证真实 Ollama starter 与组件的交互，无需 Docker 或模型下载。 */
@SpringBootTest(properties = "ddd4j.ai.rag.chunking=false")
class SpringAiOllamaContractTest {

    private static final AtomicReference<String> LAST_CHAT = new AtomicReference<>();
    private static HttpServer server;

    @DynamicPropertySource
    static void ollamaEndpoint(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            LAST_CHAT.set(request);
            if (request.contains("reject-request")) {
                respond(exchange, 400, "{\"error\":\"invalid prompt\"}");
                return;
            }
            respond(exchange, 200, "{\"model\":\"qwen2.5:0.5b\",\"done\":true,\"done_reason\":\"stop\","
                    + "\"message\":{\"role\":\"assistant\",\"content\":\"first-answer\"}}");
        });
        server.createContext("/api/embed", exchange ->
                respond(exchange, 200, "{\"model\":\"all-minilm\",\"embeddings\":[[1.0,0.0]]}"));
        server.start();
        registry.add("spring.ai.ollama.base-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        try (HttpExchange response = exchange) {
            response.getResponseHeaders().set("Content-Type", "application/json");
            response.sendResponseHeaders(status, body.length);
            response.getResponseBody().write(body);
        }
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @Test
    void failedTurnPreservesOnlyPreviousMessages(@Autowired ChatService chat, @Autowired MemoryService memory) {
        assertThat(chat.chat("first-question", "session")).isEqualTo("first-answer");
        assertThatThrownBy(() -> chat.chat("reject-request", "session")).hasMessageContaining("invalid prompt");
        assertThat(LAST_CHAT.get()).contains("first-question", "first-answer", "reject-request");
        assertThat(memory.get("session")).extracting(Message::getText)
                .containsExactly("first-question", "first-answer");
    }

    @Test
    void retrievedDocumentReachesModel(@Autowired RagService rag) {
        rag.ingest(List.of(new Document("project-code-217")));
        assertThat(rag.query("Which project?")).isEqualTo("first-answer");
        assertThat(LAST_CHAT.get()).contains("project-code-217", "Which project?");
    }
}
