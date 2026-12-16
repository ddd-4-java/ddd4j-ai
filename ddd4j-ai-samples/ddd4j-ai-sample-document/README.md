# 从本地文档提取文本和结构

[返回示例目录](../README.md) · [源码](src/main/java/io/ddd4j/ai/samples/document/) · [项目依赖](pom.xml)

直接使用 DocumentReader，运行时无需模型或嵌入服务。 在仓库根目录使用 JDK 21。

```sh
./mvnw -pl :ddd4j-ai-sample-document -am -DskipTests=false package
jar=ddd4j-ai-samples/ddd4j-ai-sample-document/target/ddd4j-ai-sample-document.jar
java -jar "$jar"
java -jar "$jar" ./README.md
java -jar "$jar" ./manual.pdf
```

不带参数时，内置仓库手册包含发货、售后两个标题和 48 小时的发货时效。传入可读的 Markdown、Word、Excel 或带文本层的 PDF 路径时，程序显示解析器返回的 MIME、章节、表格和图片数量，然后按 Markdown 标题打印片段。不同格式可提供的结构不一致，零张表不代表原稿没有表格。

文本层为空时检查[图片识别](../ddd4j-ai-sample-ocr/README.md)。给扫描 PDF 做识别前请在本机按页导出 PNG 或 JPEG。需要比较切分和相似度时，见[文档向量化](../ddd4j-ai-sample-embedding/README.md)。
