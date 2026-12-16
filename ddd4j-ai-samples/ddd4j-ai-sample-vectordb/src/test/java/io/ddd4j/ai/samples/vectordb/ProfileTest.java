package io.ddd4j.ai.samples.vectordb;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProfileTest {
    @Test
    void rejectsSilentFallbackAndIncorrectExternalStore() {
        assertThatThrownBy(() -> VectorDbApplication.checkBackend("pgvector", "SimpleVectorStore"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> VectorDbApplication.checkBackend("redis", "PgVectorStore"))
                .isInstanceOf(IllegalStateException.class);
    }
}
