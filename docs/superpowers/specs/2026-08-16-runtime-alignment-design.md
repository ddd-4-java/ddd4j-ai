# ddd4j-ai 运行时版本线对齐设计（boot 4.x / FW 7 / Spring AI 2.0 完整启用）

- 日期：2026-08-16
- 作者：ddd4j
- 状态：已确认（当日实施）
- 范围：`ddd4j-ai` 父链版本对齐 + Spring Framework 7 覆盖策略 + Spring AI 2.0 真实模型链路启用
- 关联文档：`2026-08-07-ddd4j-ai-architecture-design.md` §9.4（兼容性约束来源）

---

## 1. 背景

v1.x-A/B 实施中发现：Spring AI 2.0 的模型客户端（`OllamaApi` 等）运行时依赖 Spring Framework 7
新增的 `org.springframework.core.retry` 包；ddd4j-ai 当时父链为
`ddd4j-parent:2.0.x` + `ddd4j-boot-dependencies:3.4.x`（Boot 3.5 / FW 6.2），不含该包，
导致 Ollama 真实模型集成测试只能按 classpath 探测跳过。

项目版本线对应关系（用户提供，2026-08-16）：

| ddd4j-boot 版本线 | release         | 对应 ddd4j 线 | Spring 生态                             |
|-------------------|-----------------|---------------|-----------------------------------------|
| 3.4.x / 3.5.x     | 3.4.13 / 3.5.16 | feature/2.0.x | Boot 3.5 / FW 6.2（当前 ddd4j-ai 所在） |
| 4.0.x             | 4.0.7           | feature/3.0.x | Boot 4.0.5（starter-parent）            |
| 4.1.x             | 4.1.0           | feature/3.0.x | （本地分支暂缺）                        |

## 2. 关键事实（探查核实）

1. **boot 4.0.x 分支**（本地 `ddd4j-boot` 仓库，revision `4.0.x.20251215-SNAPSHOT`）：
   根 pom 继承 `spring-boot-starter-parent:4.0.5`，`spring-framework.version=7.0.8`； **但 `ddd4j-boot-dependencies`
   模块存在显式约束注释「Spring Framework 锁定 6.x，不得升级至 7.x」
   并管理 `spring-framework.version=6.2.19`**。
2. 私仓中 `4.0.x.20251215-SNAPSHOT` 的 SNAPSHOT 文件已被清理（metadata 在、构件 404），
   无法直接远程解析——需本地构建安装。
3. `ddd4j` 仓库 `feature/3.0.x` 分支本地已检出，revision `3.0.x.20260630-SNAPSHOT`（与 boot 3.4.x 同日期线）。

## 3. 结论：仅对齐 boot 4.0.x 不足以启用 Spring AI 2.0

boot 4.0.x 的 dependencies 模块把 FW 压回 6.2.19。因此本设计采用 **两级动作**：

- **A. 版本线对齐**：ddd4j-ai 父链升级至 `ddd4j-parent:3.0.x` + `ddd4j-boot-dependencies:4.0.x`
  （跟上 Boot 4 生态与 ddd4j 3.0.x 契约）。
- **B. FW7 定向覆盖**：在 `ddd4j-ai-dependencies` 的 `dependencyManagement` 中， **在 ddd4j-boot-dependencies 之前**
  import `spring-framework-bom:7.0.8`
  （Maven 规则：同 pom 内先 import 的 BOM 条目优先），使 spring-core/context/beans/web 等全套对齐 FW 7.0.8，
  满足 Spring AI 2.0 运行时要求。

## 4. 取舍与风险

| 风险                                                   | 评估                                                                                                    | 对策                                                                     |
|--------------------------------------------------------|---------------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------|
| 覆盖 boot 4.0.x 的 FW 锁定（违规"不得升级至 7.x"注释） | ddd4j-ai 拥有独立 dependencies 治理域，覆盖是本模块设计初衷；但与 boot 线全局策略冲突                   | 在本 spec 与架构 spec §9.4 显式记录；待 boot 4.1.x 线放开 FW7 后回收覆盖 |
| FW 7 + Boot 4 生态其余第三方（springdoc 2.7 等）兼容   | ddd4j-ai 仅用 spring-core/context/beans/jdbc + boot autoconfigure/test，面窄                            | 全量 94 测试 + 容器 IT 作为回归安全网                                    |
| 本地构建 boot 4.0.x / ddd4j 3.0.x 引入未发布 SNAPSHOT  | 版本号与私仓 metadata 一致（4.0.x.20251215-SNAPSHOT / 3.0.x.20260630-SNAPSHOT），后续私仓恢复可无缝替换 | 本地 install 供当前开发；发布前可重推私仓                                |
| Boot 3.5 → 4.0 的 API 变化                             | sst 的 `@ConfigurationProperties` 绑定、测试栈（JUnit/Mockito 由 ddd4j-dependencies 管理）可能版本跳动  | 逐模块修复，测试验证                                                     |

