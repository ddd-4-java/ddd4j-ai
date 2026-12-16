# 检索增强问答

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/rag/RagApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。默认连接 `http://localhost:11434`，可用 `OLLAMA_BASE_URL` 指定服务。请先准备 `qwen2.5:0.5b` 和 `all-minilm`。

```sh
./mvnw -pl :ddd4j-ai-sample-rag -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-rag/target/ddd4j-ai-sample-rag.jar
java -jar "$jar" "杭州仓多久发货？"
```

把发货规则存入内存向量库，再把检索到的资料加入模型请求。

规则为现货订单付款后 48 小时内发出。先看 `RagSample.ingest`，再看 `ask`。本次运行使用单一示例知识库，进程关闭即释放。模型回答会变化，离线检查验证资料实际进入请求。

## 如何判断回答有依据

```sh
export OLLAMA_CHAT_MODEL=qwen3:4b-instruct OLLAMA_EMBED_MODEL=all-minilm
java -jar "$jar" sources "杭州仓发货需要多久？"
java -jar "$jar" sources "可以开发票吗？"
java -jar "$jar" evaluate
```

`sources` 使用 `GroundedRagService.queryWithSources` 和显式的租户 east、知识库 shipping、类别 policy。对照重排前后的章节，JSON 包含问题、回答、来源文件、页码、章节、原文、得分与 `supported`。页码是演示规则的元数据，未从文档提取的页码留空。北京仓属于其他租户，不能进入模型上下文或结果。

该路径先在存储端过滤，再逐条核对元数据、阈值和重排结果。只有模型逐字返回某条候选中的完整一行，才允许显示为有依据。无命中、擅自改写或输出材料外的句子会得到拒答。逐行核对不能独立证明该句与问题相关。原有字符串和流式入口保持原语义。

`evaluate` 使用发货、售后、自提三条自制问答。`Hit@2` 统计前两名包含正确章节的比例，`Top1` 和 `RerankTop1` 分别统计重排前后的首位命中率。这里使用标题匹配重排，得到的数字只适用于当前模型及这三条问题。
