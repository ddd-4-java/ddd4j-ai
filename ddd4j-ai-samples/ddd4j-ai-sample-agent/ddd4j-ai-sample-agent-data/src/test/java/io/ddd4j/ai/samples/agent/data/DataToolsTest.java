package io.ddd4j.ai.samples.agent.data;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DataToolsTest {
    @Test
    void salesFiguresComeFromARestrictedQuery() throws Exception {
        DataAgentToolkit data = new DataAgentToolkit();
        assertThat(data.describeTable("orders")).contains("amount");
        assertThat(data.query("product")).contains("480", "键盘", "260");
        assertThatThrownBy(() -> data.query("DROP TABLE orders")).isInstanceOf(IllegalArgumentException.class);
    }
}
