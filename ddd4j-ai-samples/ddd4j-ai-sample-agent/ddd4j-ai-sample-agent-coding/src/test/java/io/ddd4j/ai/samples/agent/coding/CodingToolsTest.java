package io.ddd4j.ai.samples.agent.coding;

import io.agentscope.core.agent.RuntimeContext;
import io.ddd4j.ai.samples.agent.web.Approvals;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Mono;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CodingToolsTest {
    @TempDir Path root;

    @Test
    void previewRequiresApprovalAndRejectsStaleSource() throws Exception {
        Approvals approvals = new Approvals();
        ReviewerAgentFactory reviewer = mock(ReviewerAgentFactory.class);
        when(reviewer.review(anyString())).thenReturn(Mono.just("检查金额"));
        CodingTools tools = new CodingTools(root, approvals, reviewer);
        RuntimeContext context = RuntimeContext.builder().sessionId("demo").build();
        String before = tools.read("PriceCalculator.java");
        assertThatThrownBy(() -> tools.read("../foo.java")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.propose(context, "not present", "x")).isInstanceOf(IllegalArgumentException.class);
        tools.propose(context, "unit * count", "BigDecimal.valueOf(unit).multiply(BigDecimal.valueOf(count)).doubleValue()").block();
        Map<String, String> preview = approvals.preview("demo");
        assertThat(preview.get("preview")).contains("BigDecimal", "检查金额");
        assertThat(tools.read("PriceCalculator.java")).isEqualTo(before);
        assertThatThrownBy(() -> approvals.decide("other", preview.get("token"), true)).isInstanceOf(IllegalArgumentException.class);
        Files.writeString(root.resolve("workspace/PriceCalculator.java"), "manual");
        assertThatThrownBy(() -> approvals.decide("demo", preview.get("token"), true)).isInstanceOf(IllegalStateException.class);
        assertThat(tools.read("PriceCalculator.java")).isEqualTo("manual");
        assertThat(approvals.preview("demo")).isEmpty();
    }
}
