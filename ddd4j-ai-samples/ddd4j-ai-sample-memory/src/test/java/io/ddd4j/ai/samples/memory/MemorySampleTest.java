package io.ddd4j.ai.samples.memory;

import io.ddd4j.ai.extension.memory.service.impl.WindowMemoryService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.messages.Message;

import static org.assertj.core.api.Assertions.assertThat;

class MemorySampleTest {

    @Test
    void clearsOnlyTheSelectedConversation() {
        MemorySample sample = new MemorySample(new WindowMemoryService(new InMemoryChatMemoryRepository(), 4));
        sample.record("one", "城市", "上海");
        sample.record("two", "城市", "杭州");
        sample.forget("one");
        assertThat(sample.history("one")).isEmpty();
        assertThat(sample.history("two")).extracting(Message::getText).containsExactly("城市", "杭州");
    }
}
