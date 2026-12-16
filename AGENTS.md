# 工程协作规范

## Java 类型与分支一致性

- 所有分支禁止 Java `record` 声明，覆盖生产、测试、示例、嵌套和局部类型；使用普通类保持各版本线统一。新增类型不得使用 `record`。
- 原 record 的迁移使用 `final` 类与 `private final` 字段，保留组件同名访问器 `x()`、构造参数顺序、校验和归一化、防御性复制，以及原有 `equals`、`hashCode`、`toString` 行为。禁止用可变 Bean 或 Lombok `@Data` 替代不可变契约。
- 框架无 Jackson 依赖的不可变类以只读 `getX()` 与 JDK `ConstructorProperties` 保留 JSON 属性和构造参数名；使用裁剪运行时时需保留 `java.desktop` 模块。各版本线仍分别验证真实 Jackson/JDK 行为。
- 执行 `python3 scripts/check_no_records.py` 与 `python3 -m unittest discover -s scripts -p 'test_check_no_records.py'` 检查禁用规则；提交前必须通过，并运行受影响模块测试。
- 历史回归证据 `docs/**/baseline-*.java.snapshot` 保存原始字节，只作归档，不参与编译；guard 检查全部 Git 跟踪的 `.java` 源文件，归档证据不作为当前实现或通过证明。旧规格中的 record 选型由本规则取代。

## Ddd4j AI 的定位与版本边界

本仓库为 DDD / COLA 业务系统提供可按需引入的 AI 组件。应用层组织用例，基础设施层适配模型、知识库与工具，领域层负责业务规则和状态变更。
优先复用 Spring AI 已有抽象。Ddd4j 的扩展重点是业务端口、租户与权限、运行时适配、模型路由、文档及语音处理。

