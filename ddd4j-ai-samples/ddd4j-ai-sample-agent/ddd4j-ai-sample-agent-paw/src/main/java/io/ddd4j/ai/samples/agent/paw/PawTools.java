package io.ddd4j.ai.samples.agent.paw;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.ddd4j.ai.samples.agent.web.Approvals;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/** 单用户工作空间。模型只读授权资料，写入必须由用户确认。 */
@Component
public final class PawTools {
    private final Path workspace;
    private final Approvals approvals;
    private final TaskSchedules schedules;

    PawTools(@Value("${sample.home}") Path home, Approvals approvals) throws IOException {
        this.approvals = approvals;
        workspace = home.resolve("workspace");
        WorkspaceScaffolder.scaffold(workspace, "Paw", "只整理本地资料，不向外发送。");
        schedules = new TaskSchedules(this, approvals);
    }

    Path file(String name) {
        Path path = workspace.resolve(name).normalize();
        if (!path.startsWith(workspace)) {
            throw new IllegalArgumentException("禁止访问工作区外的文件");
        }
        for (Path current = path; ; current = current.getParent()) {
            if (Files.isSymbolicLink(current)) {
                throw new IllegalArgumentException("禁止符号链接");
            }
            if (current.equals(workspace)) {
                break;
            }
        }
        return path;
    }

