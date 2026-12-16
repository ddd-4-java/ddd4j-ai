# MCP 订单服务端

[返回 MCP 示例](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/mcp/McpServerApplication.java) · [业务工具](src/main/java/io/ddd4j/ai/samples/mcp/OrderTools.java)

在仓库根目录用 JDK 21 启动。默认只监听 `127.0.0.1:18101`，MCP Modern 客户端向 `/mcp` 发送 JSON-RPC 请求。可用 `--server.port=18111` 替换端口。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-mcp-server -am package
java -jar ddd4j-ai-samples/ddd4j-ai-sample-mcp/ddd4j-ai-sample-mcp-server/target/ddd4j-ai-sample-mcp-server.jar
```

工具名由服务端发布，前缀 `local_` 由客户端连接名称生成。可在另一个终端使用[直接客户端](../ddd4j-ai-sample-mcp-client/README.md)检查以下合成数据。

| 工具 | 输入 | 可验证的结果 |
| --- | --- | --- |
| `order` | `orderId=ORD-1001` | 已发货，杭州仓，SKU-101 两件 |
| `inventory` | `sku=SKU-101` | 杭州仓可售 24 件 |
| `logistics` | `orderId=ORD-1001` | 快递单号 SF-7001 |
| `echo` | `message=订单-7` | 原样返回订单-7 |

第二笔订单 `ORD-1002` 的 SKU 为 `SKU-102`，库存为零且尚未交运。错误类型、未声明字段及不存在的订单会失败，调用者不能用工具写入业务数据。该进程未配置用户鉴权，请保持回环监听。