以下调研基于 2026-12-15 的 [Spring AI 项目页](https://spring.io/projects/spring-ai/)、
[2.1.0 发布说明](https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/) 和
[Spring AI Agent 公告](https://spring.io/blog/2026/12/03/spring-ai-agent-announcement/)，最初调研基线为 `cbb0a01`，3.0.x 在 2026-12-16 继承 `2.0.x` 的 `ef8e961`。
后续先核对当前分支的 POM、源码和测试。下文标注的候选方案、上游规划与待验证项均未自动纳入开发范围。

| 范围 | 版本与维护决策 |
| --- | --- |
| `2.0.x` | Ddd4j AI 保持 2.0.x 坐标。当前 Spring AI 及 retry 为 2.1.0，Spring AI Alibaba Graph 为 2.1.0.1，MCP Java SDK 为 2.2.0，AgentScope Java 为 2.0.2。 |
| `3.0.x` | 项目版本 `3.0.x.20260630-SNAPSHOT`。沿用官方稳定版 Spring AI 2.1.0 与 Alibaba 2.1.0.1。MCP SDK 2.2.1、AgentScope 2.0.5、DashScope SDK 3.0.1、LangChain4j BOM 1.25.0。官方 Spring AI 3.x 发布后另行评估。 |
| 构建与兼容 | 使用 JDK 21、Maven 4 Wrapper。3.0.x 按 Spring AI 2.1 适配 Boot 4.2.0 和 Framework 7.1.0。Ddd4j Boot 父链仍为 4.0.x，升级时同时核对继承的显式版本和实际类路径。 |
| 官方孵化项目 | `org.springframework.experimental.ai:spring-ai-agent:0.8.0` 构建于 Spring AI 2.1 之上。官方计划在 2027 年 5 月随 3.0 合入，日期、包名与 API 仍可能变化。仓库尚未接入。 |

[ddd4j-ai-dependencies](ddd4j-ai-dependencies/pom.xml) 统一管理第三方依赖，
[ddd4j-ai-bom](ddd4j-ai-bom/pom.xml) 管理本仓库组件，[ddd4j-ai-parent](ddd4j-ai-parent/pom.xml) 继承前者并导入后者。
升级时对照 [运行时对齐规格第 9、10 节](docs/superpowers/specs/2026-08-16-runtime-alignment-design.md)、
[官方版本记录](https://github.com/spring-projects/spring-ai/releases) 和 [迁移说明](https://docs.spring.io/spring-ai/reference/upgrade-notes.html)。
检查实际依赖树及可执行 JAR 中的模型实现。`3.0.x` 打包后用 `scripts/verify_samples.py` 检查 Kotlin JVM、OpenTelemetry、Micrometer、Reactor Netty 各自的版本一致性，覆盖 OpenAI 兼容路由、图像请求和启用 Langfuse 的观测示例。
曾有旧 Alibaba Graph 序列化器引用旧版 ZhiPuAI 类，以及示例应用直接声明 test 范围的 `spring-ai-ollama` 导致运行时缺包的问题。

## 当前架构与执行路径

从 [ddd4j-ai-core](ddd4j-ai-core/src/main/java/io/ddd4j/ai/core) 的 `AiRequest`、`AiHandler`、`AiResponse` 理解通用契约。
具体实现位于 [ddd4j-ai-extensions](ddd4j-ai-extensions)，下文用组件后缀指代 `ddd4j-ai-extension-*`。
[示例目录](ddd4j-ai-samples/README.md) 是聚合 POM。每个基础场景独立声明所需扩展和启动入口，跨组件调用放在 `ddd4j-ai-sample-integrated`，Ollama 通用 Web 接口放在 `ddd4j-ai-sample-app`。保持示例不安装、不发布。用 `-pl :ddd4j-ai-sample-场景名 -am` 选择单个项目。示例打包后运行 `python3 scripts/verify_samples.py`，模型请求使用本地 HTTP 模拟端点。

排查装配问题时沿各组件的 `autoconfigure`、配置开关、条件 Bean 和业务端口追踪到实现，再用 [示例应用](ddd4j-ai-samples/ddd4j-ai-sample-app) 验证。

```mermaid
flowchart TD
    Chat["ChatService / AiHandler"] --> Adapter["ChatClientAdapter"]
    Adapter -->|多轮读取| History["MemoryService / WindowMemoryService"]
    Adapter --> Client["Spring AI ChatClient"]
    Client -->|多轮成功| Save["追加用户消息和回答"]
    Save --> History
    Client -->|模型异常| Failure["抛出异常，保留原会话"]
    Ingest["RagPipeline.ingest"] --> Split["按配置分块"]
    Split --> Store["VectorStoreAdapter / VectorStore"]
    Ask["RagPipeline.query / queryStream"] -->|检索| Store
    Store -->|候选文档| Rank["Reranker / PromptTemplate"]
    Rank --> Chat
    Flow["GraphFlowService"] --> Graph["Alibaba StateGraph / CompiledGraph"]
    Graph -->|LLM 节点| LLM["ChatService.chat(prompt)"]
    LLM -->|单轮调用| Client
    Graph -->|AGENT 节点| Agent["AgentService.executeAsync"]
    Agent --> Runtime["AgentScopeAgentAdapter / HarnessAgent"]
    Runtime --> Toolkit["Toolkit / SpringAiToolkitBuilder"]
    Toolkit --> Tool["ToolCallback.call"]
    Graph -->|TOOL 节点| Tool
```

- **对话与记忆**。[ChatClientAdapter](ddd4j-ai-extensions/ddd4j-ai-extension-chat/src/main/java/io/ddd4j/ai/extension/chat/service/impl/ChatClientAdapter.java) 支持单轮、多轮及流式文本。带会话 ID 的调用先读历史，成功后成对写入。保留无记忆调用和失败时历史不变的行为。
- **知识与路由**。[RagPipeline](ddd4j-ai-extensions/ddd4j-ai-extension-rag/src/main/java/io/ddd4j/ai/extension/rag/service/impl/RagPipeline.java) 组合 `TokenTextSplitter`、`VectorDbService`、重排与提示词。默认 `NoopReranker`。Router 的轮询、权重、延迟策略负责分配模型流量，基于内容的意图分类可另行评估。
- **智能体与工作流**。[AgentService](ddd4j-ai-extensions/ddd4j-ai-extension-agent/src/main/java/io/ddd4j/ai/extension/agent/service/AgentService.java) 由 AgentScope 实现。[GraphFlowService](ddd4j-ai-extensions/ddd4j-ai-extension-flow/src/main/java/io/ddd4j/ai/extension/flow/service/impl/GraphFlowService.java) 将现有 DSL 编译为 Alibaba Graph。AGENT 节点缺少服务时返回失败，避免在 Reactor 非阻塞线程调用阻塞接口。
- **Flow 的 LLM 节点**。当前 DSL 不提供会话 ID，`llmAction` 使用单轮 `chat(prompt)`。保持多轮重载对有效 ID 和记忆服务的要求。用 `GraphFlowServiceTest` 和 `ChatClientAdapterTest` 分别验证无记忆单轮调用和带历史的多轮调用。
- **文档与语音**。`document`、`ocr` 处理 Tika、PDFBox 等输入。`asr`、`tts`、`sst` 分别覆盖 WhisperCpp、Edge TTS / DashScope、Azure Speech 等路径。检查 `TextDeltaTtsBridge` 时区分可播报文本、工具参数和内部事件，验证取消及降级不会重复播报。

## Spring AI 2.1 的接入要点

### 模型、消息与 Advisor

- [ChatClient](https://docs.spring.io/spring-ai/reference/api/chatclient.html) 负责组织模型请求。文本用 `content()`，模型、用量与结束原因用 `chatResponse()`，Advisor 上下文与检索来源用 `chatClientResponse()`。当前 `ChatService` 以 `String` 和 `Flux<String>` 为主，扩展完整响应时保留已有调用方式。
- [Advisor](https://docs.spring.io/spring-ai/reference/api/advisors.html) 分同步 `CallAdvisor` 与流式 `StreamAdvisor`。较小的 order 先处理请求、后处理响应。`ToolCallingAdvisor` 每轮重新进入下游链。将一次用户交互只需执行一次的逻辑放在循环外，逐次模型调用的逻辑放在循环内，防止重复检索、记账和写记忆。
- 消息按序保留 `TextPart`、`ReasoningPart`、`ToolCallPart`、`ToolResultPart`、`MediaPart` 和 `UnknownPart`。需要回传的供应商数据应保持原样。部分工具参数只用于预览，等完整调用到达后执行。依据 `FinishReasonCategory` 区分完成、截断、工具调用、过滤和未知结果。
- [结构化输出](https://docs.spring.io/spring-ai/reference/api/structured-output.html) 用 `entity()` 映射普通 Java 类型。`validateSchema()` 可校验并纠错重试，支持的模型可启用 `useProviderStructuredOutput()`。业务层仍要校验权限、字段取值和状态转换，重试时避免重复执行有副作用的工具。

### 会话迁移

[MemoryService](ddd4j-ai-extensions/ddd4j-ai-extension-memory/src/main/java/io/ddd4j/ai/extension/memory/service/MemoryService.java) 直接继承 `ChatMemory`，
`WindowMemoryService` 使用 `MessageWindowChatMemory` 和 `ChatMemoryRepository`。
这些 API 在 2.1 已废弃，官方计划在 3.0 移除。参见 [官方迁移指南](https://spring.io/blog/2026/11/30/spring-ai-chat-memory-to-session-api/)。

- [Session API](https://docs.spring.io/spring-ai/reference/api/session.html) 用 `SessionService` 和 `SessionRepository` 保存只追加的事件日志。模型只读取当前视图。按完整轮次压缩、保留窗口或摘要，工具请求与结果成对保留。历史可经 `conversation_search` 关键词召回，语义召回仍需向量检索。
- [SessionAdvisors](https://docs.spring.io/spring-ai/reference/api/session/chat-client.html) 将 `SessionTurnAdvisor` 放在工具循环外，将 `SessionMemoryAdvisor` 放在循环内。每次明确传入经业务校验的会话 ID。官方记忆 Advisor 可在模型调用前写入用户消息，与当前成功后成对写入的时机不同。直接叠加还会重复记忆。
- 迁移候选方案是在 2.x 并行提供可选 Session 适配，每次请求只选一套写入路径。内存和 JDBC 可用官方实现，JDBC Starter 为 `spring-ai-starter-model-session-jdbc`。旧 Redis 等仓储需另查可用适配。验证历史读取、清理、跨租户隔离、并发追加、失败重试、压缩后召回和工具结果完整性。

### 检索、决策与数据范围

- [ETL](https://docs.spring.io/spring-ai/reference/api/etl-pipeline.html) 由 `DocumentReader`、`DocumentTransformer`、`DocumentWriter` 组成。评估分块重叠或预计算向量时，核对目标向量库对 `upsert`、向量查询、维度及稳定文档 ID 的支持。
- [RAG](https://docs.spring.io/spring-ai/reference/api/retrieval-augmented-generation.html) 的简单问答可用 `QuestionAnswerAdvisor`，需要改写、检索、后处理和增强时可用 `RetrievalAugmentationAdvisor`。避免与现有 Pipeline 重复检索。当前 `VectorStoreAdapter` 支持过滤，但 `RagPipeline` 传入 `null`。多租户场景应核实检索前的可见范围，测试跨库隔离、空结果、引用来源和流式一致性。
- [DecisionModel](https://docs.spring.io/spring-ai/reference/api/decision.html) 支持是非、选项和有序评分。可评估意图路由、`DecisionDocumentReranker`、`DecisionDocumentFilter` 与 `DecisionToolIndex`。按业务样本校准阈值，对拒答、低置信度和缺少概率的情况设置明确分支。模型评分不能替代业务授权。

### 工具调用与人工确认

[Spring AI 工具循环](https://docs.spring.io/spring-ai/reference/api/tools.html) 通过 `ToolCallingAdvisor` 组织请求，
由 `ToolCallingManager` 执行工具和检查确认策略。大规模工具目录可按调用者权限筛选后使用
[Tool Search](https://docs.spring.io/spring-ai/reference/api/tools/tool-search-tool.html) 按需提供工具定义。

- [人工确认](https://docs.spring.io/spring-ai/reference/api/tools/tool-call-confirmation.html) 支持 `@Tool(requiresConfirmation = true)`、工具名称和参数策略。一条模型回复中任一工具需确认时，整批暂停。应用保存可信的原始请求与回复，校验审批人，为每个调用收集允许或拒绝决定，再恢复执行。验证过期、拒绝、重复确认、重启恢复和调用次数上限。
- **现有两条直接调用路径**。[SpringAiToolkitBuilder](ddd4j-ai-extensions/ddd4j-ai-extension-agent/src/main/java/io/ddd4j/ai/extension/agent/agent/SpringAiToolkitBuilder.java) 将 Spring AI 工具注册进 AgentScope Toolkit，Flow 的 `toolAction` 按名称查找工具。两处都直接调用 `ToolCallback.call()`，不会自动经过上述管理器。涉及写操作时分别验证 ChatClient、AgentScope 和 Flow 的权限、确认、幂等及审计行为。

### AgentScope 执行和四个智能体应用（2026-12-16）

适用于 `2.0.x` 和 `3.0.x`。[Agent 组件设计](docs/superpowers/specs/2026-08-12-agent-component-design.md) 和 [运行指南](ddd4j-ai-samples/ddd4j-ai-sample-agent/README.md) 分别记录执行契约、上游来源和复验步骤。

- **会话隔离**。四个服务入口传递 `RuntimeContext`。多轮调用方提供稳定会话 ID，缺失或空白时每次执行与订阅都生成独立 UUID。`AgentTask` 保留三参数入口，四参数入口的 `userId` 只从可信身份取得。禁止从 `variables`、请求正文或工具结果推导身份。计划派发按任务 ID 隔离，汇总按计划 ID 隔离。同一模型请求只订阅一次。
- **状态边界**。默认内存状态不读写全局会话。AgentScope 2.0.x 的状态目录独立于工作区。临时任务显式使用 `InMemoryAgentStateStore`。四个本机单用户应用按应用名分开 `sessions/`、`runtime/` 和 `workspace/`。Paw 已批准的偏好属于本机用户，可跨会话读取。测试使用新临时目录，不能清理用户原有会话。
- **模型配置**。优先复用业务 `Model`，自动装配使用 `ddd4j.ai.agent` 的 `model-name`、`base-url`、`api-key` 和 `stream`。无密钥只允许回环端点。运行包必须使用支持工具调用的真实模型。`LLM_MODEL_NAME` 必填，远端密钥由环境注入，禁止在示例、日志或文档中记录凭据。端点失败明确报错。`DemoChatModel` 只允许位于测试源。
- **工具授权**。普通 `ToolCallback` 和原生 `AgentTool` 直接适配。`ddd4j.ai.agent.mcp-tools` 为空时不自动暴露 MCP。使用可选 MCP 扩展时，按固定应用身份授权完整名称，启动验证可用性和重名，调用时经 `McpToolProvider.invokeTool` 重新解析。身份变化的系统需按调用者隔离目录与执行上下文。保持下文原生 MCP 回调互斥。
- **示例项目**。`ddd4j-ai-sample-agent` 只聚合 `-chat`、`-coding`、`-data`、`-paw` 四个独立应用。共享源码随各应用编译，保留改编标记、上游快照及许可。检查最终发给模型的工具清单。默认禁止通用 Shell、通用文件工具和未经批准的写入。保留 Coding 的独立评审、人工审批和隔离测试，Data 只用本地只读查询，Paw 只按获准的资料、技能和任务执行。
- **验收层次**。单元测试验证上下文、权限、边界和错误。`python3 scripts/verify_agents.py --contract` 将 JAR 连接本机测试端点，检查真实工具执行、结果回填及会话隔离。`python3 scripts/verify_agents.py --live --confirm-fixtures` 对实际模型发起请求，确认一次性工作区中的样例写入，要求 Docker 和预先准备的 JDK 21 镜像。分别报告契约、真实推理、浏览器和仓库回归。

### 示例开发与验收（2026-12-16）

- 以[架构设计的示例增量](docs/superpowers/specs/2026-08-07-ddd4j-ai-architecture-design.md#示例工程增量设计2026-12-16)为依据。`samples` 下有 21 个直接子项目。`agent` 和 `mcp` 分别聚合四个独立应用。共 27 个可启动 JAR，`integrated` 保留七个命令并增加十个业务入口。不得依赖其他示例的制品，跨进程示例用显式配置的回环端口通信。
- 本地 `spring-ai-examples` 的 `b7740bb` 用作教学场景参考。沿用本仓库的 BOM 和测试配置。酒店数据默认使用七条自制记录，`HOTEL_DATA_PATH` 只读加载用户提供的本机文件，禁止将上游未核准数据、浏览器历史、模型权重、密钥或会话状态纳入制品。原始对话标签不能作为正确性断言。
- 工具由模型选择，身份、过滤范围、审批和执行预算由应用控制。不得执行模型生成的 SQL，编码任务先独立评审再确认，隔离容器运行固定验收。Paw 的修改、取消和持久化必须可检查，不对外发送草稿。新任务应有正常、拒绝、恢复或重放测试。
- 生产接入多租户问答时显式传入可信身份派生的 `RagQuestion`。`supported` 仅表示回答逐行命中原文。区分本机文档解析、模型 OCR、图文理解和文生图。不得隐式联网合成语音。外部向量库默认只读，写入验证限一次性隔离环境。
- 先用 JDK 21 和 Maven Wrapper 打包，显式传 `-DskipTests=false`。`python3 scripts/verify_samples.py` 验证入口、依赖和本机契约。真实验收见[示例目录](ddd4j-ai-samples/README.md#真实模型和基础设施验收)。分别记录模型、工具证据、真实存储、页面行为和外部服务覆盖。容器测试、上游本机数据可用时分别启用 `AGENT_DOCKER_TESTS=true` 与 `HOTEL_DATA_PATH`。样例不纳入安装和发布。
- 业务指标只用固定标签。默认关闭 Langfuse 导出，外部接收地址与凭据同时配置才开启。日志、指标和追踪中禁止写入密钥，勿把问题原文、图片、模型回答、工具参数、用户标识或会话标识用作追踪属性。不要将契约端点回包描述为供应商实测。

### MCP 工具与 AgentScope 的运行时互斥（2026-12-16）

[Spring AI MCP](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-overview.html) 支持客户端消费工具和服务端暴露工具、资源、提示词。
2.1 可同时使用 Legacy 与 2026-07-28 Modern 协议。Modern 无初始化握手和协议会话，支持按请求、共享及自定义客户端作用域。
调用者身份或可见工具不同的场景，避免复用其他调用者的工具目录。协议作用域与业务对话 Session 分开管理。

以下规则适用于 `2.0.x` 和 `3.0.x`。完整决策和验证矩阵见 [MCP 组件设计](docs/superpowers/specs/2026-08-12-mcp-component-design.md)。

- **依赖边界**。AgentScope 2.0.5 需要 victools 4.38.0 的 Jackson 2 签名，Spring AI 2.1.0 原生 MCP 回调需要 victools 5 的 Jackson 3 签名。共享 BOM 在仅使用 MCP 时仍可能选中 4.38.0。不要全局覆盖 victools 版本或仅以 AgentScope Bean 是否创建判断兼容性。
- **装配边界**。[McpToolCallbackImportFilter](ddd4j-ai-extensions/ddd4j-ai-extension-mcp/src/main/java/io/ddd4j/ai/extension/mcp/autoconfigure/McpToolCallbackImportFilter.java) 由 `META-INF/spring.factories` 注册。检测到 AgentScope 的 Schema 工具类或原生回调缺少所需的 victools 接口时，只排除 Spring AI 的 `McpToolCallbackAutoConfiguration`。保留客户端、业务 `ToolCallback`、自定义 `ToolCallbackProvider`、AgentScope 和 Flow。直接导入配置类或手工创建原生回调会绕过 Boot 导入过滤。
- **开关独立**。`spring.ai.mcp.client.enabled=false` 关闭客户端和两条自动装配路径。`spring.ai.mcp.client.toolcallback.enabled=false` 只关原生回调，设为 true 也不能绕过兼容性检查。`ddd4j.ai.mcp.enabled=false` 只关 Ddd4j 默认端口。需要彻底停用工具的应用应检查自己的 Bean 和客户端配置。
- **调用与权限**。[McpAutoConfiguration](ddd4j-ai-extensions/ddd4j-ai-extension-mcp/src/main/java/io/ddd4j/ai/extension/mcp/autoconfigure/McpAutoConfiguration.java) 可接收 Starter 的类型化列表与独立客户端 Bean。仅配置 Legacy 过滤器时，Modern 连接须另配 `McpModernToolFilter`，缺失即启动失败。[SpringAiMcpToolProvider](ddd4j-ai-extensions/ddd4j-ai-extension-mcp/src/main/java/io/ddd4j/ai/extension/mcp/service/impl/SpringAiMcpToolProvider.java) 使用 SDK 的输入 Schema，执行前重新解析调用者和工具可见性。同步端口需在允许阻塞的线程上使用。
- **回归入口**。使用 `@EnableAutoConfiguration` 验证真实的导入流程。分开验证 `McpAutoConfigurationTest` 的开关、`McpToolRoundTripTest` 的同步和异步 SDK 往返，以及 `AgentMcpCoexistenceTest` 的组合装配。变更依赖时另测独立的 victools 5 类路径，实际发现和调用原生工具。

## Spring AI Agent 孵化方案与现有运行时

以下内容用于比较运行时和评估未来迁移。参考 [0.8.0 设计说明](https://github.com/spring-projects-experimental/spring-ai-agent/blob/v0.8.0/DESIGN.md)、
[ModelGraphAgent 解析](https://spring.io/blog/2026/12/09/spring-ai-modelgraphagent/) 及 [官方 Agent 开发版文档](https://docs.spring.io/spring-ai/reference/2.1-SNAPSHOT/agents/index.html)。
开发版示例需对照实际发布的制品与 API。

### 选用执行方式

| 需求 | 对应机制 |
| --- | --- |
| 模型决定下一步调用哪个工具 | 正式版 `ChatClient` 配合 Advisor、工具循环和 Session。链式、并行、路由、编排者与执行者、评估优化见 [工作流示例](https://docs.spring.io/spring-ai/reference/api/effective-agents.html)。 |
| 让既有 ChatClient 参与类型安全的智能体组合 | 实验版 `ChatClientAgent` 将其包装为 `Agent<I, O>`。模型自主委派时也可将子智能体作为工具。 |
| 需要明确的模型调用、工具执行、条件分支、校验或人工停顿 | 实验版 `ModelGraphAgent` 使用类型化节点和边，可组合 `ToolCallLoop` 与确定性业务步骤。 |
| 由代码决定多个子智能体的顺序、并行和汇总 | 实验版 `GraphAgent` 编排子智能体，编排器自身无需绑定模型。为并行分支明确完成条件、超时及取消行为。 |

### 运行、流式消费与上下文

- 0.8.0 的核心、会话和断点分别由 `spring-ai-agent`、`spring-ai-agent-session`、`spring-ai-agent-checkpoint` 提供。实验运行时在 JDK 支持时使用虚拟线程，在 Java 17 下回退到平台线程。上游计划在 3.0 解除对 Reactor 的强制依赖。既有 `Flux`、`Mono` 接口的兼容性仍需独立验证。
- `Agent<I, O>.result(input)` 同步得到 `AgentRunResult`，含运行 ID、输出、消息和用量。`run(input)` 启动执行并返回 `AgentRun`。同一次运行只选择 `events()`、`messages()`、`output()` 或 `result()` 中一种消费方式。需要过程和结果时消费事件流，从完成事件获取结果。
- [Stream Source](https://spring.io/blog/2026/12/01/stream-source-announcement/) 提供带背压的命令式流。读取可能阻塞，取消需要协作，关闭或等待其他并行分支退出可能超过配置的超时。显式传递租户、身份和跟踪上下文，避免依赖跨线程自动继承。向 Reactor 适配时测试取消、错误和资源释放。输出增量可能早于最终校验到达，敏感内容需在对外展示或播报前检查。
- 子智能体的 `DELEGATED` 继承历史并将委派请求和最终回复带回父会话，`FORKED` 复制历史且不回写，`ISOLATED` 从独立消息历史开始。并行分支默认使用 `FORKED`。消息隔离不保证运行属性隔离，子智能体的模型、工具、指令与授权范围需单独核对。
- `Feature` 可通过同步钩子、拦截器及异步监听器扩展生命周期。区分参与执行决策的校验与事后观测。验证父子智能体继承关系、重复监听和事件顺序。

### 区分会话、断点和任务派发

| 状态 | 标识与恢复行为 |
| --- | --- |
| 会话历史 | `sessionId` 关联多轮对话。实验版 `SessionFeature` 连接 Spring AI Session。相同会话的新任务通常分配新的 `runId`。 |
| 运行断点 | `Checkpoint` 保存已完成节点或工具轮次之后的执行进度。崩溃重试使用原运行标识和输入，人工中断通过恢复 API 传入决定。中断节点或整个并行节点可能重跑，首个断点前也可能失败。外部写操作需独立保证幂等。 |
| 业务任务派发 | 当前 `AgentPlanOrchestrator` 依赖 `HarnessAgent`，`AgentDispatchTaskRepository` 与 `agent-store-jdbc` 保存派发任务。不能由派发表的存在推断图节点支持断点恢复。 |

**适配边界**。现有 `AgentAutoConfiguration` 在有 `HarnessAgent` 且缺少 `AgentService` 时提供默认实现。
`execute`、`executeAsync`、`stream` 和 `streamEvents` 各有调用方，后者直接暴露 AgentScope 的 `AgentEvent`，未支持时明确抛出异常。
若试验第二种运行时，优先隔离可选适配器，保留已有 AgentScope 默认行为、Flow DSL、事件和 TTS 契约。
MCP 连接工具与资源，A2A 连接对等智能体，ACP 对接编码智能体。分别核对官方、孵化和社区制品的版本与维护方。

## 变更验证与演进顺序

1. 涉及版本或工具接入时，先核对 Boot 兼容范围、MCP 真实装配及三条工具执行路径。涉及 3.x 准备时，先验证 Session 迁移和旧接口兼容，再评估实验运行时。决策路由、工具搜索、预计算向量及新的独立组件按实际用例选择。
2. 使用 JDK 21 和 `./mvnw`，运行测试显式传入 `-DskipTests=false`。按改动选择组件契约测试与集成测试，分组参考 [验证工作流](.github/workflows/verify.yml)。其中真实 Ollama 任务允许失败，需要查看该任务的实际结果。分别记录构建、Javadoc、跳过用例、容器服务、真实模型和远端 CI 的结果。
3. [SpringAiOllamaContractTest](ddd4j-ai-samples/ddd4j-ai-sample-app/src/test/java/io/ddd4j/ai/sample/SpringAiOllamaContractTest.java) 使用本地 HTTP 模拟端点，覆盖失败后历史不变和检索内容进入模型请求。真实推理另验聊天、多轮、流式、批量嵌入和 RAG。MCP、语音与其他外部服务分别验证。
4. [可观测性](https://docs.spring.io/spring-ai/reference/observability/index.html) 关注延迟、首个 Token、用量、停止原因、工具次数与失败。默认保持提示词、回答、工具参数和结果的内容采集关闭。[评估](https://docs.spring.io/spring-ai/reference/api/testing.html) 可用 `RelevancyEvaluator` 和 `FactCheckingEvaluator` 检查相关性与资料依据。授权、幂等、隔离和业务状态仍用确定性断言覆盖。

在仓库根目录可运行以下对话与 RAG 契约测试，无需下载模型。

```sh
./mvnw -DskipTests=false -pl :ddd4j-ai-sample-app -am \
  -Dtest=SpringAiOllamaContractTest -Dsurefire.failIfNoSpecifiedTests=false test
```
