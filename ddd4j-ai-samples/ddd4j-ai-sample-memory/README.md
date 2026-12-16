# 会话记忆隔离

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/memory/MemoryApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。

```sh
./mvnw -pl :ddd4j-ai-sample-memory -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-memory/target/ddd4j-ai-sample-memory.jar
java -jar "$jar" "杭州"
```

显示目的地。清除 `trip` 后，`trip` 有 0 条消息，`work` 仍有 2 条。

`WindowMemoryService` 使用 Spring AI 的 `InMemoryChatMemoryRepository`。窗口上限为 6 条消息，每轮写入用户消息与助手消息各一条。进程退出后数据释放。

## 关闭应用后读取同一会话

```sh
store=$(mktemp -d)
java -jar "$jar" disk "$store" trip "订单号" "E-21"
java -jar "$jar" disk "$store" trip
java -jar "$jar" disk "$store" other
```

使用本机 H2 文件和 JDBC 消息仓库。第二个进程能读到 E-21，第三个进程不能。ID 只接受 1 至 36 位英文字母、数字、下划线或短横线。只使用专用目录和合成资料，历史会保留在磁盘。此例未提供用户认证与加密。
