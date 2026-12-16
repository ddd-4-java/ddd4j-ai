# Ddd4j MCP 直接调用

[返回 MCP 示例](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/mcp/McpApplication.java) · [工具校验与调用](src/main/java/io/ddd4j/ai/samples/mcp/McpSample.java)

先启动[订单服务端](../ddd4j-ai-sample-mcp-server/README.md)。使用 JDK 21 在仓库根目录执行。默认服务地址为 `http://127.0.0.1:18101`，可用 `MCP_BASE_URL` 覆盖，配置时省略 `/mcp`。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-mcp-client -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-mcp/ddd4j-ai-sample-mcp-client/target/ddd4j-ai-sample-mcp-client.jar
java -jar "$jar" list
java -jar "$jar" schema local_order
java -jar "$jar" call local_order '{"orderId":"ORD-1001"}'
java -jar "$jar" "订单-7"
```

`list` 返回四个工具，`schema` 显示输入的 JSON Schema。传入单条普通消息仍可验证 `local_echo`。调用前由 SDK 校验最新 Schema，执行时 Ddd4j 再次解析工具目录。以下两个命令都应非零退出。第一条在客户端因类型错误被拒绝，第二条通过校验后由服务端报告记录不存在。

```sh
java -jar "$jar" call local_order '{"orderId":1}'
java -jar "$jar" call local_order '{"orderId":"ORD-9999"}'
```