## 5. 验证标准

1. 全项目 `mvn test` 全绿（含 sst 38 个存量测试不回归）。
2. Ollama 集成测试的 classpath 探测跳过 **解除后真实执行**：
   qwen2.5:0.5b 对话链路、all-minilm 嵌入链路、RAG 联合冒烟全绿。
3. 架构 spec §9.4 由"已知约束"改写为"已解决（方案与生效版本记录）"。

## 6. 实施结果（2026-08-16 当日完成，最终形态：源头治理）

实施中发现比 §3 预估更深的一层：FW 6.2 的真实来源不是 boot-deps 的死属性
（该属性无使用点，boot 根 pom 本身已 import FW7 BOM），而是 **`ddd4j-dependencies`
import 的 `micronaut-platform:4.10.17`**（Boot 3.5/FW 6.2 系，其管理条目含
spring-* 6.2.16），且按 Maven 规则"本 pom 的 import 优先于 parent 继承"压过了
ddd4j 根 pom 的 FW7 BOM。最终落点：

| 仓库       | 分支          | 变更                                                                                                                                                            |
|------------|---------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------|
| ddd4j      | feature/3.0.x | 根 pom `spring-framework.version` 6.2.19→7.0.8；`ddd4j-dependencies` 在 micronaut-platform 等 BOM **之前** import `spring-framework-bom`（防御 6.2.x 管理压制） |
| ddd4j-boot | 4.0.x         | dependencies 模块的 FW 死属性同步 6.2.19→7.0.8（消除误导），注释更新                                                                                            |
| ddd4j-ai   | master        | **回收** §3-B 的下游覆盖（spring-framework-bom 前置 import 与 webflux/messaging 直接声明全部删除），FW7 完全由上游提供                                          |

验证：103 测试全绿（含 Ollama 真模型 9 例：chat 4 + embedding 3 + RAG 联合冒烟 2），
spring-* 全套解析为 7.0.8。

注意事项：

- ddd4j feature/3.0.x 为 Maven 4 项目（pom `modelVersion 4.1.0`），本机 Maven 3.9 构建其 BOM 时
  需将 modelVersion 降级为 4.0.0 后 install-file（本地仓库中的治理 POM 已按此处理）。
- `micronaut-platform` 等管理 FW 6.2.x 的 BOM 与 FW7 的并存问题在 ddd4j-dependencies 层永久防御
  （前置 import）；后续升级 micronaut 5.x（Boot 4 系）后可评估移除。
- ddd4j 代码模块（ddd4j-core 等）自身的 FW7 编译适配不在本次范围（ddd4j-ai 仅依赖治理 POM）。

## 8. Maven 4 原生化（2026-08-17，版本跟进至 boot 20260630）

版本跟进（20251215→20260630）过程中连环暴露并根治两类问题：

**① 私仓毒制品事件**：此前以 `4.0.x.20260630-SNAPSHOT` 发布的 ddd4j-boot 治理 POM 实为 4.1.x 分支内容
（构建时 worktree 已切到 4.1.x，starter-parent 4.1.0）。Spring Boot **4.1.0** 的 spring-boot-dependencies
import 了 **错误坐标** `org.apache.artemis:artemis-bom`（正确坐标为 `org.apache.activemq:artemis-bom`，
后者各镜像均可用）——这就是长期 401 死锁的真相。已从真实 4.0.x 分支（starter-parent 4.0.7）重新发布覆盖。

**② ddd4j-ai 转为 Maven 4 原生项目**（与 ddd4j 上游 feature/3.0.x 一致）：

- 全部 22 个 pom：`modelVersion 4.1.0` + namespace 升级；根/聚合 pom `<modules>`→`<subprojects>`、`<module>`→
  `<subproject>`。
