package io.ddd4j.ai.samples.agent.chat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatToolsTest {
    @Test
    void ordersAndPoliciesComeFromActualRows() throws Exception {
        OrderTools tools = new OrderTools();
        assertThat(tools.order("DDD20260001")).contains("杭州", "SF-217");
        assertThat(tools.shipping("SF-217")).contains("运输中");
        assertThat(tools.rules("杭州")).contains("48");
        assertThat(tools.order("missing")).doesNotContain("SF-217");
    }
}
