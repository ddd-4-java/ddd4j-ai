# 17 个综合场景

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/integrated/IntegratedApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。默认连接 `http://localhost:11434`，可用 `OLLAMA_BASE_URL` 指定服务。请先准备 `qwen2.5:0.5b` 和 `all-minilm`。

```sh
./mvnw -pl :ddd4j-ai-sample-integrated -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-integrated/target/ddd4j-ai-sample-integrated.jar
java -jar "$jar" chat
```

同一会话连续提问两次，第二次请求包含第一轮消息。

## 原有七个场景

第一个参数选择场景，默认 `chat`。`knowledge`、`rag`、`document` 和 `agent` 可在第二个参数传入本地文档，默认使用临时生成的发货规则。模型会收到文档中的内容，请只使用允许发送至所配置模型的资料。

| 命令参数 | 协作组件 | 如何判断结果 |
| --- | --- | --- |
| `chat` | Chat + Memory | 第二轮请求携带第一轮的用户消息与回答。 |
| `knowledge` | Document + VectorDb + Embedding | 返回命中的原文，不调用对话模型。 |
| `rag` | Document + VectorDb + RAG + Chat | 模型收到检索出的发货时效和问题。 |
| `agent` | RAG + AgentScope + Ddd4j MCP | 列出发现的工具数量，再由智能体复核检索增强回答。未配置 MCP 服务时数量为 0。 |
| `document` | Document + Chat | 直接总结输入文档。图片识别入口见 `DocUnderstandingSample.extractAndAsk`。 |
| `router` | Router + ChatClient | 同一问题轮询两种回答风格。 |
| `flow` | Flow + Chat | 输出包含 `analysis` 和 `suggestion` 的工作流状态。 |

```sh
java -jar "$jar" knowledge
java -jar "$jar" rag
java -jar "$jar" document ./README.md
java -jar "$jar" agent
```

`agent` 还使用同一 Ollama 服务的 `/v1/chat/completions` 接口，需支持工具声明。每次运行使用独立的内存状态和临时工作目录。MCP 工具发现与授予智能体执行权限分开处理，本例没有把工具自动注册给模型。要看本地 SDK 往返，运行[独立 MCP 示例](../ddd4j-ai-sample-mcp/README.md)。

[AgentMcpCoexistenceTest](src/test/java/io/ddd4j/ai/samples/integrated/smartagent/AgentMcpCoexistenceTest.java) 验证 AgentScope、Flow、Ddd4j MCP 和自定义工具共存，并检查不兼容的原生 MCP 回调被排除。

## 十个业务场景

使用本地 Ollama 时先设置 `OLLAMA_CHAT_MODEL=qwen3:4b-instruct`、`OLLAMA_EMBED_MODEL=all-minilm`。智能体客户端会连接另一个已经启动的本机应用，模型由目标应用的 `LLM_MODEL_NAME` 和 `LLM_BASE_URL` 控制。所有命令都使用上文的 `jar` 变量。只选择非敏感的文档、录音和图片。

