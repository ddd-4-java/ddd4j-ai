# AgentScope 通过 Ddd4j 调用 MCP

[返回 MCP 示例](../README.md) · [智能体及授权](src/main/java/io/ddd4j/ai/samples/mcp/McpAgentApplication.java) · [配置](src/main/resources/application.properties)

先启动[订单服务端](../ddd4j-ai-sample-mcp-server/README.md)。在仓库根目录用 JDK 21 构建。设置 `LLM_MODEL_NAME` 为实际可用且支持工具调用的模型名称。OpenAI 兼容模型服务的 `LLM_BASE_URL` 默认是 `http://127.0.0.1:11434`。远端服务还需安全注入 `LLM_API_KEY`。更改 MCP 服务端口时设置 `MCP_BASE_URL`，省略 `/mcp`。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-mcp-agent -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-mcp/ddd4j-ai-sample-mcp-agent/target/ddd4j-ai-sample-mcp-agent.jar
java -jar "$jar"
java -jar "$jar" "调用 local_logistics，查询 ORD-1001，告诉我物流单号。"
```

默认应输出成功执行的 `local_order` 和模型回答中的 `SKU-101`。物流问题应返回 `SF-7001`。模型仅可使用 `ddd4j.ai.agent.mcp-tools` 中的三个业务工具。执行时使用 Ddd4j 的 `McpToolProvider` 再次解析可见性。临时工作区在退出时删除，状态保存在内存，禁止 Shell、文件、子智能体及额外工具。

服务不可用、授权工具缺失、模型未执行任何成功的工具或未返回回答都会失败。交易数据仅为合成样例，问题和命中的工具结果会发给所配置的模型。Spring AI 原生回调保持关闭。
