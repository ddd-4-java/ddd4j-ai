# 双客户端轮询

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/router/RouterApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。默认连接 `http://localhost:11434`，可用 `OLLAMA_BASE_URL` 指定服务。请先准备 `qwen2.5:0.5b`。

```sh
./mvnw -pl :ddd4j-ai-sample-router -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-router/target/ddd4j-ai-sample-router.jar
java -jar "$jar" "如何确认发货？"
```

同一个问题发出两次，分别使用简短回答与分步骤解释两种系统提示词。

`concise` 和 `detailed` 是两个独立的 `ChatClient`，默认共用一份本地模型。`ChatRouter` 按轮询策略选择客户端。可在其中一个 Bean 改用其他模型，路由调用方保持不变。

## 同一个问题对照两个模型

```sh
export OLLAMA_BASE_URL=http://127.0.0.1:11434
export OLLAMA_CHAT_MODEL=qwen2.5:0.5b
SECONDARY_MODEL=qwen3:4b-instruct java -jar "$jar" "如何确认发货？"
SECONDARY_MODEL=qwen3:4b-instruct SECONDARY_PROVIDER=openai \
SECONDARY_BASE_URL="$OLLAMA_BASE_URL/v1" SECONDARY_API_KEY=ollama \
java -jar "$jar" "如何确认发货？"
```

第一次用简洁提示，第二次用分步提示。不配置次模型时两次复用主模型。次模型可选 `ollama` 或 `openai`，后者需要明确设置模型、地址和密钥。示例中的 ollama 是仅供本机兼容端点使用的占位值。远程服务应通过安全环境注入密钥，只接受 HTTPS 且 URL 不含凭证、查询参数或片段。需要公平比较模型质量时应保持提示词一致，本例演示的是路由。