- **删除 flatten 插件**：Maven 4 consumer POM 机制原生解析 `${revision}`（install/deploy 产出的
  consumer POM 中 parent/version 均为已解析值）；BOM dependencyManagement 中的 `${revision}` 为
  CI-friendly 语义（消费端自动解析为 BOM 自身版本），与 ddd4j 上游 bom 行为一致。
- 构建须知： **本项目需用 Maven 4 构建**（项目 `.mvn/wrapper` 已配置 4.0.0-rc-6，`./mvnw` 即可；
  原生 modelVersion 4.1.0/subprojects Maven 3.9 无法解析）；`-Denforcer.skip=true` 仍需（enforcer 3.6.3
  与 Maven 4-rc6 兼容问题）。 **外部消费者不受影响**——consumer POM 为 model 4.0.0，Maven 3.9 实测
  （继承 ddd4j-ai-parent + 引组件，编译通过）。
- 版本落点：ddd4j-boot-dependencies `4.0.x.20260630-SNAPSHOT`；ddd4j-ai-dependencies 内 Boot 基线
  pins 4.0.5→4.0.7（前置 import spring-boot-dependencies + 直接条目，对抗 micronaut-platform 的 3.5.x 管理）。
- 验证：Maven 4 全量 105 测试全绿（含 Ollama 真模型链路）；deploy 私仓后 Maven 3.9 外部消费者编译通过。

## 7. 脚手架化补齐记录（2026-08-16 续）

为达到「可作为 Spring AI 项目脚手架」状态追加的修复（全部经 ddd4j-ai-sample-app 端到端验证）：

| 问题                                                                           | 根因                                                                                                                                                             | 修复                                                                                                                                     |
|--------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------------------------------|
| Boot 3.5.10 混入 Boot 4.0.5 类路径（`WebApplicationType.deduce` NoSuchMethod） | 上游某 BOM 对 `spring-boot`/`spring-boot-starter` 存在 3.5.10 显式管理条目（优先于 BOM import，来源待 ddd4j 批次深挖）；且 Boot 4 已无 `spring-boot-starter-web` | `ddd4j-ai-dependencies` 前置 import `spring-boot-dependencies:4.0.5` + 直接声明对齐两个 artifact；demo 改用 `spring-boot-starter-webmvc` |
| demo 引依赖后组件 bean 未装配                                                  | `@ConditionalOnBean(ChatClient.Builder/EmbeddingModel/VectorStore)` 在提供方自动配置**之前**评估恒 false                                                         | 四个组件 AutoConfiguration 补 `@AutoConfiguration(after/afterName=...)`（字符串引用不引入编译依赖）                                      |
| deploy 产物 parent 为字面 `${revision}`（外部消费者无法解析）                  | 根 pom 的 flatten-maven-plugin 未绑定 execution，flatten goal 从未执行                                                                                           | 根 pom 显式绑定 flatten/clean executions；重新 install+deploy 后外部视角（清缓存拉私仓）单模块构建验证通过                               |

发布记录：六个治理 POM（ddd4j×4 + ddd4j-boot×2）经 deploy-file 发布至私仓 snapshot（consumer 兼容版，
modelVersion 4.0.0）；ddd4j-ai 全模块经 `mvn deploy` 重新发布（flatten 修复后）。最终全量 105 测试全绿
（core 19 + memory 14 + chat 17 + embedding 13 + vectordb 12 + rag 9 + sst 19 + sample-app 2）。

## 9. Spring AI 2.1 运行时对齐（2026-12-15）

