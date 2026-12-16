# 模型如何查询订单、计算金额并提出取消申请

[返回示例目录](../README.md) · [源码](src/main/java/io/ddd4j/ai/samples/tools/) · [项目依赖](pom.xml)

先启动支持工具调用的 Ollama 模型，默认服务为 localhost 的 11434 端口。 在仓库根目录使用 JDK 21。

```sh
./mvnw -pl :ddd4j-ai-sample-tools -am -DskipTests=false package
jar=ddd4j-ai-samples/ddd4j-ai-sample-tools/target/ddd4j-ai-sample-tools.jar
export OLLAMA_CHAT_MODEL=qwen3:4b-instruct
java -jar "$jar"
java -jar "$jar" "调用 now 获取当前 UTC 时间"
java -jar "$jar" "查询 2026-05-01 杭州天气"
java -jar "$jar" "请调用 request 申请取消订单 E-21"
```

只向本轮 ChatClient 注册 [Actions](src/main/java/io/ddd4j/ai/samples/tools/Actions.java)。默认请求应先出现 `执行工具 order`，再出现 `执行工具 total`。单价 19.95 元，数量 3，工具返回 59.85。查看这两条执行记录可以区分工具调用和模型自行给出的答案。天气工具使用固定日期的演示记录。

`alice`、`east` 在本地构造，模型不提供身份。工具自行检查订单、数量、单价和日期，每次进程的工具调用预算为 8 次。取消只能提出申请，终端输入 `yes` 才更改当前进程的演示订单，其他输入或 EOF 均拒绝，二次决定无效。不要把审批方法注册为工具。

如需将工具交给 AgentScope，参考[四个智能体](../ddd4j-ai-sample-agent/README.md)。需要隔离远程权限和原生回调时，参考[MCP 服务与客户端](../ddd4j-ai-sample-mcp/README.md)。
