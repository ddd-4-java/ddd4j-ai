# 本地观测模型、工具和检索调用

[返回示例目录](../README.md) · [启动与 OTLP 配置](src/main/java/io/ddd4j/ai/samples/observation/ObservationApplication.java) · [调用场景](src/main/java/io/ddd4j/ai/samples/observation/ObservationController.java) · [指标实现](src/main/java/io/ddd4j/ai/samples/observation/CallMetrics.java) · [Agent 中间件](src/main/java/io/ddd4j/ai/samples/observation/DeliveryAgent.java)

使用 JDK 21 从仓库根目录启动。服务默认监听 `127.0.0.1:18102`，只开放健康检查和本地 Micrometer 指标。不必预先配置模型或启动 MCP 服务就能访问 Actuator。示例只在收到对应的 POST 请求时发起调用。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-observation -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-observation/target/ddd4j-ai-sample-observation.jar
java -jar "$jar"
```

## 触发采集

在启动前按需设置环境变量。所有合成问题和示例数据固定在代码中。API 仅答复执行状态，成功为 HTTP 200，未知场景为 400，依赖或调用失败为 502。模型缺少对应能力时不会回退到模拟结果。

| POST 路径 | 前置条件与行为 |
| --- | --- |
| `/observe/chat` | 调用 Ollama 同步生成。配置 `OLLAMA_BASE_URL` 和 `OLLAMA_CHAT_MODEL`，默认本机 11434，模型按 `OLLAMA_CHAT_MODEL`、`LLM_MODEL_NAME`、`qwen2.5:0.5b` 的顺序选取。 |
| `/observe/stream` | 同一模型流式生成，计时到首个非空文本和流结束。 |
| `/observe/rag` | 还需配置 `OLLAMA_EMBED_MODEL`，默认 `all-minilm`。用真实嵌入建立请求内向量库，检索两个仓库的规则，按仓库名称重排后交给模型。 |
| `/observe/agent` | 设置支持工具调用的 `LLM_MODEL_NAME`。OpenAI 兼容的 `LLM_BASE_URL` 默认 `http://127.0.0.1:11434`，远程需安全注入 `LLM_API_KEY`。AgentScope 每次创建内存会话，仅开放配送时效查询。 |
| `/observe/mcp` | 先启动[订单服务端](../ddd4j-ai-sample-mcp/ddd4j-ai-sample-mcp-server/README.md)。`MCP_BASE_URL` 默认 `http://127.0.0.1:18101`，省略 `/mcp`。先发现工具再通过 Ddd4j 查询订单。 |
| `/observe/mcp-missing` | 查询不存在的 `ORD-9999`，预期 HTTP 502，并记录工具和远程调用失败。 |

在另一个终端读取采集结果。完成相应调用后才会出现对应的计数器和计时器。

```sh
base=http://127.0.0.1:18102
curl -fsS "$base/actuator/health"
for scenario in chat stream rag agent mcp; do
  curl -fsS -X POST "$base/observe/$scenario"
done
curl -i -X POST "$base/observe/mcp-missing"
curl -fsS "$base/actuator/metrics/demo.model"
curl -fsS "$base/actuator/metrics/demo.tokens?tag=operation:stream&tag=kind:total"
curl -fsS "$base/actuator/metrics/demo.mcp?tag=reason:tool_error"
```

## 如何读指标

计时器的 `COUNT` 是调用次数，`TOTAL_TIME` 是累计时长，`MAX` 是时间窗口内最长一次。计时器用有限的 `operation`、`outcome` 和 `reason` 标签区分操作、成功或失败、错误类别。原因含超时、传输失败、参数错误、工具执行失败、取消和其他上游错误。所有计数随进程重启清零。

| 指标 | 含义 |
| --- | --- |
| `demo.model` | 分别统计 chat、stream、rag 和 agent 的生成调用次数和耗时。失败或取消也会结束计时。 |
| `demo.model.success.ratio`、`demo.model.failure.ratio` | 启动以来各类已结束生成请求的成功或失败占比。尚无数据时为 0。 |
| `demo.tokens` | 对模型报告的用量按 input、output、total 累加。流式结束只取一次最终用量，缺失时不估算。 |
| `demo.stream.first`、`demo.stream.total` | 首个非空文本的延迟，以及到本次生成结束的总时长。无正文时计失败，不产生虚假的首字延迟。 |
| `demo.tool` | 按工具名 delivery_days、local_order 分组的次数、耗时和异常分类。 |
| `demo.rag`、`demo.rag.candidates` | 向量入库、检索和重排分开计时。候选数摘要的 TOTAL 为累计命中条数，COUNT 为检索批次。 |
| `demo.agent`、`demo.agent.steps` | 智能体请求耗时，以及按 round、model、tool 区分的实际推理轮次、模型订阅次数和工具执行次数。 |
| `demo.mcp` | discover 是发现目录的耗时，invoke 是 Ddd4j 重新解析目录并调用远端工具的完整耗时。 |

## 开启可选导出

Prometheus 使用独立 profile。重启示例后触发相应调用，再从本机抓取。默认 profile 的 Prometheus 路径应返回 404。

```sh
java -jar "$jar" --spring.profiles.active=prometheus
# 在另一终端运行
curl -fsS -X POST http://127.0.0.1:18102/observe/chat
curl -fsS http://127.0.0.1:18102/actuator/prometheus | grep '^demo_'
```

Langfuse 使用 OTLP/HTTP protobuf 追踪。启动前从受信任的密钥管理环境注入 `LANGFUSE_PUBLIC_KEY`、`LANGFUSE_SECRET_KEY` 和完整 `LANGFUSE_OTLP_ENDPOINT`，标准路径为 `/api/public/otel/v1/traces`。远程仅允许 HTTPS，本机回环可用 HTTP。缺少任一配置会启动失败。用 `java -jar "$jar" --spring.profiles.active=langfuse` 启用，也可与 `prometheus` 组合。

导出器只提交本示例的业务跨度、有限操作名、完成状态和失败类别。原始提示、回复、工具参数、异常消息及密钥均不写进业务跨度或指标标签。模型服务仍会接收推理需要的请求和工具结果。避免在地址、命令行和日志中包含凭据，请保持回环监听。

## 复验

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-mcp,:ddd4j-ai-sample-observation -am package
python3 scripts/verify_mcp.py --contract
```

契约模式会启动真实 MCP 进程和本地 HTTP 测试端点，检查默认暴露面、四种生成路径、错误率、Token 计数、Prometheus 抓取，以及 OTLP 接收器的认证与原文排除。它没有访问真实 Langfuse 服务。配置好实际模型后运行 `python3 scripts/verify_mcp.py --live` 检查推理和本地采集。真实模式不会连接外部观测平台。
