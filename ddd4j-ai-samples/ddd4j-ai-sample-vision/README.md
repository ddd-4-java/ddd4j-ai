# 图片问答和多图对比

[示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/vision/VisionApplication.java) · [项目依赖](pom.xml)

在仓库根目录使用 JDK 21 构建。先在自己的 Ollama 服务中准备支持图片的模型，多图对比还要求模型支持在同一条消息中接收多张图片。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-vision -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-vision/target/ddd4j-ai-sample-vision.jar
export OLLAMA_BASE_URL=http://localhost:11434
export OLLAMA_VISION_MODEL=qwen3-vl:4b
java -jar "$jar" describe ./shelf.png
java -jar "$jar" ask ./shelf.png "第二层有几盒商品？"
java -jar "$jar" reason ./shelf.png "哪些位置可能需要补货？"
java -jar "$jar" compare ./morning.jpg ./evening.jpg
```

模型名和地址可按实际服务替换。观察描述是否符合图片、回答是否针对问题、推理是否列出画面证据。对比会将 2 到 4 张原图依次放进同一条 `UserMessage`，要求模型用图号说明异同。单图命令只传一张。图片内容会发送给指定服务，请使用获准的脱敏材料。

[VisionOcrService](../../ddd4j-ai-extensions/ddd4j-ai-extension-ocr/src/main/java/io/ddd4j/ai/extension/ocr/service/VisionOcrService.java)
根据文件内容识别 PNG 和 JPEG。单张上限 8 MiB、1600 万像素，只读本地普通文件，不跟随文件符号链接。此应用排除了 PDFBox 和 Tika。文字、表格和发票识别见 [OCR](../ddd4j-ai-sample-ocr/README.md)。

## 失败验证

```sh
java -jar "$jar" compare ./morning.jpg
java -jar "$jar" describe ./README.md
```

第一条缺少对比图片，第二条文件内容不是图片，均应非零退出且不调用模型。模型不可用、返回空文本、被截断或被过滤时也会失败。

构建会运行四个命令模式的单元测试。打包 OCR、Vision、Image、TTS 后，可在仓库根目录执行 `python3 -B scripts/verify_media.py --contract`，用本机回环服务检查单图和多图请求字节及顺序。模型推理效果需另用真实图片核对。
