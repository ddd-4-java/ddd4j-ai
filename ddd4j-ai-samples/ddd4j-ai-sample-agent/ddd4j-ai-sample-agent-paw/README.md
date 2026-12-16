# Paw 个人工作空间

[返回智能体目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/agent/paw/PawApplication.java) · [配置](src/main/resources/application.properties)

在仓库根目录使用 JDK 21。下例假设本机 Ollama 正在运行且有 `qwen3:4b-instruct`。其他推理服务见[模型配置](../README.md)。

```sh
./mvnw -pl :ddd4j-ai-sample-agent-paw -am package
export LLM_BASE_URL=http://127.0.0.1:11434
export LLM_MODEL_NAME=qwen3:4b-instruct
app=ddd4j-ai-samples/ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-paw
java -jar "$app/target/ddd4j-ai-sample-agent-paw.jar"
```

打开 [http://127.0.0.1:18084/](http://127.0.0.1:18084/)。工作区根目录默认是 `~/.ddd4j-ai`，可用 `AGENT_HOME` 指向独立目录。只使用适合发给模型的资料。

## 体验记忆、技能和定时任务

1. 说“请记住，以后我的技术日报都用中文写，按项目代号 HZ-042 汇总”。检查预览，先取消一次，再重新提出并确认。仅确认后写入 `paw/workspace/memory/MEMORY.md`。
2. 重启后新建会话，问“查询已确认的长期偏好，日报的项目代号是什么”。查看 `read_memory` 返回的原文。长期偏好属于同一位本机用户，跨会话共享。
3. 说“读取 project.md 和 daily-report 技能，生成日报并提交保存预览”。确认内容含[项目资料](src/main/resources/scaffold/default/documents/project.md)里的验收单号 HZ-6207 及南京中转的待办，再点击确认。报告保存在 `paw/workspace/outputs/`。
4. 说“每周五下午五点生成项目周报”。在预览中核对 `FRIDAY 17:00`、项目范围和时区。取消预览不会创建任务。确认后重启，使用 `list_tasks` 核对编号，再说“把周报改到每周四下午五点”。检查 `update_task` 显示的前后差异。另一会话改过同一任务时，旧审批会失效。
5. 说“查看最近几次定时任务的执行结果”。`task_history` 返回最近十次开始时间、状态和成功时的草稿位置。使用 `cancel_task` 按编号取消未来执行，已开始的推理会结束，已有草稿和历史保留。
6. 说“在 2030 年 6 月 21 日里程碑前两天上午 10 点生成提醒”，将日期换为未来里程碑。核对 `schedule_reminder` 的实际触发日期，检查单次任务和历史。每日任务仍使用 `schedule_daily`。

## 资料、技能和运行边界

[WorkspaceScaffolder](src/main/java/io/ddd4j/ai/samples/agent/paw/WorkspaceScaffolder.java) 只补齐缺失文件。资料目录仅允许直接子级 Markdown 文件，按名称列出前 40 份，每个文件最大 32 KiB。`today_documents` 按本地文件创建日期列出今天新增的可读资料。查询后由模型逐份调用 `read_file` 并标注出处。只加载 `daily-report`、`weekly-report`、`meeting-summary`、`knowledge-search`、`project-review`、`synthesize-report` 六个目录中的技能。保留原有技能时，检查个人定制内容是否适合发送至配置的模型。

[TaskSchedules](src/main/java/io/ddd4j/ai/samples/agent/paw/TaskSchedules.java) 使用 `workspace/schedules/tasks.json` 存储已确认的版本和稳定编号，取消后不再复用该编号。旧工作区仍可读取 `tasks.txt`。首次批准更改时写新登记簿，保留旧文件，之后只读新登记簿。运行期间由单个实例独占工作区。不要手工重排登记簿。

[本机调度器](src/main/java/io/ddd4j/ai/samples/agent/paw/SessionLifecycleScheduler.java) 每 20 秒检查本机时间，在约定分钟触发。它向已配置的真实模型提供任务、已确认的偏好、相应技能和 `project.md`，可能产生模型费用。每次推理独立使用空工具集和内存会话，无权创建其他任务。仅写入 `outputs/` 草稿，不外发提醒。按任务编号和日期保留 `.started` 标记避免重启重复计费，失败记录不写异常原文。执行中断可能留下 `STARTED`，需先核实输出和模型调用再另行安排。串行执行、停机或时钟变化可能错过触发分钟，无自动补跑。

需要实测调度时，在设置好真实模型并构建 JAR 后运行 `python3 scripts/verify_agents.py --live --confirm-fixtures --scheduled-only`。脚本只在临时工作区批准一次里程碑提醒，等待本机下一次约定时刻，核对唯一草稿、验收单号和执行历史，通常需要 2 至 5 分钟。

本应用引入 Ddd4j MCP，默认没有授权任何 MCP 工具。仅在明确配置客户端、固定的应用身份和可信的只读工具后设置 `ddd4j.ai.agent.mcp-tools`。新增外部工具需自行落实调用授权和写操作审批，详见 [MCP 组件设计](../../../docs/superpowers/specs/2026-08-12-mcp-component-design.md)。
