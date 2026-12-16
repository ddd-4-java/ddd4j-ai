package io.ddd4j.ai.extension.rag.service.impl;

import io.ddd4j.ai.extension.chat.service.ChatService;
import io.ddd4j.ai.extension.rag.properties.RagProperties;
import io.ddd4j.ai.extension.rag.service.RagAnswer;
import io.ddd4j.ai.extension.rag.service.RagQuestion;
import io.ddd4j.ai.extension.rag.service.Reranker;
import io.ddd4j.ai.extension.vectordb.service.VectorDbService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.filter.Filter;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GroundedQueryTest {
    private final ChatService chat = mock(ChatService.class);
    private final VectorDbService store = mock(VectorDbService.class);
    private final RagQuestion question = new RagQuestion("多久？", "east", "rules", "policy", 3, 0.6);
    private final Document rule = doc("east", "rules", "policy", 0.91, "48 小时内发出");

    private Document doc(String tenant, String kb, String type, double score, String text) {
        return Document.builder().text(text).metadata(Map.of("tenantId", tenant, "knowledgeId", kb,
                "category", type, "source", "rules.pdf", "page", 3, "section", "发货")).score(score).build();
    }

    private RagAnswer query(List<Document> matches, Reranker reranker) {
        when(store.search(eq("多久？"), eq(3), any(Filter.Expression.class))).thenReturn(matches);
        return new RagPipeline(chat, store, reranker, new RagProperties()).queryWithSources(question);
    }

    @Test
    void isolatesScopeAndReturnsOnlyOriginalSourcesEvenIfRerankerAddsOne() {
        Document foreign = doc("west", "rules", "policy", 0.92, "机密");
        when(chat.chat(anyString())).thenReturn("48 小时内发出");
        RagAnswer result = query(List.of(rule, foreign), (query, docs) -> {
            assertThat(docs).containsExactly(rule);
            return List.of(foreign, rule);
        });
        assertThat(result.getSources()).hasSize(1);
        assertThat(result.getSources().get(0).getPage()).isEqualTo("3");
        assertThat(result.getSources().get(0).getDocument()).isEqualTo("rules.pdf");
        assertThat(result.isSupported()).isTrue();
        verify(chat).chat(argThat(prompt -> prompt.contains("48 小时") && !prompt.contains("机密")));
    }

    @Test
    void noCrossKnowledgeOrLowScoreFallback() {
        RagAnswer answer = query(List.of(doc("east", "other", "policy", 1, "X"),
                doc("east", "rules", "secret", 1, "X"), doc("east", "rules", "policy", 0.4, "X")), Reranker.NOOP);
        assertThat(answer.isSupported()).isFalse();
        assertThat(answer.getSources()).isEmpty();
        verifyNoInteractions(chat);
    }

    @Test
    void forbidsInventedAnswersAndMissingIdentities() {
        when(chat.chat(anyString())).thenReturn("明天就到");
        assertThat(query(List.of(rule), Reranker.NOOP).isSupported()).isFalse();
        assertThatThrownBy(() -> new RagQuestion("q", " ", "k", "c", 1, 0.5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RagQuestion("q", "t", "k", "c", 0, Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
