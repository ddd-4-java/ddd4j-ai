package io.ddd4j.ai.samples.rag;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import static org.assertj.core.api.Assertions.assertThat;

class RankingTest {
    @Test
    void movesMentionedChapterFirstPreservingOrderOfOthers() {
        Document shipping = new Document("时效", java.util.Map.of("section", "发货"));
        Document refunds = new Document("退货", java.util.Map.of("section", "售后"));
        assertThat(RagApplication.rank("售后流程", List.of(shipping, refunds))).containsExactly(refunds, shipping);
    }
}