    String readBounded(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 32768) {
            throw new IllegalArgumentException("文件不可用或超过 32 KiB");
        }
        return Files.readString(path);
    }

    /**
     * 列出授权文档。
     * @return 文件名列表
     * @throws IOException 目录读取失败
     */
    @Tool(name = "list_files", description = "列出个人工作空间内的可用 Markdown 资料", readOnly = true)
    public List<String> files() throws IOException {
        try (Stream<Path> stream = Files.list(file("documents"))) {
            return stream.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".md"))
                    .sorted().limit(40).toList();
        }
    }

    /**
     * 读取本地资料。
     * @param name 文档文件名
     * @return 原文
     * @throws IOException 文件读取失败
     */
    @Tool(name = "read_file", description = "读取个人资料目录中一份文档，示例为 project.md", readOnly = true)
    public String read(@ToolParam(name = "name", description = "文件名，不带目录") String name) throws IOException {
        if (!files().contains(name)) {
            throw new IllegalArgumentException("未授权文件");
        }
        return readBounded(file("documents/" + name));
    }

    /**
     * 按任务加载本地技能。
     * @param name 技能名
     * @return 技能正文
     * @throws IOException 技能读取失败
     */
    @Tool(name = "load_skill", description = "按工作目标加载工作区内已授权的本地技能", readOnly = true)
    public String skill(@ToolParam(name = "name", description = "daily-report、weekly-report、meeting-summary、knowledge-search、project-review、synthesize-report") String name)
            throws IOException {
        if (!WorkspaceScaffolder.SKILLS.contains(name)) {
            throw new IllegalArgumentException("未知技能");
        }
        return readBounded(file("skills/" + name + "/SKILL.md"));
    }

    /**
     * 读取用户批准的跨会话偏好。
     * @return 偏好内容
     * @throws IOException 读取失败
     */
    @Tool(name = "read_memory", description = "查询用户已确认的长期偏好", readOnly = true)
    public String memory() throws IOException {
        return optionalFile("memory/MEMORY.md", "尚未保存偏好");
    }

    String optionalFile(String name, String empty) throws IOException {
        Path target = file(name);
        return Files.exists(target) ? readBounded(target) : empty;
    }

    /**
     * 建议保存长期偏好。
     * @param context 执行上下文
     * @param text 用户主动要求记住的内容
     * @return 等待确认的提示
     */
    @Tool(name = "remember_preference", description = "用户明确要求记住某项偏好时提交保存建议，等待确认")
    public String remember(RuntimeContext context,
            @ToolParam(name = "text", description = "要保存的用户偏好") String text) {
        return propose(context, "memory/MEMORY.md", text, true);
    }

    /**
     * 建议保存当前报告。
     * @param context 执行上下文
     * @param text Markdown 报告
     * @return 等待确认的提示
     */
    @Tool(name = "propose_report", description = "把完整报告交给用户预览，确认后写入 outputs")
    public String report(RuntimeContext context, @ToolParam(name = "text", description = "报告全文") String text) {
        return propose(context, "outputs/" + UUID.randomUUID() + ".md", text, false);
    }

    /**
     * 列出本地当天新建的资料，再按需要读取原文。
     * @return 当天创建、可以授权读取的文档名
     * @throws IOException 目录读取失败
     */
    @Tool(name = "today_documents", description = "按本地创建时间列出今天新增的资料，使用 read_file 读取", readOnly = true)
    public List<String> today() throws IOException {
        List<String> result = new ArrayList<>();
        for (String name : files()) {
            BasicFileAttributes attrs = Files.readAttributes(file("documents/" + name),
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.creationTime().toInstant().atZone(ZoneId.systemDefault()).toLocalDate().equals(LocalDate.now())) {
                result.add(name);
            }
        }
        return result;
    }

    /** 查询已批准任务。
     * @return 任务编号、频率、时间和内容
     */
    @Tool(name = "list_tasks", description = "查看已批准任务的编号、星期、时间和内容。修改、取消前先用它核对", readOnly = true)
    public String tasks() {
        return schedules.list();
    }

    /** 只读查看运行记录。
     * @return 最近十次执行时间、结果和输出文件
     * @throws IOException 读取失败
     */
    @Tool(name = "task_history", description = "列出最近十次定时执行的时间、状态与草稿位置", readOnly = true)
    public String history() throws IOException {
        return schedules.history();
    }

    /** 每天运行一次任务。
     * @param context 执行上下文
     * @param time 本地时刻
     * @param task 任务描述
     * @return 等待确认的提示
     */
    @Tool(name = "schedule_daily", description = "安排每天定时用模型生成本地报告草稿，需批准，不会外发")
    public String schedule(RuntimeContext context, @ToolParam(name = "time", description = "24小时 HH:mm") String time,
                           @ToolParam(name = "task", description = "单行任务描述") String task) {
        return schedules.create(context.getSessionId(), "DAILY", time, task);
    }

    /** 每周在指定星期运行一次任务。
     * @param context 执行上下文
     * @param time 本地时刻
     * @param day 星期名
     * @param task 任务描述
     * @return 等待确认的提示
     */
    @Tool(name = "schedule_weekly", description = "安排每周指定星期生成本地周报或草稿，需批准")
    public String weekly(RuntimeContext context,
                         @ToolParam(name = "time", description = "24小时 HH:mm") String time,
                         @ToolParam(name = "day", description = "英文大写星期名，如 FRIDAY") String day,
                         @ToolParam(name = "task", description = "单行任务描述") String task) {
        return schedules.create(context.getSessionId(), DayOfWeek.valueOf(day).name(), time, task);
    }

    /** 在指定里程碑前生成一次本地提醒。
     * @param context 执行上下文
     * @param milestone 里程碑日期
     * @param days 提前天数
     * @param time 本地时刻
     * @param task 提醒内容
     * @return 等待确认的提示
     */
    @Tool(name = "schedule_reminder", description = "在未来里程碑日前指定天数生成一次本机提醒草稿，不对外推送，需批准")
    public String reminder(RuntimeContext context,
                           @ToolParam(name = "milestone", description = "里程碑日期 yyyy-MM-dd") String milestone,
                           @ToolParam(name = "days", description = "提前多少天，0 至 365") int days,
                           @ToolParam(name = "time", description = "24小时 HH:mm") String time,
                           @ToolParam(name = "task", description = "单行提醒描述") String task) {
        if (days < 0 || days > 365) {
            throw new IllegalArgumentException("提前天数仅允许 0 至 365");
        }
        LocalDate due = LocalDate.parse(milestone).minusDays(days);
        return schedules.create(context.getSessionId(), due.toString(), time, task + "（里程碑 " + milestone + "）");
    }

    /** 修改现有任务。只更新用户指定的字段。
     * @param context 执行上下文
     * @param id 任务编号
     * @param time 新时间
     * @param day 新周期或新提醒日期
     * @param task 新描述
     * @return 等待确认的提示
     */
    @Tool(name = "update_task", description = "按 list_tasks 返回的编号修改时间、周期或描述。省略的字段保持不变，需批准")
    public String update(RuntimeContext context, @ToolParam(name = "id", description = "任务数字编号") int id,
                         @ToolParam(name = "time", description = "24小时 HH:mm", required = false) String time,
                         @ToolParam(name = "day", description = "DAILY、英文大写星期或 yyyy-MM-dd 提醒日期", required = false) String day,
                         @ToolParam(name = "task", description = "单行任务描述", required = false) String task) {
        return schedules.change(context.getSessionId(), id, day, time, task, false);
    }

    /** 取消任务的未来执行。
     * @param context 执行上下文
     * @param id 任务编号
     * @return 等待确认的提示
     */
    @Tool(name = "cancel_task", description = "按 list_tasks 返回的编号取消后续执行，保留历史和已开始的执行，需批准")
    public String cancel(RuntimeContext context, @ToolParam(name = "id", description = "任务数字编号") int id) {
        return schedules.change(context.getSessionId(), id, null, null, null, true);
    }

    TaskSchedules schedules() {
        return schedules;
    }

    private String propose(RuntimeContext context, String name, String text, boolean append) {
        if (!StringUtils.hasText(text) || text.length() > 8000) {
            throw new IllegalArgumentException("内容为空或过长");
        }
        return approvals.propose(context.getSessionId(), "确认写入 " + name + "\n\n" + text, () -> {
            if (append) {
                Path target = file(name);
                if ((Files.exists(target) ? Files.size(target) : 0) + (text + "\n").getBytes(StandardCharsets.UTF_8).length > 32768) {
                    throw new IllegalStateException("偏好记录不能超过 32 KiB");
                }
                Files.writeString(target, text + "\n", LinkOption.NOFOLLOW_LINKS,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } else {
                Files.writeString(file(name), text + "\n", StandardOpenOption.CREATE_NEW);
            }
            return "已写入 " + name;
        });
    }

    Path output(String name) {
        return file("outputs/" + name);
    }
}
