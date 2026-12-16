package io.ddd4j.ai.samples.agent.coding;

import io.agentscope.core.agent.RuntimeContext;
import io.ddd4j.ai.samples.agent.web.Approvals;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import reactor.core.publisher.Mono;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 仅显式选择本地 Docker 时执行固定代码样本，真实模型推理另由验收脚本负责。 */
@EnabledIfEnvironmentVariable(named = "AGENT_DOCKER_TESTS", matches = "true")
class CodingDockerTest {
    @TempDir Path root;

    @ParameterizedTest
    @EnumSource(value = CodingTask.class, names = "REVIEW", mode = EnumSource.Mode.EXCLUDE)
    void approvedCandidateMustPassThePackagedSuite(CodingTask task) throws Exception {
        Approvals approvals = new Approvals();
        ReviewerAgentFactory reviewer = mock(ReviewerAgentFactory.class);
        when(reviewer.review(anyString())).thenReturn(Mono.just("固定样例评审"));
        CodingTools tools = new CodingTools(root, approvals, reviewer, task.name());
        String original = tools.read(task.source());
        String candidate = switch (task) {
            case BUGFIX -> original.replace("unit * count",
                    "BigDecimal.valueOf(unit).multiply(BigDecimal.valueOf(count)).doubleValue()");
            case FEATURE -> original.replace("return subtotal;",
                    "return Math.max(0, subtotal - Math.min(3, subtotal / 10000) * 1000);");
            case TEST -> original.replace("        //", "        assert !freeShipping.test(99);\n"
                    + "        assert freeShipping.test(100);\n        assert freeShipping.test(101);\n        //");
            case REFACTOR -> original.replace("((member && amount >= 50) || amount >= 100);",
                    "eligible(member, amount);\n    }\n    private static boolean eligible(boolean member, int amount) {\n"
                            + "        return amount >= (member ? 50 : 100);");
            case DIAGNOSE -> original.replace("return Integer.parseInt(raw);",
                    "if (java.util.Objects.isNull(raw)) { return 0; }\n"
                            + "        try { return Math.max(0, Integer.parseInt(raw.trim())); }\n"
                            + "        catch (NumberFormatException invalid) { return 0; }");
            default -> throw new IllegalArgumentException("不执行静态评审");
        };
        tools.propose(RuntimeContext.builder().sessionId("demo").build(), original, candidate).block();
        assertThat(tools.read(task.source())).isEqualTo(original);
        String result = approvals.decide("demo", approvals.preview("demo").get("token"), true);
        assertThat(result).contains(task == CodingTask.REFACTOR ? "修改前通过" : "修改前失败", "修改后 4/4 通过");
        assertThat(tools.read(task.source())).isEqualTo(candidate);
    }
}
