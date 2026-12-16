package io.ddd4j.ai.samples.agent.coding;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 固定测试命令。容器无网络、无主机挂载、无密钥，不接受模型指定镜像或命令。 */
final class TestAgent {
    private TestAgent() {
    }

    static boolean test(CodingTask task, String source, String suite, boolean revised) throws Exception {
        if (task == CodingTask.REVIEW) {
            throw new IllegalArgumentException("只读评审没有代码执行权限");
        }
        // 占位符仅来自固定枚举和执行阶段。源码与套件只经标准输入传递，不能改变命令或路径。
        String script = ("read -r code; read -r suite; echo \"$code\" | base64 -d > %1$s; "
                + "echo \"$suite\" | base64 -d > %2$s; "
                + "javac -encoding UTF-8 -J-Xmx128m -J-XX:TieredStopAtLevel=1 -J-XX:ActiveProcessorCount=1 "
                + "-proc:none %1$s %2$s || exit 30; "
                + "java -ea -Xmx96m -XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=1 %3$sTest %4$s > result.txt || exit 31; "
                + "grep -qxF 'PASS 4/4' result.txt || exit 31")
                .formatted(task.source(), task.suite(), task.className, revised ? "candidate" : "");
        Process process = new ProcessBuilder("docker", "run", "--pull=never", "--rm", "-i", "--network=none",
                "--read-only", "--cap-drop=ALL", "--security-opt=no-new-privileges", "--user=65534:65534",
                "--pids-limit=96", "--memory=512m", "--cpus=1", "--tmpfs=/tmp:rw,noexec,nosuid,size=32m",
                "-w", "/tmp", "eclipse-temurin:21-jdk-alpine", "timeout", "35", "sh", "-ec", script)
                .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            try (OutputStream stream = process.getOutputStream()) {
                for (String file : List.of(source, suite)) {
                    stream.write(Base64.getEncoder().encode(file.getBytes(StandardCharsets.UTF_8)));
                    stream.write('\n');
                }
            }
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("测试超时，未应用补丁");
            }
            return switch (process.exitValue()) {
                case 0 -> true;
                case 31 -> false;
                case 30 -> throw new IllegalStateException("补丁无法编译，请检查 Java 语法");
                case 124, 137, 143 -> throw new IllegalStateException("测试容器超时或被资源限制终止，未应用补丁");
                default -> throw new IOException("测试容器异常退出，状态码 " + process.exitValue() + "。请确认 Docker 和 JDK 21 镜像");
            };
        } finally {
            process.destroyForcibly();
        }
    }
}
