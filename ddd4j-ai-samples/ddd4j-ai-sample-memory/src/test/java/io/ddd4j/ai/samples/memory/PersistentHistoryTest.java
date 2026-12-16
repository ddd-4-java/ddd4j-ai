package io.ddd4j.ai.samples.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import static org.assertj.core.api.Assertions.assertThat;

class PersistentHistoryTest {
    @Test
    void reopensLocalHistoryWithoutMixingSessions(@TempDir Path dir) {
        MemoryApplication.disk(dir).record("one", "编号", "E-21");
        MemorySample next = MemoryApplication.disk(dir);
        assertThat(next.history("two")).isEmpty();
        assertThat(next.history("one")).extracting(message -> message.getText()).containsExactly("编号", "E-21");
    }
}
