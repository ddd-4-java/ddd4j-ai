# 工作流节点传值

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/flow/FlowApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。默认连接 `http://localhost:11434`，可用 `OLLAMA_BASE_URL` 指定服务。请先准备 `qwen2.5:0.5b`。

```sh
./mvnw -pl :ddd4j-ai-sample-flow -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-flow/target/ddd4j-ai-sample-flow.jar
java -jar "$jar" "发货后如何修改地址？"
```

先输出客户诉求分类，再显示后继节点生成的回复。

`classify` 把分类写到 `category`，`respond` 将它与原始问题一起注入提示词。看 `FlowDefinition` 如何声明节点与边，再看 `FlowSample.run` 如何编译、执行和读回状态。这里使用无会话的 LLM 调用。
