# Spring AI 原生 MCP 回调

[返回 MCP 示例](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/mcp/McpNativeApplication.java) · [独立运行时依赖](pom.xml)

先启动[订单服务端](../ddd4j-ai-sample-mcp-server/README.md)和支持工具调用的 Ollama 服务。设置 `OLLAMA_CHAT_MODEL` 或 `LLM_MODEL_NAME`，`OLLAMA_BASE_URL` 默认是 `http://127.0.0.1:11434`。可用 `MCP_BASE_URL` 替换默认 MCP 地址 `http://127.0.0.1:18101`，省略 `/mcp`。在仓库根目录用 JDK 21 运行。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-mcp-native -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-mcp/ddd4j-ai-sample-mcp-native/target/ddd4j-ai-sample-mcp-native.jar
java -jar "$jar"
java -jar "$jar" "调用 local_inventory，查询 SKU-101 的可售库存。"
```

`SyncMcpToolCallbackProvider` 从服务端发现三个业务工具并交给 `ChatClient`。默认问题应看到 `local_order` 和 `SKU-101`，库存问题应返回 24 件。未发现工具、没有实际完成调用或模型未给出有效文本都会失败。

原生回调需要 victools 5 的 Jackson 3 签名，此 JAR 单独使用 5.0.0，且没有 AgentScope 与 Ddd4j MCP 端口。请保持该运行时边界。问题和命中的工具结果会发给配置的模型。
