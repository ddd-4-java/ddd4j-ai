package io.ddd4j.ai.samples.agent;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.ddd4j.ai.extension.agent.agent.AgentScopeAgentAdapter;
import io.ddd4j.ai.extension.agent.service.AgentTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;

class AgentApplicationTest {

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void separateRunsDoNotInheritStateOrWriteSessionFiles(@TempDir Path root) {
        String property = "agentscope.state.home";
        Path states = root.resolve("state");
        String previous = System.setProperty(property, states.toString());
        try {
            for (String input : new String[]{"first", "second"}) {
                try (HarnessAgent agent = ChatSessions.create(root.resolve(input))) {
                    AgentSample sample = new AgentSample(agent);
                    assertThat(sample.run(input)).contains(input, "第 1 轮");
                    assertThat(sample.run("刚才说了什么")).contains("第 2 轮", "最早的消息是「" + input + "」");
                }
            }
            assertThat(states.resolve("DDD4J")).doesNotExist();
        } finally {
            if (Objects.isNull(previous)) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previous);
            }
        }
    }

    @Test
    void executesToolsAndReturnsTheirActualResults(@TempDir Path workspace) {
        try (HarnessAgent agent = ChatSessions.create(workspace)) {
            AgentSample sample = new AgentSample(agent);
            assertThat(sample.run("你好")).contains("你好");
            assertThat(sample.run("/review")).contains("Checkout.java:42", "BigDecimal", "\n- **[high]**");
            assertThat(sample.runAsync("/data").block(Duration.ofSeconds(20)))
                    .contains("sales", "订单").doesNotContain("Checkout.java");
            assertThat(sample.run("/lookup 记忆")).contains("记忆", "已核对");
        }
    }

    @Test
    void pawExpiresOnlyAfterIdleLimitAndRejectsBadInput(@TempDir Path workspace) {
        try (HarnessAgent agent = ChatSessions.create(workspace)) {
            AgentSample sample = new AgentSample(agent);
            assertThat(sample.run("/paw 30")).contains("沿用会话");
            assertThat(sample.run("/paw 31")).contains("新会话");
            assertThat(sample.run("/paw -1")).contains("用法");
        }
    }

    @Test
    void concurrentUsersWithTheSameSessionIdHaveDifferentHistories(@TempDir Path root) {
        try (HarnessAgent harness = ChatSessions.create(root)) {
            AgentScopeAgentAdapter service = new AgentScopeAgentAdapter(harness);
            Mono.zip(service.executeAsync(new AgentTask("Alice", Map.of(), "same", "alice")),
                    service.executeAsync(new AgentTask("Bob", Map.of(), "same", "bob")))
                    .doOnNext(pair -> {
                        assertThat(pair.getT1().output()).contains("第 1 轮", "Alice").doesNotContain("Bob");
                        assertThat(pair.getT2().output()).contains("第 1 轮", "Bob").doesNotContain("Alice");
                    }).block(Duration.ofSeconds(20));
            for (String user : new String[]{"Alice", "Bob"}) {
                assertThat(service.execute(new AgentTask("上次说了什么", Map.of(), "same",
                        user.toLowerCase(java.util.Locale.ROOT))).output()).contains("第 2 轮", "最早的消息是「" + user + "」");
            }
        }
    }

    @Test
    void restrictedHarnessDoesNotExposeInjectedFrameworkTools(@TempDir Path root) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new DemoTools());
        try (HarnessAgent agent = io.ddd4j.ai.samples.agent.web.ChatSessions.restricted(HarnessAgent.builder()
                .name("limited").model(new DemoChatModel()).workspace(root)
                .stateStore(new InMemoryAgentStateStore()), toolkit)) {
            assertThat(agent.getToolkit().getToolNames()).isEqualTo(toolkit.getToolNames());
            assertThat(agent.getToolkit().getToolNames()).doesNotContain("wait_async_results", "load_skill_through_path", "execute");
        }
    }
}
