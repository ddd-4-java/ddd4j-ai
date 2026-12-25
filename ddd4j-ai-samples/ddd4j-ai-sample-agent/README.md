# 五个独立的 AgentScope 智能体

[返回示例目录](../README.md) · [组件设计](../../docs/superpowers/specs/2026-08-12-agent-component-design.md) · [聚合 POM](pom.xml)

每个应用都有自己的 Spring Boot 入口、模型配置、工具、工作区和可执行 JAR。只启动需要的一个即可。父项目只构建子项目，旧的单个命令行 JAR 已退出运行路径。

| 应用 | 本机地址 | 用自然语言试一试 | 如何判断有效 |
| --- | --- | --- | --- |
| [Chat](ddd4j-ai-sample-agent-chat/README.md) | [18081](http://127.0.0.1:18081/) | 查一下订单 DDD20260001 的物流和发货时效 | 物流和发货规则的入参来自订单工具返回的单号与仓库。切换酒店模式可连续筛选和比较 |
| [Coding](ddd4j-ai-sample-agent-coding/README.md) | [18082](http://127.0.0.1:18082/) | 读取金额计算代码和测试，修复精度问题，提交预览 | 有原文、补丁、第二次模型评审，确认后可见前后测试结果。另有满减、边界测试、只读审查、重构与堆栈诊断 |
| [Data](ddd4j-ai-sample-agent-data/README.md) | [18083](http://127.0.0.1:18083/) | 按商品分析销售额和退款率，给出对比图 | 核对参数化 SQL、原始行和图表，追问可只换图或更换分组 |
| [Paw](ddd4j-ai-sample-agent-paw/README.md) | [18084](http://127.0.0.1:18084/) | 记住我的日报偏好，然后根据工作区资料整理日报 | 分两轮确认，重启后能读回已确认偏好，报告有资料出处。任务可修改、取消和查历史 |
| [Training](ddd4j-ai-sample-agent-training/README.md) | [18085](http://127.0.0.1:18085/) | 查一下订单 DDD20260001 的物流和发货时效 | 使用隔离台账和真实模型。[历史数据准备](ddd4j-ai-sample-agent-training/HISTORY.md)后可在[客服质检台](ddd4j-ai-sample-agent-training/WORKBENCH.md)标注并封存版本，再离线训练 LoRA、部署并对比工具调用与回答。请先按训练说明启动本机模板服务 |

## 运行

用 JDK 21 和仓库自带的 Maven Wrapper，在仓库根目录构建。使用已运行的本地 Ollama 时，先准备支持工具调用的模型。已有其他兼容服务时，直接配置其地址和真实模型名。

```sh
./mvnw -B -nsu -ntp -DskipTests=false -pl :ddd4j-ai-sample-agent -am package
ollama pull qwen3:4b-instruct
export LLM_BASE_URL=http://127.0.0.1:11434
export LLM_MODEL_NAME=qwen3:4b-instruct
root=ddd4j-ai-samples/ddd4j-ai-sample-agent
java -jar "$root/ddd4j-ai-sample-agent-chat/target/ddd4j-ai-sample-agent-chat.jar"
```

打开对应页面，点击示例问题可先编辑再发送。右侧显示本轮工具入参、返回和模型报告的用量。模型可能选择不同的调用顺序，验收要看实际工具结果和后续回答。页面可切换或新建会话，同一端口用同一浏览器恢复文本与图表。新会话保留同一工作区的资料、已批准的记忆及代码变更。

| 变量 | 约定 |
| --- | --- |
| `LLM_MODEL_NAME` | 必填。使用服务端已加载且支持 OpenAI Chat Completions 工具调用的模型。留空会导致启动失败。 |
| `LLM_BASE_URL` | 默认 `http://127.0.0.1:11434`。本地测试使用服务根地址，SDK 请求 `/v1/chat/completions`。 |
| `LLM_API_KEY` | 仅显式回环端点允许无密钥。远程端点由运行环境注入密钥，使用 HTTPS。不要把密钥写入示例、日志或启动参数。 |
| `LLM_STREAM` | Training 默认 `false`，其余应用默认 `true`。服务只支持非流式响应时设为 `false`，浏览器仍通过 SSE 接收事件。 |
| `AGENT_HOME` | 默认 `~/.ddd4j-ai`。每个子项目使用独立的 `chat`、`coding`、`data`、`paw` 或 `training` 子目录。若要重新体验初始数据，使用新的空目录。 |
| `CHAT_SCENE` | Chat 默认 `order`，设为 `hotel` 时仅注册五个酒店工具。切换场景要重启。 |
| `HOTEL_DATA_PATH` | Chat 酒店模式和 Data 共用的可选本地 JSON 路径。未设置时只使用本仓库七条原创演示记录。 |
| `CODING_TASK` | Coding 可选 `bugfix`、`feature`、`test`、`review`、`refactor` 和 `diagnose`。每次启动只选择一个任务。 |
| `SERVER_PORT` | 可覆盖应用端口。五个应用默认仅监听本机回环地址。 |

本机单用户示例没有认证和多租户权限系统。推理会向所选端点发送对话、工具定义、所需文件和查询结果，使用非敏感资料。浏览器将历史保存在站点本地存储，服务端用 `sessions/` 保存 AgentScope 状态。关闭页面不会清除文件。`runtime/` 是 Harness 的运行目录，与可供工具操作的 `workspace/` 分离。工作区应为本人独占的可信目录，勿将应用反向代理到公网。

## 从请求追到结果

1. [共享页面](shared/resources/static/index.html) 从 `GET /api/info` 读取应用标题、模型和工具名。此接口显示配置，首次推理才能确认模型可用。
2. [ChatController](shared/java/io/ddd4j/ai/samples/agent/web/ChatController.java) 接收 `POST /api/sessions/{UUID}/messages` 和 JSON `{"text":"查订单 DDD20260001"}`。服务端固定本地用户，调用 `AgentService.streamEvents`。同一请求只订阅一次。
3. [ChatSessions](shared/java/io/ddd4j/ai/samples/agent/web/ChatSessions.java) 用 Ddd4j 装配的模型和工具构建 Harness。模型生成调用，工具执行后将结果回填模型。`call`、`args`、`output`、`tool`、`usage`、`answer`、`done` 和 `error` 等 SSE 事件区分执行、结果和失败。浏览器不展示内部推理。
4. [Approvals](shared/java/io/ddd4j/ai/samples/agent/web/Approvals.java) 暂存写入预览。`GET /api/sessions/{UUID}/pending` 只向本机客户端提供一次性令牌。`POST /api/sessions/{UUID}/decision` 接收 `token` 及 `decision`，只接受 `approve` 或 `cancel`。令牌绑定会话、十分钟失效，重启清空。操作失败必须重新生成预览。确认依据是服务端的执行结果。

## 验证

构建五个 JAR 后使用 Python 3.9 或以上版本。脚本在一次性工作区运行。`--live` 会请求实际模型并消耗推理资源，确认测试样例的补丁、记忆和报告。Docker 须已启动并准备好下方镜像，脚本不会向工作仓库应用补丁。

```sh
python3 scripts/verify_agents.py --contract
docker pull eclipse-temurin:21-jdk-alpine
python3 scripts/verify_agents.py --live --confirm-fixtures --extended
```

`--contract` 启动本机测试端点，检查模型实际收到的工具清单、工具结果回填、跨会话隔离、同源限制、取消和重放。Training 的真实训练与双模型对比见[单独说明](ddd4j-ai-sample-agent-training/README.md)。`--live` 使用上面的模型配置，覆盖其余四个应用，验证订单追问、源码修改与容器测试、H2 聚合、Paw 重启记忆及报告写入。追加 `--extended` 会继续验证酒店多轮筛选、结构化查询和换图、周报重启与改期取消，以及其余五类编码任务。在受限工作区内执行模型生成的代码仍需判断风险，仅在可信测试机上显式使用 `--confirm-fixtures`。端点不可用、没有实际工具调用或结果不符均会失败。旧的离线模型仅保留在 Chat 测试源码中。

## 上游来源和二次整合

Chat、Coding、Data 和 Paw 从本地 `agentscope-java/agentscope-examples/agents` 复制并按下表移植。Training 在 Chat 的订单场景上扩展，训练流程参考 `spring-ai-ollama-fine-tuning`。保留原有版权头和 [Apache 2.0 许可](shared/resources/META-INF/LICENSE-AGENTSCOPE.txt)，每个可执行包均带该许可。所有应用使用 Ddd4j BOM 管理的 AgentScope 2.0.5。表中的标签标识移植来源。共享 Web 源码在五个模块各自编译，不要求安装上游项目或其他示例。

| 上游示例 | 源码快照 | 保留与调整 |
| --- | --- | --- |
| `agentscope-chat` | `a180315f253b296618abc920c475eb3378a0bf3f` | 会话、事件转换、控制器和浏览器交互适配 2.0.2，移除运行时演示模型和对 2.1 会话接口的依赖。 |
| `agentscope-codingagent` | `v2.0.2` | 移植 Finding、意见记录与列表、独立评审。将代码托管平台操作收窄为本机演示源码、人工复核和隔离测试。 |
| `agentscope-dataagent` | `v2.0.2` | 移植数据源目录、注册表和工具。示例使用内置 CSV、H2 受限统计计划和本地 ECharts 资源。 |
| `agentscope-paw` | `v2.0.2` | 移植工作区初始化、报告技能和任务生命周期。单机保存记忆、报告和调度，不默认接入外部消息渠道。 |

`v2.0.2` 对应 `a5d6213eaaf621569bfdd4bafd84a9eeb1bbdbf8`。应用只保留上述场景需要的上游代码，未引入独立管理后台、通用 Shell、任意数据库连接或工作区任意文件访问。
