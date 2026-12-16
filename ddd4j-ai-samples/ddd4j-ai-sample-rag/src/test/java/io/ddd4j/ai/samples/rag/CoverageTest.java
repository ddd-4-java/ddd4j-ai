package io.ddd4j.ai.samples.rag;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class CoverageTest {
    @Test
    void measuresRankInsteadOfUsingTheModelAnswerAsExpectedValue() {
        List<Document> docs = List.of(new Document("x"), new Document("y", Map.of("section", "发货")));
        assertThat(RagApplication.rankOf(docs, "发货")).isEqualTo(2);
        assertThat(RagApplication.rankOf(docs, "其他")).isZero();
    }
}
