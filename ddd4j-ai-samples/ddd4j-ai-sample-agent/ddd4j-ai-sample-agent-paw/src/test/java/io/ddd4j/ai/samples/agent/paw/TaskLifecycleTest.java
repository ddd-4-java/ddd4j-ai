package io.ddd4j.ai.samples.agent.paw;

import io.agentscope.core.agent.RuntimeContext;
import io.ddd4j.ai.extension.agent.service.AgentResult;
import io.ddd4j.ai.extension.agent.service.AgentService;
import io.ddd4j.ai.extension.agent.service.AgentTask;
import io.ddd4j.ai.samples.agent.web.Approvals;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskLifecycleTest {
    private final RuntimeContext session = RuntimeContext.builder().sessionId("a").build();
    private final Approvals approvals = new Approvals();
    @TempDir Path root;

    @Test
    void weeklyChangesAreApprovedDurableAndBoundToTheOriginalRevision() throws Exception {
        PawTools tools = new PawTools(root, approvals);
        tools.weekly(session, "17:00", "FRIDAY", "周报");
        assertThat(tools.tasks()).isEmpty();
        confirm("a");
        assertThat(new PawTools(root, approvals).tasks()).contains("FRIDAY", "周报");
        tools.cancel(RuntimeContext.builder().sessionId("b").build(), 1);
        tools.update(session, 1, "16:30", "THURSDAY", "更新周报");
        confirm("a");
        assertThatThrownBy(() -> confirm("b")).isInstanceOf(IllegalStateException.class);
        assertThat(tools.tasks()).contains("THURSDAY", "16:30").doesNotContain("FRIDAY");
        AgentService agent = mock(AgentService.class);
        when(agent.execute(any(AgentTask.class))).thenReturn(new AgentResult("本周完成更新", List.of(), null));
        LocalDateTime when = LocalDateTime.of(2026, 12, 17, 16, 30);
        new SessionLifecycleScheduler(tools, agent).run(when);
        PawTools restart = new PawTools(root, approvals);
        new SessionLifecycleScheduler(restart, agent).run(when.plusSeconds(22));
        assertThat(restart.history()).contains("2026-12-17", "SUCCESS", "weekly-", "更新周报");
        restart.cancel(session, 1);
        confirm("a");
        assertThat(new PawTools(root, approvals).tasks()).isEmpty();
        new SessionLifecycleScheduler(restart, agent).run(when.plusWeeks(1));
        verify(agent).execute(any(AgentTask.class));
        assertThat(restart.history()).contains("SUCCESS");
    }

    @Test
    void reminderSubtractsLeadDaysAndRunsOnlyOnceEvenOnFailure() throws Exception {
        PawTools tools = new PawTools(root, approvals);
        LocalDate target = LocalDate.now().plusDays(10);
        tools.reminder(session, target.toString(), 2, "10:30", "验收里程碑");
        confirm("a");
        assertThat(tools.tasks()).contains(target.minusDays(2).toString());
        AgentService agent = mock(AgentService.class);
        when(agent.execute(any(AgentTask.class))).thenThrow(new IllegalStateException("private message"));
        SessionLifecycleScheduler scheduler = new SessionLifecycleScheduler(tools, agent);
        LocalDateTime due = target.minusDays(2).atTime(10, 30);
        scheduler.run(due.minusDays(1));
        scheduler.run(due);
        scheduler.run(due.plusSeconds(20));
        scheduler.run(due.plusDays(1));
        verify(agent).execute(any(AgentTask.class));
        assertThat(tools.history()).contains("FAILED", "验收里程碑").doesNotContain("private message");
    }

    @Test
    void oldDailyTasksRemainAvailableAndDocumentsAndSkillsStayBounded() throws Exception {
        Path workspace = Files.createDirectories(root.resolve("workspace"));
        Files.writeString(workspace.resolve("tasks.txt"), "07:30 旧日报\n");
        PawTools tools = new PawTools(root, approvals);
        assertThat(tools.tasks()).contains("旧日报");
        tools.cancel(session, 1);
        confirm("a");
        assertThat(new PawTools(root, approvals).tasks()).isEmpty();
        for (String skill : List.of("daily-report", "weekly-report", "meeting-summary", "knowledge-search", "project-review")) {
            assertThat(tools.skill(skill)).isNotBlank();
        }
        assertThat(tools.today()).contains("project.md");
        assertThatThrownBy(() -> tools.weekly(session, "15:00", "THURSDAY", "换\n行")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.cancel(session, 1000)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.skill("../")).isInstanceOf(IllegalArgumentException.class);
    }

    private void confirm(String id) throws Exception {
        approvals.decide(id, approvals.preview(id).get("token"), true);
    }
}
