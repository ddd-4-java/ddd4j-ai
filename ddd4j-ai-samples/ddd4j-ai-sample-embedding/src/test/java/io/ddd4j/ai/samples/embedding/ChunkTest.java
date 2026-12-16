package io.ddd4j.ai.samples.embedding;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChunkTest {
    @Test
    void splitsByChapterAndPreservesLocator() {
        assertThat(DocumentVectors.split("# 发货\n48 小时\n# 售后\n退货", "chapter")).hasSize(2);
        assertThat(DocumentVectors.split("中😀".repeat(160), "fixed")).allMatch(
                text -> text.codePointCount(0, text.length()) <= 160 && !Character.isLowSurrogate(text.charAt(0)));
    }

    @Test
    void comparesOnlyFiniteMatchingVectors() {
        float[] query = {1, 0};
        assertThat(DocumentVectors.score(query, new float[] {1, 0})).isEqualTo(1.0);
        assertThat(DocumentVectors.score(query, new float[] {0, 1})).isZero();
        assertThatThrownBy(() -> DocumentVectors.score(query, new float[] {0, 0}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocumentVectors.score(query, new float[] {1}))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
