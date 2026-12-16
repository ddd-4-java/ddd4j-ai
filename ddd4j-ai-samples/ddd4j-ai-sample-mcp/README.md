# 用三个客户端调用同一个 MCP 服务

[返回示例目录](../README.md) · [服务端](ddd4j-ai-sample-mcp-server/README.md) · [直接调用](ddd4j-ai-sample-mcp-client/README.md) · [AgentScope](ddd4j-ai-sample-mcp-agent/README.md) · [Spring AI 原生回调](ddd4j-ai-sample-mcp-native/README.md)

本目录只聚合四个独立的 Spring Boot JAR。服务端使用 MCP Java SDK 2.2 的 Modern HTTP 传输，工具查询基于本地合成数据。三个客户端分别运行，均使用 Spring AI Starter 连接同一个服务端。

```mermaid
flowchart LR
    C[命令行客户端] --> P[Ddd4j McpToolProvider]
    A[AgentScope + 授权 Toolkit] --> P
    N[Spring AI 原生回调] --> S[HTTP /mcp]
    P --> S
    S --> B[订单、库存、物流、回显]
    S -->|参数错误或记录缺失| E[调用失败]
```

使用 JDK 21，在仓库根目录操作。第一个终端构建并运行服务端。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-mcp -am package
base=ddd4j-ai-samples/ddd4j-ai-sample-mcp/ddd4j-ai-sample-mcp
java -jar "${base}-server/target/ddd4j-ai-sample-mcp-server.jar"
```

第二个终端执行直接调用，无需模型。客户端默认连接 `http://127.0.0.1:18101/mcp`。改端口时设置 `MCP_BASE_URL=http://127.0.0.1:端口`，Starter 自动附加 `/mcp`。

```sh
base=ddd4j-ai-samples/ddd4j-ai-sample-mcp/ddd4j-ai-sample-mcp
client="${base}-client/target/ddd4j-ai-sample-mcp-client.jar"
java -jar "$client" list
java -jar "$client" schema local_order
java -jar "$client" call local_order '{"orderId":"ORD-1001"}'
java -jar "$client" call local_inventory '{"sku":"SKU-101"}'
java -jar "$client" call local_logistics '{"orderId":"ORD-1001"}'
java -jar "$client" hello-ddd4j
```

| 应用 | 运行时和权限 |
| --- | --- |
| server | 只监听回环地址。按 Schema 校验参数，按订单号或 SKU 查询。 |
| client | 通过 Ddd4j 发现全部工具、查询 Schema、校验和调用，包含 `local_echo`。 |
| agent | 仅允许三个业务工具。AgentScope 使用 victools 4.38，原生回调关闭。 |
| native | 仅允许三个业务工具。原生回调单独使用 victools 5.0，不引入 AgentScope 或 Ddd4j MCP 扩展。 |

运行后两项前，按各自 README 配置支持工具调用的真实模型。运行包没有测试模型。发现与权限判断分开，未完成工具调用的模型回答会使进程失败。示例只适用于可信的本机学习环境，接入多用户服务前需按身份鉴权并隔离工具目录。

## 跨进程复验

验证脚本同时检查[可观测性](../ddd4j-ai-sample-observation/README.md)，自行启动临时端口并回收子进程，无需提前启动服务端。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-mcp,:ddd4j-ai-sample-observation -am package
python3 scripts/verify_mcp.py --contract
```

契约测试的 MCP 请求经过真实 JAR 与 HTTP。模型由本机测试端点返回工具指令，并校验模型看到的工具清单、结果回填及错误路径。配置好 AgentScope 的 OpenAI 兼容端点、Ollama 的对话及嵌入模型后，运行 `python3 scripts/verify_mcp.py --live` 验证真实推理。真实模式会向所配置的模型服务提交合成问题和样例结果。
