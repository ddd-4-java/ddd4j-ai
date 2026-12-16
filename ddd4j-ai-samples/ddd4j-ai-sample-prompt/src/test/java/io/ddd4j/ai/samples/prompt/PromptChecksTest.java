package io.ddd4j.ai.samples.prompt;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PromptChecksTest {
    @Test
    void rendersLiteralInputAndChecksStructuredFields() {
        assertThat(PromptExamples.prompt("refund {other}")).contains("refund {other}");
        assertThat(PromptExamples.parse("{\"order\":\"E-21\",\"hours\":48}").getHours()).isEqualTo(48);
        assertThatThrownBy(() -> PromptExamples.parse("{\"order\":\"\",\"hours\":-1}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rendersTheRegisteredResourcesAndPreservesLiteralQuestions() {
        assertThat(PromptExamples.resource("hotel", "{price}")).contains("{price}", "游泳池");
        assertThat(PromptExamples.resource("summary", "归纳")).contains("归纳", "杭州仓");
        assertThat(PromptExamples.resource("order", "时效")).contains("E-21", "时效");
        assertThatThrownBy(() -> PromptExamples.resource("../shipping", "提问"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
