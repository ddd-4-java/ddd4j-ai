package io.ddd4j.ai.samples.agent.coding;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.samples.agent.web.Approvals;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 只编辑示例项目。评审、人工确认、修复前后测试、检查原文都完成才替换文件。 */
@Component
public final class CodingTools {
    private final CodingTask task;
    private final Approvals approvals;
    private final ReviewerAgentFactory reviewer;
    private final Path source;
    private final String suite;

    CodingTools(Path home, Approvals approvals, ReviewerAgentFactory reviewer) throws IOException {
        this(home, approvals, reviewer, "bugfix");
    }

    @Autowired
    CodingTools(@Value("${sample.home}") Path home, Approvals approvals, ReviewerAgentFactory reviewer,
                @Value("${sample.task}") String taskName) throws IOException {
        this.task = CodingTask.select(taskName);
        this.approvals = approvals;
        this.reviewer = reviewer;
        Path workspace = home.resolve("workspace");
        if (Files.isSymbolicLink(workspace)) {
            throw new IOException("工作空间目录不允许符号链接");
        }
        source = Files.createDirectories(workspace).resolve(task.source());
        suite = new ClassPathResource("fixture/" + task.suite()).getContentAsString(StandardCharsets.UTF_8);
        if (Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) {
            try (InputStream input = new ClassPathResource("fixture/" + task.source()).getInputStream()) {
                Files.copy(input, source);
            }
        }
    }

    CodingTask task() {
        return task;
    }

    void registerReview(Toolkit toolkit) {
        Map<String, List<Finding>> findings = new ConcurrentHashMap<>();
        toolkit.registerTool(new AddFindingTool(findings, task));
        toolkit.registerTool(new ListFindingsTool(findings, task));
    }

    /**
     * 只读当前源码和随应用提供的验收测试。
     * @param name 允许的文件名
     * @return 实际内容
     * @throws IOException 无法读取
     */
    @Tool(name = "read_file", description = "读取当前任务的包内验收测试、源码或诊断堆栈", readOnly = true)
    public String read(@ToolParam(name = "name", description = "文件名，不带目录") String name) throws IOException {
        if (task.suite().equals(name)) {
            return suite;
        }
        if (task == CodingTask.DIAGNOSE && "stacktrace.txt".equals(name)) {
            return new ClassPathResource("fixture/stacktrace.txt", CodingTools.class.getClassLoader())
                    .getContentAsString(StandardCharsets.UTF_8);
        }
        if (!task.source().equals(name) || Files.isSymbolicLink(source.getParent())
                || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || Files.size(source) > 16384) {
            throw new IllegalArgumentException("仅支持示例源码和测试文件");
        }
        String content = Files.readString(source);
        if (task == CodingTask.REVIEW) {
            // 审查展示实际行号，包含空行。可编辑任务仍返回原文供精确替换。
            StringBuilder numbered = new StringBuilder();
            int line = 1;
            for (String text : content.lines().toList()) {
                numbered.append(line++).append(" | ").append(text).append('\n');
            }
            return numbered.toString();
        }
        return content;
    }

    /**
     * 创建一次替换，独立模型复核后才允许浏览器确认。
     * @param ctx 当前会话
     * @param before 原文件中的唯一原文
     * @param after 替换文本
     * @return 等待确认的提示
     * @throws IOException 无法读取源码
     */
    @Tool(name = "propose_patch", description = "只替换当前任务源文件的一段唯一原文，返回人工确认预览，不能改动验收测试")
    public Mono<String> propose(RuntimeContext ctx,
            @ToolParam(name = "before", description = "原文，必须与已经读取的源码完全匹配") String before,
            @ToolParam(name = "after", description = "Java 替换内容，保持原方法签名") String after) throws IOException {
        if (task == CodingTask.REVIEW) {
            throw new IllegalArgumentException("只读审查任务不能修改代码");
        }
        String original = read(task.source());
        if (!StringUtils.hasText(before) || !StringUtils.hasText(after) || before.equals(after)
                || after.length() > 4096 || StringUtils.countOccurrencesOf(original, before) != 1) {
            throw new IllegalArgumentException("原文必须唯一且有实际变更");
        }
        String candidate = original.replace(before, after);
        if (candidate.getBytes(StandardCharsets.UTF_8).length > 16384) {
            throw new IllegalArgumentException("替换后的文件不能超过 16 KiB");
        }
        String diff = "--- " + task.source() + "\n+++ " + task.source() + "\n-" + before.replace("\n", "\n-")
                + "\n+" + after.replace("\n", "\n+");
        return reviewer.review(task.goal + "\n" + original + "\n" + diff).map(review -> approvals.propose(ctx.getSessionId(),
                diff + "\n\n独立评审\n" + review + "\n\n确认后在隔离容器执行两轮测试，仅通过后保存。",
                () -> apply(original, candidate)));
    }

    private synchronized String apply(String original, String candidate) throws Exception {
        checkCurrent(original);
        boolean baseline = TestAgent.test(task, original, suite, false);
        if (task == CodingTask.REFACTOR && !baseline) {
            throw new IllegalStateException("原始行为未通过基准验证，保留原文件");
        }
        if (!TestAgent.test(task, candidate, suite, true)) {
            throw new IllegalStateException("新代码未通过测试，保留原文件");
        }
        Path tmp = Files.createTempFile(source.getParent(), "patch-", ".java");
        try {
            Files.writeString(tmp, candidate);
            checkCurrent(original);
            Files.move(tmp, source, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
        return "修改前" + (baseline ? "通过" : "失败") + "，修改后 4/4 通过，已更新 " + task.source();
    }

    private void checkCurrent(String expected) throws IOException {
        if (!expected.equals(read(task.source()))) {
            throw new IllegalStateException("源文件已变更，请重新评审");
        }
    }
}
