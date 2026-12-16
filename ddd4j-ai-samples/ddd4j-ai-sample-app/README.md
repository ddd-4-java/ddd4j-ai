# Ollama Web 应用

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/sample/SampleApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。默认连接 `http://localhost:11434`，可用 `OLLAMA_BASE_URL` 指定服务。请先准备 `qwen2.5:0.5b` 和 `all-minilm`。

```sh
./mvnw -pl :ddd4j-ai-sample-app -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-app/target/ddd4j-ai-sample-app.jar
SERVER_ADDRESS=127.0.0.1 java -jar "$jar"
```

启动 Web 服务，默认端口为 8080。

## 验证 HTTP 行为

[全量验证脚本](../../scripts/verify_samples.py) 已覆盖下面的端点，按[示例目录](../README.md)说明构建全部项目即可离线运行。手动验证时，使用另一个终端发起请求。在第二轮沿用同一 `conversationId`，再替换该值观察隔离效果。

```sh
curl -G http://localhost:8080/chat --data-urlencode 'q=你好'
curl -X POST -G http://localhost:8080/chat/session --data-urlencode 'conversationId=demo' --data-urlencode 'q=我叫小明'
curl -X POST -G http://localhost:8080/chat/session --data-urlencode 'conversationId=demo' --data-urlencode 'q=我叫什么名字'
curl -X POST -G http://localhost:8080/rag/ingest --data-urlencode 'content=杭州仓付款后 48 小时内发货'
curl -G http://localhost:8080/rag/ask --data-urlencode 'q=杭州仓多久发货'
curl -N -G http://localhost:8080/chat/stream --data-urlencode 'q=介绍一下杭州'
```

默认使用内存向量库，重启后重新入库。该应用供本地演示，未提供对外访问控制。可用 `SERVER_ADDRESS=127.0.0.1` 将监听限定在本机。

[SpringAiOllamaContractTest](src/test/java/io/ddd4j/ai/sample/SpringAiOllamaContractTest.java) 用本地 HTTP 端点验证失败轮次不改变记忆，以及检索到的内容进入请求。[SampleAppOllamaSmokeTest](src/test/java/io/ddd4j/ai/sample/SampleAppOllamaSmokeTest.java) 使用真实模型和容器，需另行准备 Docker 与下载空间。
