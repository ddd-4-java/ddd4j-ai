# Azure Speech 语音合成与识别

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/sst/SstApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。

```sh
./mvnw -pl :ddd4j-ai-sample-sst -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-sst/target/ddd4j-ai-sample-sst.jar
java -jar "$jar"
```

无参数时显示所需配置，不会发起云端调用。

运行前通过进程环境配置 `AZURE_SPEECH_KEY`、`AZURE_SPEECH_REGION`，并确认平台支持 Azure Speech SDK。以下命令会将文本送往 Azure 服务，可能产生费用。

```sh
java -jar "$jar" "订单已经发出" speech.mp3
```

成功时创建新的 MP3 文件。未返回音频或文件已存在时失败。音色与语言可在 `application.properties` 中调整。`SstSample.listen` 展示接入音频识别的回调，走转码路径时要求 PATH 中有 FFmpeg。
