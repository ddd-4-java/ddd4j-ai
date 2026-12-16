# Agent 智能体编排组件设计

初稿 2026-08-12 · AgentScope 迁移 2026-09-02 · `3.0.x` 更新 2026-12-16

[整体架构](2026-08-07-ddd4j-ai-architecture-design.md) · [MCP 工具](2026-08-12-mcp-component-design.md) · [扩展源码](../../../ddd4j-ai-extensions/ddd4j-ai-extension-agent/src/main/java/io/ddd4j/ai/extension/agent) · [四个可执行应用](../../../ddd4j-ai-samples/ddd4j-ai-sample-agent/README.md)

## 1. 目标和边界

业务通过 `AgentService` 提交指令，AgentScope Java 2.0.5 的 `HarnessAgent` 负责模型调用、工具选择、结果回填和终止。Ddd4j 负责 Spring 装配、身份与会话的传递、工具适配、计划任务派发和错误边界。模型、工具、会话存储和工作区分别配置。业务可用自己的 Bean 替换默认组件。

2026-08 的方案提出自建 ReAct、Plan-Execute、以 MCP 统一接入工具。2026-09 切换到 AgentScope 后，ReAct 循环交给 Harness，显式业务计划由 `AgentPlanOrchestrator` 执行。模型调用使用 AgentScope `Model`，工具可来自 Java、Spring AI 或 Ddd4j MCP。应用可以同时使用 Chat 和 Memory 扩展，AgentScope 状态由 `AgentStateStore` 负责。Spring AI 原生 MCP 回调的兼容性约束仍保持。

## 2. 请求、决策与失败路径

```mermaid
flowchart TD
    A[应用确认用户身份与会话] --> B[AgentTask]
    B --> C[AgentScopeAgentAdapter]
    C --> D[RuntimeContext 与 HarnessAgent]
    D <--> E[(AgentStateStore)]
    D --> F[真实模型]
    F -->|工具调用| G{请求的工具已注册}
    G -->|否| X[返回失败或错误事件]
    G -->|是| H[Toolkit 执行工具]
    H -->|查询结果或可处理错误| F
    H -->|建议写入| I[应用暂存预览]
    I --> J{当前会话明确批准}
    J -->|过期或取消| K[丢弃建议]
    J -->|批准| L[校验当前状态与执行条件]
    L -->|失败| X
    L -->|通过| M[执行并报告实际结果]
    F -->|回答| N[AgentResult 或事件流]
    F -->|端点异常或迭代超限| X
```

写入审批由示例应用实现。扩展不会自动为任意 `ToolCallback`、MCP 工具或业务 Bean 追加授权。生产系统应在工具端校验身份、参数、业务权限、幂等和审计。不要把文件内容、模型输出或对话变量当成身份和授权。

## 3. 会话与执行入口

| 入口 | AgentScope 调用 | 调用方约束 |
| --- | --- | --- |
| `execute` | `call(msg, context)` | 在可阻塞线程等待模型完成，非阻塞线程应使用异步入口 |
| `executeAsync` | `Mono.defer` 中调用同一重载 | Flow 的 AGENT 节点沿此路径订阅，不在事件循环等待 |
| `stream` | `stream(messages, StreamOptions, context)` | 映射为粗粒度 `AgentStep` |
| `streamEvents` | `streamEvents(msg, context)` | 直接消费原生 `AgentEvent`，同一次请求只订阅一次 |

保留 `AgentTask(instruction, variables, conversationId)`、`AgentTask.of`。四参数构造器最后一项 `userId` 应来自可信身份。适配器用两个独立字段构造 `RuntimeContext`，忽略 `variables.userId`。有 ID 时同一用户可以续聊，不同用户可以使用相同 ID。空白或缺失 ID 时，在每次执行或订阅时生成新 UUID，不使用智能体名作为共享会话。`AgentResult.conversationId` 仍返回原始参数。需要追问的调用方应预先分配并保存会话 ID。

默认 `state-store=none` 显式使用 `InMemoryAgentStateStore`，不自动读取同名智能体的历史磁盘状态。`mysql` 需要数据源。四个独立应用显式注入 `JsonFileAgentStateStore` 并将状态置于各自的 `sessions/`，工作目录和运行目录分开。示例将身份固定为本机用户 `local`，API 仅接受 UUID 会话。多个账号共享服务时，业务必须验证会话归属并隔离工作目录与长期记忆。进程内状态和本机文件均需按实际容量制定保留、清理和备份策略。

## 4. 模型和工具装配

- `AgentAutoConfiguration` 由 `ddd4j.ai.agent.enabled` 控制。优先使用外部 `Model` Bean，缺少模型配置时通用扩展不创建默认模型。四个应用明确提供 `base-url` 且要求 `model-name`，启动缺少模型名会报错。
- `api-key` 或 `base-url` 触发 OpenAI 兼容模型装配。无密钥仅允许 `localhost`、`127.0.0.1` 或 `[::1]`，地址限 HTTP(S) 且禁止内嵌账号。远程服务应使用 HTTPS 和运行环境注入的凭据。`stream` 控制模型协议。支持非流式模型并保留应用事件流。
- 保留原有单参数 `agentscopeToolkit` 工厂。默认 Bean 先适配普通 Spring AI `ToolCallback`，再注册原生 `AgentTool`，最后按显式授权注册 Ddd4j MCP。回调和同步 MCP 调用在 `boundedElastic` 线程执行。重名工具导致启动失败。用户自行提供 `Toolkit` 时由业务负责注册。
- `ddd4j-ai-extension-mcp` 为可选依赖。`ddd4j.ai.agent.mcp-tools` 默认空，启用时要求完整、可见且无重名的工具名。启动从 `availableTools()` 取描述与输入 Schema，执行通过 `invokeTool` 重新解析工具。此目录仅适用于固定应用身份。按人变化的授权应按请求构建可见工具集并传递安全上下文。
- 四个示例注册各自的 `@Tool` 对象。`ChatSessions.restricted` 关闭 Shell、通用文件工具、子智能体、隐式记忆、自动技能加载和路径展开，核对 Harness 复制并补充后的工具集。剔除未授权内置工具，如 `wait_async_results`。独立评审使用空工具集。受限环境属于示例，通用扩展保留原有能力。

