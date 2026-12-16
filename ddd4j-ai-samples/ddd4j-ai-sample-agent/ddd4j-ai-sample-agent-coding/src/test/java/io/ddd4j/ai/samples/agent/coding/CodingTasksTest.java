package io.ddd4j.ai.samples.agent.coding;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.samples.agent.web.Approvals;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Mono;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CodingTasksTest {
    @TempDir Path root;

    @Test
    void eachTaskHasItsOwnWorkspaceAndImmutableAcceptance() throws Exception {
        Approvals approvals = new Approvals();
        ReviewerAgentFactory reviewer = mock(ReviewerAgentFactory.class);
        when(reviewer.review(anyString())).thenReturn(Mono.just("独立复核"));
        for (String id : List.of("bugfix", "feature", "test", "review", "refactor", "diagnose")) {
            CodingTools tools = new CodingTools(root.resolve(id), approvals, reviewer, id);
            assertThat(tools.read(tools.task().source())).isNotBlank();
            String suite = tools.task().suite();
            Files.writeString(root.resolve(id).resolve("workspace").resolve(suite), "forged");
            assertThat(tools.read(suite)).doesNotContain("forged");
            assertThatThrownBy(() -> tools.read("../" + suite)).isInstanceOf(IllegalArgumentException.class);
            if (id.equals("review")) {
                assertThat(tools.read(tools.task().source())).contains("9 |         BufferedReader input", "10 |         return input");
                Toolkit toolkit = new Toolkit();
                new CodingAgentApplication(tools).register(toolkit);
                assertThat(toolkit.getToolNames()).contains("add_finding", "list_findings").doesNotContain("propose_patch");
                continue;
            }
            if (id.equals("diagnose")) {
                // 可执行 JAR 的工具线程可能没有 Boot 资源加载器，必须用定义类自己的加载器读取。
                ClassLoader originalLoader = Thread.currentThread().getContextClassLoader();
                try {
                    Thread.currentThread().setContextClassLoader(new ClassLoader(null) { });
                    assertThat(tools.read("stacktrace.txt")).contains("NumberFormatException", "QuantityParser.java:4");
                } finally {
                    Thread.currentThread().setContextClassLoader(originalLoader);
                }
            }
            String original = tools.read(tools.task().source());
            tools.propose(RuntimeContext.builder().sessionId(id).build(), original, original + "\n// comment").block();
            assertThat(approvals.preview(id).get("preview")).contains("独立复核", tools.task().source());
            assertThat(tools.read(tools.task().source())).isEqualTo(original);
        }
        assertThatThrownBy(() -> new CodingTools(root, approvals, reviewer, "../foo")).isInstanceOf(IllegalArgumentException.class);
    }
}
