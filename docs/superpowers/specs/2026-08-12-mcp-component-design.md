# MCP 模型上下文协议组件设计

- 日期：2026-08-12
- 作者：ddd4j
- 版本范围为 `3.0.x`，2026-12-16 补充原生回调与 AgentScope 的兼容约束。
- 组件为 `ddd4j-ai-extension-mcp`，负责 Model Context Protocol 客户端的工具接入。
- 关联文档包括 [整体架构](2026-08-07-ddd4j-ai-architecture-design.md) 和 [运行时对齐](2026-08-16-runtime-alignment-design.md)。

---

## 1. 背景

[MCP](https://modelcontextprotocol.io/) 是工具调用的标准化协议，统一 Tool/Resource/Prompt 三类能力的暴露与消费。mcp 组件集成
MCP SDK，为 agent 提供跨进程、跨语言的工具接入能力，并支持 Spring Boot AutoConfiguration 开箱接入。

## 2. 目标

- 由 `ddd4j-ai-dependencies` 管理 Spring AI 2.1.0 与 MCP SDK 2.2.1，复用 Starter 管理的客户端及连接。
- 通过 `McpToolProvider` 发现和调用工具。资源、提示词和服务端暴露仍属原设计方向。
- 提供 Spring Boot AutoConfiguration，业务侧声明即生效。
- 允许应用在同一 Spring 容器中使用 AgentScope、Flow 和 MCP 端口。

### 非目标

- 不实现具体业务工具（由业务服务作为 MCP server 暴露）。
- 不替代 Spring AI function calling（二者并存，mcp 面向跨进程标准协议）。

## 3. 工具调用与运行时互斥

AgentScope 2.0.5 调用 victools 4.38.0 返回 Jackson 2 的 `com.fasterxml.jackson.databind.node.ObjectNode`。
Spring AI 2.1.0 的原生 MCP 回调需要 `JacksonSchemaModule`、`Swagger2Module` 和返回
`tools.jackson.databind.node.ObjectNode` 的 `SchemaGenerator.generateSchema(Type, Type...)`。
共享 BOM 即使在单独引入 MCP 时也会选中 4.38.0。仅在启动时查找 AgentScope Bean 会漏掉这种组合。

在 Spring Boot 选择自动配置时，`McpToolCallbackImportFilter` 使用应用类加载器检查类和方法签名，
不执行 Schema 生成。若存在 `io.agentscope.core.util.JsonSchemaUtils`，2.x 优先保留 AgentScope 路径。
若缺少必需模块、生成器无法链接或方法返回类型不匹配，也只排除
`org.springframework.ai.mcp.client.common.autoconfigure.McpToolCallbackAutoConfiguration`。
保留 Legacy 客户端、Modern 连接、AgentScope、Flow、业务声明的 `ToolCallback` 与 `ToolCallbackProvider`。
兼容的独立 Spring AI 应用按上游配置装配。过滤器不会修改 Maven 依赖，也无法修复应用强制升级到 victools 5 后
AgentScope 2.0.5 自身的二进制不兼容。应用直接 `@Import` 原生配置或手工创建回调时，自行保证兼容性。

| 配置项（默认值均为 true） | 设为 false 的效果 |
| --- | --- |
| `spring.ai.mcp.client.enabled` | 关闭 Starter 客户端及两条自动装配的工具路径 |
| `spring.ai.mcp.client.toolcallback.enabled` | 关闭原生 MCP 回调，保留 Ddd4j 端口 |
| `ddd4j.ai.mcp.enabled` | 关闭 Ddd4j 默认端口，不改变原生回调的兼容性判断 |

原生回调显式设为 true 仍须通过兼容性判断。应用自行声明的 Bean 由应用管理。
出现 Modern 连接并已配置 Legacy 的 `McpToolFilter` 时，要求显式提供 `McpModernToolFilter`，
缺失时启动失败。已有过滤器、工具名称映射和业务自定义的 `McpToolProvider` 保持有效。

### 原设计中保留的扩展方向

| #  | 决策候选                                       | 理由                                           |
|----|------------------------------------------------|------------------------------------------------|
| M1 | 客户端（消费工具）+ 服务端（暴露工具）双向支持 | 既能调用外部 MCP server，也能把 ddd4j 能力暴露 |
| M2 | AutoConfiguration 按 starter 习惯装配          | 业务零配置接入                                 |
| M3 | 工具描述符（input schema）自动生成             | 降低业务暴露工具成本                           |

## 4. 自动装配与调用路径

```mermaid
flowchart TD
    Boot[Boot 自动配置导入] --> Filter{检测到 AgentScope 或 Schema 接口不兼容}
    Filter -->|是| Skip[仅排除原生 MCP 回调自动配置]
    Filter -->|否| Native[由 Spring AI 判断客户端和原生回调开关]
    Boot --> Client{MCP 客户端启用}
    Client -->|否| Off[关闭两条自动装配路径]
    Client -->|是| SDK[Legacy 客户端或 Modern 连接]
    SDK --> Port{Ddd4j 启用且未提供自定义端口}
    Port -->|否| BackOff[Ddd4j 默认端口退让]
    Port -->|是| Guard{Modern 连接只有 Legacy 过滤器}
    Guard -->|是| Fail[拒绝启动并提示补充过滤器]
    Guard -->|否| Provider[SpringAiMcpToolProvider]
    Provider --> Resolve{当前调用者可见且工具名唯一}
    Resolve -->|否| Reject[拒绝执行]
    Resolve -->|是| Call[按原始名称调用 MCP 服务端]
```

## 5. 业务端口与失败语义

- `availableTools()` 聚合 Legacy 和 Modern 的同步或异步工具，保留 SDK 返回的输入 Schema，按各自的过滤器和名称生成器对外暴露。无连接的 Starter 返回空目录，发现异常向调用方传播。
- `invokeTool(name, arguments)` 与保存的 `ToolDefinition.executor()` 都按当前调用者重新解析可见工具。未知或已过滤的名称抛出 `IllegalArgumentException`，映射后重名抛出 `IllegalStateException`。两种情形都不发送工具调用。
- 服务端返回 `isError=true` 时抛出带工具定义的 `ToolExecutionException`。成功时返回内容的 JSON 字符串，有结构化结果时同时保留 `content` 与 `structuredContent`。
- 端口为同步接口，异步 SDK 在允许阻塞的线程上等待结果。AgentScope 和 Flow 仍消费应用提供的 `ToolCallback`。Ddd4j 端口可由业务直接注入，无自动注册全部远端工具到 AgentScope Toolkit 的行为。

## 6. 实现位置

- [导入过滤器注册](../../../ddd4j-ai-extensions/ddd4j-ai-extension-mcp/src/main/resources/META-INF/spring.factories) 和 [兼容性检查](../../../ddd4j-ai-extensions/ddd4j-ai-extension-mcp/src/main/java/io/ddd4j/ai/extension/mcp/autoconfigure/McpToolCallbackImportFilter.java) 在 Boot 创建回调 Bean 前生效。
- [McpAutoConfiguration](../../../ddd4j-ai-extensions/ddd4j-ai-extension-mcp/src/main/java/io/ddd4j/ai/extension/mcp/autoconfigure/McpAutoConfiguration.java) 收集独立 Bean 和 Starter 声明的类型化列表，处理开关、自定义端口退让和过滤策略。
- [SpringAiMcpToolProvider](../../../ddd4j-ai-extensions/ddd4j-ai-extension-mcp/src/main/java/io/ddd4j/ai/extension/mcp/service/impl/SpringAiMcpToolProvider.java) 对接 SDK 的工具发现与执行。

## 7. 验证矩阵

| 场景 | 验收结果 |
| --- | --- |
| 仅 MCP，使用共享 BOM 的 victools 4.38.0 | 原生回调缺席，Ddd4j 端口可用，强制设置原生回调为 true 也不绕过检查 |
| AgentScope、Flow、MCP 同时启用 | AgentScope 可生成 Schema，HarnessAgent、FlowService 和 Ddd4j 端口均存在，自定义回调及提供者保留 |
| 原生回调开关分别为 true 和 false | 在仓库基线上，SYNC 和 ASYNC 都能通过 Ddd4j 发现工具、调用内嵌服务端、切换身份并拒绝失去权限后的调用 |
| 独立的 victools 5 类路径，无 AgentScope | 两种客户端都应实际取出原生回调并调用工具。关闭任一路径后仅保留另一条路径 |
| 模块缺失或生成器仍返回 Jackson 2 类型 | 排除原生回调，保留客户端及 Ddd4j 端口 |

在仓库根目录使用 JDK 21 运行以下测试。组合测试位于 [ddd4j-ai-sample-integrated](../../../ddd4j-ai-samples/ddd4j-ai-sample-integrated)，保持 MCP 模块的测试类路径独立于 AgentScope。

```sh
./mvnw -pl :ddd4j-ai-sample-integrated -am -DskipTests=false \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=McpToolCallbackImportFilterTest,McpAutoConfigurationTest,McpToolRoundTripTest,SpringAiMcpToolProviderTest,McpToolProviderContractTest,AgentMcpCoexistenceTest test
```

单元测试用类签名替身覆盖不同依赖组合。升级时还应在独立 JVM 中用真实 victools 5 的 generator、Jackson 和 Swagger 模块替换测试类路径中的三个 4.x 制品，保留原有 BOM 文件。通过 `@EnableAutoConfiguration` 加载 Starter 并调用 `ToolCallbackProvider.getToolCallbacks()` 返回的工具。只检查 Bean 存在无法验证延迟构建的工具定义。

## 8. AgentScope 显式授权桥接（2026-12-16）

[Agent 扩展](../../../ddd4j-ai-extensions/ddd4j-ai-extension-agent) 可选依赖 MCP。业务同时声明两个扩展后，可以把已发现的固定只读工具授权给模型。下例中的名字须与服务端在 Ddd4j 目录中的完整名称一致。

```properties
ddd4j.ai.agent.mcp-tools=local_echo
```

1. 未配置授权项时，`AgentAutoConfiguration` 不请求工具目录。普通 Spring AI `ToolCallback` 和 AgentScope `AgentTool` 仍可注册，MCP 端口对其他业务保留。
2. 默认 `Toolkit` 构建时，`McpAgentTools` 从 `McpToolProvider.availableTools()` 取得名称、描述和输入 Schema。没有提供者、授权项不可见或名称冲突时，应用启动失败。自定义 `Toolkit` 由业务自行注册。
3. 执行时在可阻塞调度器调用 `invokeTool(name, arguments)`，由提供者再次检查可见性及调用者。不可用时返回工具错误，不把底层异常或密钥传给模型。适配不依赖 Spring AI 原生 `ToolCallbackProvider`，不改变第 3 节的互斥规则。
4. 启动目录只适合固定的应用身份。调用时重新检查可以阻止已失权的执行，但启动时读到的描述仍可能对后来用户可见。动态租户应按请求构建最小目录，显式传播认证上下文。`RuntimeContext.userId` 不自动等同 MCP 调用者，工作线程不能依赖未经传播的线程变量。
5. [Paw](../../../ddd4j-ai-samples/ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-paw/README.md) 默认不授权外部工具。示例的本地审批只覆盖其自有写入。任何新增 MCP 写工具都需要独立的服务端权限和确认策略。

在原测试矩阵基础上增加 `McpAgentToolsTest` 和 `AgentAutoConfigurationTest`，覆盖默认不发现、精确授权、保留 Schema、重复定义、无法发现、工具执行与原生工具冲突。

## 示例接入与验收（2026-12-16）

[独立服务与三种客户端](../../../ddd4j-ai-samples/ddd4j-ai-sample-mcp/README.md) 通过 Modern HTTP 连接，默认只监听回环地址。server 发布回显、订单、物流与库存工具。client 发现完整名称并读取 Schema，检查参数后直接调用。agent 通过 Ddd4j 端口向 AgentScope 显式授权，native 单独使用 Spring AI 原生回调。打包检查不得混入另一套运行时。客户端错误、远端错误和模型未调用工具都需要显式失败。

[观测示例](../../../ddd4j-ai-samples/ddd4j-ai-sample-observation/README.md) 使用计数和耗时度量模型、流、检索、工具和 MCP。Token 以供应商报告为准。默认只开放有限的 Actuator 端点。可选 OTLP 追踪只包含约定的操作和结果。`verify_mcp.py --contract` 同时检查本机接收器、标记字段和失效路径。