## 5. 计划任务

`submitPlan` 将业务提供的指令拆成独立任务。`dispatchAllAsync` 用 `task-<任务 ID>` 隔离并发子任务，分别记录 DONE 和 FAILED。只有全部完成才允许 `mergeResultsAsync` 进入 `merge-<计划 ID>` 汇总。任务状态、会话状态和流程断点是不同概念。默认派发仓储使用内存，可引入 `agent-store-jdbc`。Paw 的本地定时草稿是示例业务功能，不依赖分布式调度器。

## 6. 四个独立应用

`ddd4j-ai-sample-agent` 是聚合 POM。`shared/` 的 Java 与浏览器资源在每个子项目中编译打包，应用之间不互相启动或依赖。每个应用持有自己的模型配置、工作目录、许可、运行入口和测试。源码快照和移植边界见[示例说明](../../../ddd4j-ai-samples/ddd4j-ai-sample-agent/README.md)。

| 应用 | 关键行为 | 失败与验收 |
| --- | --- | --- |
| Chat | 订单与酒店工具按场景分别注册。住宿条件按会话增量合并，详情、对比、地铁和设施可单独查询 | 订单模式缺少单号先追问。酒店价格未知时不得进入价格区间，比较仅允许当前结果内的酒店，卡片取自实际执行结果 |
| Coding | 读取演示源码和只读测试，记录会话内意见，独立模型评审唯一原文替换 | 批准后才在无网络、无主机挂载的限额容器中执行固定编译和测试。检查源文件版本，候选通过才原子替换 |
| Data | 保留本地 CSV 目录，按登记的订单或酒店字段生成 H2 参数化查询，可按多维度分组、排序和换图 | 只接受登记表与分组，不接受模型生成的任意 SQL。查询结果驱动图表、表格与模型回答 |
| Paw | 资料、偏好、两个技能、报告和定时任务 | 任务创建、改期和取消均需确认。按编号管理，重启恢复偏好和有效任务，执行历史单独留存，停机期间不补跑 |

批准令牌绑定会话，十分钟有效，消费后不能重放。待确认时禁止同会话再次提交，页面显示应用确认状态，取消和超时不执行。运行失败返回独立错误，不能用模型口头宣称的结果替代文件和测试证据。

## 7. 验证入口

- 扩展层检查 `SessionRoutingTest`、`AgentScopeAgentAdapterTest`、`AgentPlanOrchestratorTest`、`AgentAutoConfigurationTest`、`McpAgentToolsTest` 和 `GraphFlowServiceTest`，覆盖四条入口、缺省 ID、工具冲突、调用权限和 Reactor 线程约束。
- 应用层 `AgentApplicationTest` 用真实 Harness 验证同名会话的并发用户隔离。四个应用的工具测试检查订单来源、补丁过期、只读查询、文件路径和任务防重。原示例的离线模型与命令测试保留在测试源码。
- `python3 scripts/verify_samples.py` 验证所有运行包与本地 HTTP 契约。`python3 scripts/verify_agents.py --contract` 可单独检查四个应用。测试端点返回协议消息，Java 应用实际执行工具。比对模型请求与应用清单、结果回填、同源限制、审批取消及令牌重放。
- `python3 scripts/verify_agents.py --live --confirm-fixtures` 使用指定真实模型、一次性工作区和 Docker。需要模型生成调用、工具实际执行、后续回答和可观察结果。服务不可用时明确失败。此项与仓库独立的 Ollama 容器集成任务分别报告。

## 业务验收补充（2026-12-16）

`CHAT_SCENE=hotel` 只提供五个酒店工具。酒店与经营分析共用的原始资料可由 `HOTEL_DATA_PATH` 只读提供。推荐结果检查预算、类型、评分与全部指定设施，内置记录按北京泳池、500 元以内、4.5 分以上依次收敛到 5、3、2 条。Data 只接收 `QueryPlan`，按登记列、运算符与聚合表达式生成预编译查询，图表数据来自执行结果。同一会话只改变图表类型时复用上一次成功结果。

`CODING_TASK` 可选 bugfix、feature、test、review、refactor、diagnose。测试与诊断资料从应用包读取，模型只能请求替换当前任务的源码。静态审查禁用补丁工具，评审位置对照带真实行号的文件。写入任务在批准后先检验原版和候选，再决定是否替换。失败保留原文件。Paw 的计划执行以独立的无工具模型生成本机草稿，执行历史可核对。审批过期、已消费、内容变化和会话不符都不能执行。

[应用指南](../../../ddd4j-ai-samples/ddd4j-ai-sample-agent/README.md) 记录启动、许可和操作步骤。`verify_agents.py --live --confirm-fixtures --extended` 跑四个应用的连续业务场景，`--scheduled-only` 另验一次真实到时触发。浏览器验收要检查卡片、图表、补丁和审批状态。
