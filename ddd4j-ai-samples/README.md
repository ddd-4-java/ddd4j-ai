# Ddd4j AI 示例

这里有 17 个独立能力示例、5 个智能体应用、4 个 MCP 应用、1 个综合示例和 1 个 Ollama Web 应用，共 28 个可执行项目。每个可执行项目有独立启动类，示例之间没有制品依赖。samples、agent、mcp 三个聚合 POM 负责按需构建，示例不安装、不发布。

## 第一次运行

用 JDK 21 在仓库根目录构建 Chat。以下命令假设本机 Ollama 已启动。

```sh
ollama pull qwen3:4b-instruct
export LLM_MODEL_NAME=qwen3:4b-instruct
./mvnw -pl :ddd4j-ai-sample-agent-chat -am package
app=ddd4j-ai-samples/ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-chat
java -jar "$app/target/ddd4j-ai-sample-agent-chat.jar"
```

打开 [订单与配送助手](http://127.0.0.1:18081/)，输入“查一下订单 DDD20260001 的物流和发货时效”。在执行记录中核对订单、物流号和仓库规则。Coding、Data、Paw 分别提供代码修复、数据分析和个人助理。[Training](ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-training/README.md) 复用订单工具，完成从合成案例回放到 LoRA 训练与对比评测。其他模型服务、工作区和真实推理验收见[配置与运行说明](ddd4j-ai-sample-agent/README.md)。

## 按目标选项目

- 想先看一段能跑通的离线代码，选 [memory](ddd4j-ai-sample-memory/README.md) 或 [document](ddd4j-ai-sample-document/README.md)。
- 想把文档变成问答服务，依次看 [embedding](ddd4j-ai-sample-embedding/README.md)、[vectordb](ddd4j-ai-sample-vectordb/README.md)、[rag](ddd4j-ai-sample-rag/README.md) 和 [integrated](ddd4j-ai-sample-integrated/README.md)。
- 想用 HTTP 直接体验对话、SSE 和 RAG，启动 [app](ddd4j-ai-sample-app/README.md)。

| 项目后缀 | 演示内容 | 运行条件 |
| --- | --- | --- |
| [agent](ddd4j-ai-sample-agent/README.md) | Chat、Coding、Data、Paw、Training 五个应用 | 支持工具调用的真实模型，应用代码补丁还需 Docker |
| [asr](ddd4j-ai-sample-asr/README.md) | 本地语音转写 | 预处理离线，转写另需 Whisper.cpp |
| [chat](ddd4j-ai-sample-chat/README.md) | 普通、流式与会话对话 | Ollama 对话模型 |
| [document](ddd4j-ai-sample-document/README.md) | 文档解析、表格和分段 | 本地解析，无需模型 |
| [prompt](ddd4j-ai-sample-prompt/README.md) | 资源模板、角色、Few-shot、结构化输出与事实核查 | Ollama，事实核查另需专用模型 |
| [tools](ddd4j-ai-sample-tools/README.md) | 本地工具、参数检查、结果回填与审批 | 支持工具的 Ollama 模型 |
| [vision](ddd4j-ai-sample-vision/README.md) | 图片问答、读图与多图比较 | 图文模型 |
| [image](ddd4j-ai-sample-image/README.md) | 输入文字生成图片 | 显式配置图像 API，可能计费 |
| [observation](ddd4j-ai-sample-observation/README.md) | 请求、流式、用量、工具、检索和追踪 | Prometheus 格式，Langfuse 可选 |
| [embedding](ddd4j-ai-sample-embedding/README.md) | 批量文本、文件分段和相似度 | Ollama 嵌入模型 |
| [flow](ddd4j-ai-sample-flow/README.md) | 工作流节点传值 | Ollama 对话模型 |
| [mcp](ddd4j-ai-sample-mcp/README.md) | 订单服务、直接客户端、AgentScope、原生回调 | 分进程运行，前两项无需模型 |
| [memory](ddd4j-ai-sample-memory/README.md) | 会话记忆隔离和重启恢复 | 内存或本机 H2 |
| [ocr](ddd4j-ai-sample-ocr/README.md) | 文档文本与扫描件识别 | 本地提取或图文模型 |
| [rag](ddd4j-ai-sample-rag/README.md) | 租户过滤、引用、重排和命中率 | Ollama 对话与嵌入模型 |
| [router](ddd4j-ai-sample-router/README.md) | 双客户端轮询 | Ollama，可选 OpenAI 兼容接口 |
| [sst](ddd4j-ai-sample-sst/README.md) | Azure Speech 语音合成与识别 | Azure Speech 凭据与网络 |
| [tts](ddd4j-ai-sample-tts/README.md) | 分句与语音合成 | 离线分句、macOS 本机语音或 Edge 联网合成 |
| [vectordb](ddd4j-ai-sample-vectordb/README.md) | 向量检索与租户过滤 | 本地内存或 17 组外部存储配置，需嵌入模型 |
| [integrated](ddd4j-ai-sample-integrated/README.md) | 17 个综合场景 | 依场景选择模型、文件、智能体应用或 MCP 服务 |
| [app](ddd4j-ai-sample-app/README.md) | Ollama Web 应用 | Ollama 对话与嵌入模型 |

`integrated` 在一个命令行项目中提供 17 个入口。`app` 是持续运行的 Web 应用，保持原 `io.ddd4j.ai:ddd4j-ai-sample-app` 坐标。原来的 `ddd4j-ai-samples` 单一 JAR 已拆分，直接引用过示例源码的项目应按场景查找对应子项目。业务系统直接依赖 `ddd4j-ai-extension-*`。

## 连接 Ollama

以下配置适用于单组件、综合示例及 Ollama Web 应用。五个智能体使用各自的 OpenAI 兼容配置。按需准备模型。默认端点为 `http://localhost:11434`，通过 `OLLAMA_BASE_URL` 可指向其他服务。示例会将输入发给该端点，包括所选的文档内容。请使用非敏感测试资料。

```sh
ollama pull qwen2.5:0.5b
ollama pull all-minilm
./mvnw -pl :ddd4j-ai-sample-integrated -am package
java -jar ddd4j-ai-samples/ddd4j-ai-sample-integrated/target/ddd4j-ai-sample-integrated.jar rag
```

## 验证示例

在仓库根目录构建所有示例并只选择示例契约测试，再用 Python 3.9 或以上版本检查 28 个 JAR 的依赖、启动入口与进程行为。单独选择一个项目时，将 `-pl` 的值换成 `:ddd4j-ai-sample-场景名`。

```sh
./mvnw -pl :ddd4j-ai-samples -am -DskipTests=false \
  -Dtest='**/samples/**/*Test,SpringAiOllamaContractTest' \
  -Dsurefire.failIfNoSpecifiedTests=false package
python3 scripts/verify_samples.py
```

[验证脚本](../scripts/verify_samples.py) 检查可执行归档、MCP 依赖隔离和智能体状态，调用本地 HTTP 模拟端点检查多轮记忆、跨节点传值、检索内容、路由和租户过滤。脚本还会在本机随机端口启动 `app`，验证对话、会话隔离、RAG 和 SSE，结束后关闭服务。也可[手动验证 HTTP 路由](ddd4j-ai-sample-app/README.md)。真实模型、语音供应商和原生库需要单独验证，项目级回归沿用[仓库工作流](../.github/workflows/verify.yml)。

## 真实模型和基础设施验收

以下命令从仓库根目录运行。`--contract` 在临时目录启动真实 JAR，使用本机 HTTP 契约端点。`--live` 会把示例问题和资料送往所选模型，运行前确认目标端点和成本。请单独运行 [Coding 的容器验收](ddd4j-ai-sample-agent/README.md)，所用镜像和审批条件见该指南。

```sh
export OLLAMA_BASE_URL=http://127.0.0.1:11434
export OLLAMA_CHAT_MODEL=qwen3:4b-instruct OLLAMA_EMBED_MODEL=all-minilm
export LLM_BASE_URL="$OLLAMA_BASE_URL" LLM_MODEL_NAME="$OLLAMA_CHAT_MODEL"
python3 scripts/verify_foundation.py --live
python3 scripts/verify_mcp.py --live
python3 scripts/verify_integrated.py --live --confirm-fixtures
python3 scripts/verify_agents.py --live --confirm-fixtures --extended
```

[向量数据库](ddd4j-ai-sample-vectordb/README.md)有独立的容器验证入口。[票据与语音](ddd4j-ai-sample-integrated/README.md)需要本机测试图片、WAV 和可选的语音引擎。文生图、Langfuse 和网络语音默认不连接付费服务。上游场景参考 `spring-ai-examples` 本地版本 `b7740bb`，默认数据为自制样本，未捆绑其原始酒店或对话数据。