`feature/2.0.x` 保持 Ddd4j AI 的 2.0.x 坐标与业务端口。以
[Spring AI 2.1.0](https://github.com/spring-projects/spring-ai/releases/tag/v2.1.0)
的 BOM 为准，检查 Chat、Memory、Embedding、VectorStore、RAG、MCP 与示例应用的实际类路径。
Alibaba Graph 按兼容性选版，保留现有 Ddd4j 父链、Spring Boot 4.0.7、AgentScope 和语音 SDK 版本。

- Maven 4、JDK 21 下检查全部模块的依赖树，Spring AI 构件及 retry 统一为 2.1.0。
  MCP SDK 与 Spring AI MCP 的编译基线一致，避免旧 BOM 覆盖新客户端。
- 保持现有组件开关和公开接口。示例应用应能通过 Ollama starter 完成对话和向量装配，
  多轮问答写回同一会话，检索到的文档进入模型请求。模型调用失败时不得写入虚假回答。
- 执行仓库的禁用 record 检查、全量测试及 Javadoc 验证。区分本地协议测试、
  容器集成与真实模型推理，分别记录失败或跳过的原因。

### 运行路径和兼容边界

`ddd4j-ai-bom` 管理本项目的组件坐标，`ddd4j-ai-dependencies` 管理第三方依赖。
`ddd4j-ai-parent` 继承后者并导入前者。示例应用通过 `spring-ai-starter-model-ollama`
引入模型，不能再把 `spring-ai-ollama` 直接声明成测试依赖，否则可执行 JAR 会缺少模型实现。

```mermaid
flowchart LR
    Chat["/chat、/chat/session"] --> Adapter[ChatClientAdapter]
    Adapter -->|读取历史| Memory[WindowMemoryService]
    Adapter --> Client[Spring AI ChatClient]
    Client -->|成功| Reply[返回回答]
    Reply -->|多轮会话| Memory
    Client -->|失败| Error[向调用方抛出异常，保留原会话]
    RAG["/rag/ingest、/rag/ask"] --> Pipeline[RagPipeline]
    Pipeline --> Store[VectorStoreAdapter]
    Store --> Model[Spring AI VectorStore 与 EmbeddingModel]
    Pipeline -->|查询时重排并构造提示词| Adapter
    Flow[GraphFlowService] --> Graph[Alibaba StateGraph]
    Graph -->|工具节点调用| Tools[Spring AI ToolCallback]
    Graph -->|智能体节点| Agent[AgentScopeAgentAdapter]
    Bridge[SpringAiToolkitBuilder] -->|包装回调| Tools
    Bridge -->|注册| Toolkit[AgentScope Toolkit]
```

- 保留 `MemoryService extends ChatMemory` 及已有 JDBC、Redis 仓储契约。
  [Spring AI 的迁移说明](https://docs.spring.io/spring-ai/reference/api/chat-memory.html)
  明确将在 3.0.0 移除 Chat Memory。迁移到 Session API 需要单独验证历史数据和窗口语义。
- Alibaba Graph 2.0.0-M1.1 的序列化器引用旧版 ZhiPuAI 类。使用按 Spring AI 2.1.0
  编译的 Graph 2.1.0.1，避免类路径混入 2.0.0-M1。MCP SDK 对齐 2.2.0。
- 运行 `./mvnw -DskipTests=false -pl :ddd4j-ai-sample-app -am -Dtest=SpringAiOllamaContractTest -Dsurefire.failIfNoSpecifiedTests=false test`
  可在无需下载模型时复核 HTTP 请求、会话失败路径和检索结果传递。

## 10. 3.0.x 维护线（2026-12-16）

从已验证的 `2.0.x` 快进，保留全部业务端口、组件、示例、测试和文档。使用独立的
`3.0.x.20260630-SNAPSHOT` 坐标，避免覆盖 2.0.x 的本地制品。分支号和 Spring AI 主版本独立。

- 以 Maven Central 正式发布的制品为准。Spring AI BOM、模型、RAG、向量库、MCP 集成与 Retry 统一为 2.1.0，
  Spring AI Alibaba BOM、Extensions 和 Graph 统一为 2.1.0.1。保留独立发布的社区与 NL2SQL 坐标。
- Spring AI 2.1.0 的模型自动装配直接依赖 Boot 4.2.0，AI 工程统一 Boot BOM、插件与启动器，并核实 Framework 7.1.0。
- MCP Java SDK、AgentScope、DashScope SDK 和 LangChain4j BOM 分别校验稳定版本。不得引入预发布版，
  不更改 Ddd4j 父链、跨进程回调互斥、会话隔离或测试门禁。
- 扫描可执行 JAR，要求 Kotlin JVM 标准库和反射、OpenTelemetry 稳定版 API 和 SDK 及导出器、Micrometer 指标组件、
  Reactor Netty 核心和 HTTP 分别同版。以本地端点验证 OpenAI 兼容路由和图像请求，并用 `prometheus,langfuse`
  联合配置验证 OTLP 上报。默认配置仍应禁止上报。
- 核对 Maven 实际解析、可执行 JAR、MCP 两条调用路径、四个智能体、Flow 和实时语音测试。
  核验两个远端的提交以及 `2.0.x` 是 `3.0.x` 的祖先。
