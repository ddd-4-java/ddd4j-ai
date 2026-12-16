package io.ddd4j.ai.samples.agent.paw;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import io.agentscope.core.agent.RuntimeContext;
import io.ddd4j.ai.extension.agent.service.AgentResult;
import io.ddd4j.ai.extension.agent.service.AgentService;
import io.ddd4j.ai.extension.agent.service.AgentTask;
import io.ddd4j.ai.samples.agent.web.Approvals;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PawToolsTest {
    @TempDir Path root;

    @Test
    void preferenceRequiresOneConfirmationAndSurvivesRestart() throws Exception {
        Approvals approvals = new Approvals();
        PawTools tools = new PawTools(root, approvals);
        RuntimeContext context = RuntimeContext.builder().sessionId("a").build();
        tools.remember(context, "用中文。");
        assertThat(tools.memory()).doesNotContain("用中文");
        Map<String, String> preview = approvals.preview("a");
        assertThatThrownBy(() -> approvals.decide("a", "invalid", true)).isInstanceOf(IllegalArgumentException.class);
        approvals.decide("a", preview.get("token"), true);
        assertThatThrownBy(() -> approvals.decide("a", preview.get("token"), true)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new PawTools(root, approvals).memory()).contains("用中文");
        assertThatThrownBy(() -> tools.read("../MEMORY.md")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.schedule(context, "27:96", "不合法")).isInstanceOf(IllegalArgumentException.class);
        tools.schedule(context, "18:00", "日报");
        approvals.decide("a", approvals.preview("a").get("token"), true);
        assertThat(new PawTools(root, approvals).tasks()).contains("18:00", "日报");
    }

    @Test
    void runsEachConfirmedDailyTaskOnceAcrossRestart() throws Exception {
        Approvals approvals = new Approvals();
        PawTools tools = new PawTools(root, approvals);
        AgentService service = mock(AgentService.class);
        when(service.execute(any(AgentTask.class))).thenReturn(new AgentResult("日报正文", List.of(), null));
        tools.schedule(RuntimeContext.builder().sessionId("s").build(), "18:00", "写日报");
        LocalDateTime now = LocalDateTime.of(2026, 12, 16, 18, 0);
        SessionLifecycleScheduler scheduler = new SessionLifecycleScheduler(tools, service);
        scheduler.run(now);
        assertThat(tools.output("daily-2026-12-16-1.md")).doesNotExist();
        approvals.decide("s", approvals.preview("s").get("token"), true);
        scheduler.run(now);
        new SessionLifecycleScheduler(new PawTools(root, approvals), service).run(now.plusSeconds(30));
        verify(service).execute(any(AgentTask.class));
        assertThat(tools.output("daily-2026-12-16-1.md")).hasContent("日报正文");
    }

    @Test
    void workspaceMustNotSeedOrReadThroughSymlinks(@TempDir Path outside) throws Exception {
        java.nio.file.Files.createDirectories(root.resolve("workspace"));
        java.nio.file.Files.createSymbolicLink(root.resolve("workspace/documents"), outside);
        assertThatThrownBy(() -> new PawTools(root, new Approvals())).isInstanceOf(java.io.IOException.class);
        assertThat(outside.resolve("project.md")).doesNotExist();
    }
}
