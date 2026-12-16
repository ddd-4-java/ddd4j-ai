package io.ddd4j.ai.samples.agent.paw;

import io.ddd4j.ai.samples.agent.web.Approvals;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 单进程任务登记簿。审批绑定原版本，原子保存，取消后保留编号以免再次执行旧任务。 */
final class TaskSchedules {
    private static final String TASKS = "schedules/tasks.json";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss");
    private final PawTools tools;
    private final Approvals approvals;
    private final List<ScheduledTask> entries;

    TaskSchedules(PawTools tools, Approvals approvals) throws IOException {
        this.tools = tools;
        this.approvals = approvals;
        Path file = tools.file(TASKS);
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 2097152) {
                throw new IllegalStateException("任务登记簿不可用");
            }
            entries = new ArrayList<>(Arrays.asList(JSON.readValue(Files.readString(file), ScheduledTask[].class)));
            for (int i = 0; i < entries.size(); i++) {
                if (entries.get(i).getId() != i + 1) {
                    throw new IllegalStateException("任务编号顺序无效");
                }
            }
        } else {
            // 保留初版已批准的每日任务和运行标记。第一次批准变更后才写新格式，不改原文件。
            entries = new ArrayList<>();
            for (String line : tools.optionalFile("tasks.txt", "").lines().toList()) {
                if (line.length() < 7 || line.charAt(5) != ' ') {
                    throw new IllegalArgumentException("旧任务格式无效，请检查 tasks.txt");
                }
                entries.add(new ScheduledTask(entries.size() + 1, 1, "DAILY", line.substring(0, 5), line.substring(6), false));
            }
        }
    }

    synchronized List<ScheduledTask> active() {
        return entries.stream().filter(task -> !task.isCancelled()).toList();
    }

    synchronized String create(String session, String day, String time, String description) {
        return preview(session, null, new ScheduledTask(entries.size() + 1, 1, day, time, description, false));
    }

    synchronized String change(String session, int id, String day, String time, String description, boolean cancel) {
        if (id < 1 || id > entries.size() || entries.get(id - 1).isCancelled()) {
            throw new IllegalArgumentException("请先核对 list_tasks 返回的有效编号");
        }
        ScheduledTask old = entries.get(id - 1);
        ScheduledTask next = old.revise(day, time, description, cancel);
        if (!cancel && old.summary().equals(next.summary())) {
            throw new IllegalArgumentException("任务未发生变化");
        }
        return preview(session, old, next);
    }

    private String preview(String session, ScheduledTask old, ScheduledTask next) {
        String change = Objects.isNull(old) ? "新建" : "修改\n" + old.summary() + "\n改为";
        String message;
        if (next.isCancelled()) {
            message = "取消后续执行 " + old.summary() + "，保留已开始的执行和历史。";
        } else {
            next.validateUpcoming();
            message = change + " " + next.summary() + "\n本机时区 " + ZoneId.systemDefault()
                    + "。到期时向已配置模型发送任务、偏好、技能和 project.md，可能产生费用。仅在本机保存草稿。";
        }
        return approvals.propose(session, message, () -> save(old, next));
    }

    private synchronized String save(ScheduledTask old, ScheduledTask next) throws IOException {
        int index = next.getId() - 1;
        if (Objects.isNull(old) ? index != entries.size() : entries.get(index) != old) {
            throw new IllegalStateException("任务已变更，请重新核对后再确认");
        }
        if (!next.isCancelled()) {
            next.validateUpcoming();
        }
        List<ScheduledTask> updated = new ArrayList<>(entries);
        if (Objects.isNull(old)) {
            updated.add(next);
        } else {
            updated.set(index, next);
        }
        Path target = tools.file(TASKS);
        Path tmp = Files.createTempFile(target.getParent(), "tasks-", ".json");
        try {
            Files.writeString(tmp, JSON.writeValueAsString(updated));
            if (Files.size(tmp) > 2097152) {
                throw new IllegalStateException("任务登记簿超过 2 MiB");
            }
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            entries.clear();
            entries.addAll(updated);
        } finally {
            Files.deleteIfExists(tmp);
        }
        return (next.isCancelled() ? "已取消 " : "已保存 ") + next.summary();
    }

    /** 按日期和任务编号占用一次执行机会，兼容初版按行号生成的运行标记。 */
    synchronized boolean claim(ScheduledTask task, LocalDateTime now) throws IOException {
        if (!task.due(now) || entries.get(task.getId() - 1) != task) {
            return false;
        }
        String suffix = "-" + now.toLocalDate() + "-" + task.getId();
        for (String kind : List.of("daily", "weekly", "reminder")) {
            if (Files.exists(tools.output(kind + suffix + ".md")) || Files.exists(tools.output(kind + suffix + ".started"))) {
                return false;
            }
        }
        try {
            Files.createFile(tools.output(task.kind() + suffix + ".started"));
        } catch (FileAlreadyExistsException duplicate) {
            return false;
        }
        return true;
    }

    void log(ScheduledTask task, LocalDateTime now, String state, String result) throws IOException {
        Path target = tools.file("schedules/history/" + STAMP.format(now) + "-" + task.getId() + ".txt");
        Files.writeString(target, now + " " + state + " " + task.summary() + " " + result,
                LinkOption.NOFOLLOW_LINKS, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
    }

    String history() throws IOException {
        List<Path> recent;
        try (Stream<Path> stream = Files.list(tools.file("schedules/history"))) {
            recent = stream.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> path.getFileName().toString().matches("[0-9]{8}-[0-9]{6}-[0-9]+[.]txt"))
                    .sorted(Comparator.reverseOrder()).limit(10).toList();
        }
        List<String> rows = new ArrayList<>();
        for (Path file : recent) {
            rows.add(tools.readBounded(file));
        }
        return rows.isEmpty() ? "暂无执行记录" : String.join("\n", rows);
    }

    String list() {
        return active().stream().map(ScheduledTask::summary).collect(Collectors.joining("\n"));
    }
}
