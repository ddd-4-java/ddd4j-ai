# 单轮对话

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/chat/ChatApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。默认连接 `http://localhost:11434`，可用 `OLLAMA_BASE_URL` 指定服务。请先准备 `qwen2.5:0.5b`。

```sh
./mvnw -pl :ddd4j-ai-sample-chat -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-chat/target/ddd4j-ai-sample-chat.jar
java -jar "$jar" "解释一下多轮会话"
```

打印模型的回答。

入口只调用 `ChatSample.ask`。复用同一会话可调用 `askInSession`，分段输出可用 `askStream`。实际会话往返见[综合示例](../ddd4j-ai-sample-integrated/README.md)的 `chat`。

## 流式输出与会话

```sh
java -jar "$jar" stream "请分三步说明退货手续"
java -jar "$jar" session delivery "请记住发货单号 E-21" "刚才的单号是什么？"
```

`stream` 按生成顺序输出片段。`session` 在同一进程复用给定会话，第一轮消息应进入第二轮请求。需要跨进程读取时看[磁盘记忆](../ddd4j-ai-sample-memory/README.md)。请求前后的 Advisor 和不同角色的对照见[提示词](../ddd4j-ai-sample-prompt/README.md)。
