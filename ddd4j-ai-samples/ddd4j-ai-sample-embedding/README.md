# 批量文本向量化

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/embedding/EmbeddingApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。默认连接 `http://localhost:11434`，可用 `OLLAMA_BASE_URL` 指定服务。请先准备 `all-minilm`。

```sh
./mvnw -pl :ddd4j-ai-sample-embedding -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-embedding/target/ddd4j-ai-sample-embedding.jar
java -jar "$jar" "杭州仓" "南京仓"
```

逐条打印输入文本与对应向量维度。

每个参数是一条文本。入口调用 `EmbeddingSample.embedBatch`，按输入顺序读取结果。向量维度取决于实际模型，写入已有向量库时应与集合维度一致。

## 从文档到查询向量

```sh
printf '# 发货\n杭州仓 48 小时内发货。\n\n# 退货\n七天可退。\n' > rules.md
export OLLAMA_EMBED_MODEL=all-minilm
java -jar "$jar" file rules.md chapter "杭州仓多久发货？" 发货
java -jar "$jar" file rules.md fixed "多久可退？"
java -jar "$jar" file rules.md token "多久可退？"
```

输入可替换为带文本层的 PDF、Word 或 Excel。先复用 [DocumentReader](../../ddd4j-ai-extensions/ddd4j-ai-extension-document) 提取文本。`chapter` 按 Markdown 标题，`fixed` 按 160 个 Unicode 码点，`token` 按 TokenTextSplitter 的 128 令牌目标切分。没有可识别标题时章节方式保留全文。单次最多 256 段，每批最多 16 段。

追加问题会显示查询向量的维度与前四项、文件名、片段号、摘要、余弦相似度和最相关片段。最后的可选标题只在 `chapter` 中有效，匹配完整标题。它限制输出范围，整个文档仍会被发送到嵌入端点。缺少文本层、零向量或维度不匹配会失败。需要按身份过滤时使用[带来源的 RAG](../ddd4j-ai-sample-rag/README.md)。