| 运行命令 | 依赖和验收 |
| --- | --- |
| `java -jar "$jar" hotel` | 先以 `CHAT_SCENE=hotel` 启动 [Chat](../ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-chat/README.md)，端口 18081。同一会话先找北京泳池酒店，再追加 500 元预算。内置数据从 5 条变成 3 条。 |
| `java -jar "$jar" enterprise` | 内置手册经过解析、向量化、按租户和知识库检索，结果包含来源和逐行核查标志。也可追加文件名、问题。 |
| `java -jar "$jar" learn rules.txt "杭州仓现货发货时效是多少？" "48 小时"` | 仅在原文核查通过后出题，再结合本轮会话指出回答遗漏。最后清理会话。 |
| `java -jar "$jar" invoice invoice.png` | 需要支持图片和 JSON 的模型。可传 1 至 8 张图片，核对编号、销售方、日期、金额与精确合计。任一识别失败或编号重复时拒绝整批。 |
| `java -jar "$jar" voice order.wav answer.aiff` | 本机 Whisper 转写，AgentScope 根据可用订单信息生成一句回答，经语音引擎输出。配置方法见下文。 |
| `java -jar "$jar" analytics` | 先启动 [Data](../ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-data/README.md)，端口 18083。用受限查询计划按商品和月份统计销售额、退款率。终端显示结构化行和图表类型，网页可交互重绘。 |
| `java -jar "$jar" review` | 以 `CODING_TASK=review` 启动 [Coding](../ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-coding/README.md)，端口 18082。先读源码、再记录问题，最后核对位置和修复建议。此任务只读，另五类写入任务需确认后在隔离容器中测试。 |
| `java -jar "$jar" assistant` | 先启动 [Paw](../ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-paw/README.md)，端口 18084。按长期偏好读取任务资料，也可追加要求先读偏好的自定义请求。待审批操作只接受当前会话令牌，输入 yes 才批准。 |
| `java -jar "$jar" daily notes.md` | Document 读资料，Flow 先抽取进展、阻塞与待办，再交给 AgentScope 对照原文复核。可用 `DAILY_AT=17:00` 在系统时区的下一个指定时刻执行一次，进程须保持运行。周期任务交给 Paw。 |
| `java -jar "$jar" orders` | 先启动 [MCP Server](../ddd4j-ai-sample-mcp/ddd4j-ai-sample-mcp-server/README.md)，默认 18101。查订单 ORD-1001 与物流，检索发货规则，复用会话追问单号 SF-7001。 |

客户端默认只访问回环地址。更换智能体端口时使用 `AGENT_PORT`，更换本地订单服务端口时使用 `MCP_PORT`。客户端在请求前检查必要工具，结束时核对成功事件、实际工具输出和最终回答。工具未执行、会话中断和缺少结果均视为失败。

```sh
printf '杭州仓的现货订单在付款后 48 小时内发货。\n' > rules.txt
export OLLAMA_CHAT_MODEL=qwen3:4b-instruct OLLAMA_EMBED_MODEL=all-minilm
java -jar "$jar" learn rules.txt "杭州仓现货发货时效是多少？" "48 小时"
OLLAMA_CHAT_MODEL=qwen3-vl:2b-instruct java -jar "$jar" invoice invoice.png
```

## 语音与订单服务

在 macOS 上准备 [Whisper CLI 和模型](../ddd4j-ai-sample-asr/README.md) 以及系统音色，在另一个终端启动 MCP Server，再运行以下命令。音频应由自己提供，目标文件不能已存在。

```sh
export WHISPER_CLI="$(command -v whisper-cli)"
export WHISPER_MODEL="$HOME/models/ggml-tiny.bin"
MCP_PORT=18101 VOICE_ENGINE=say TTS_VOICE=Tingting java -jar "$jar" voice order.wav answer.aiff
```

```mermaid
flowchart LR
  A[本地 WAV] --> B[Whisper]
  B -->|非空文本| C{配置了 MCP_PORT}
  C -->|是| D[只读订单与物流]
  C -->|否| E[标明缺少订单信息]
  D --> F[AgentScope 回答]
  E --> F
  F -->|有内容且不超过 500 字符| G[合成并新建文件]
  B -->|转写失败| H[终止]
  D -->|连接或工具失败| H
  F -->|空回答或过长| H
```

配置端口后只查询固定教学订单，不能用于识别真实客户或鉴权。默认 `say` 使用系统语音生成 AIFF。显式选择 `VOICE_ENGINE=edge` 才会将回答发给网络语音服务，需指定 .mp3 目标。任何路径都不会覆盖现有文件。

`python3 scripts/verify_integrated.py --contract` 从根目录启动回环模型、MCP 服务和四个独立应用。`--live --confirm-fixtures` 使用配置的真实模型验证文本及工具路径。语音需要本机声音引擎，真实票据需要另外准备视觉模型和图片。
