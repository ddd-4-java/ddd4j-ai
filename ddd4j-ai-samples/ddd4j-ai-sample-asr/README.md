# 本地语音转写

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/asr/AsrApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。

```sh
./mvnw -pl :ddd4j-ai-sample-asr -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-asr/target/ddd4j-ai-sample-asr.jar
java -jar "$jar"
```

把 1 秒 44.1 kHz 双声道静音重采样为 16,000 个浮点采样点。

实际转写要让 JNA 能加载本机 Whisper.cpp 原生库，并准备 ggml 模型和带文件头的 WAV 音频。建议先使用短录音。

```sh
java -jar "$jar" /path/to/ggml-base.bin /path/to/voice.wav
```

`AsrSample.transcribeFile` 和 `transcribeBytes` 走相同服务，WAV 文件头提供格式，裸 PCM 按示例的 44.1 kHz 双声道 16 位处理。没有模型时，无参数运行只验证预处理。

## 使用独立的 whisper-cli

若已在本机准备 `whisper-cli` 和本地 ggml 模型，可使用独立进程转写。此命令不需要把本机动态库加载进 JVM，原有双参数 JNA 路径和无参数预处理保持可用。多语言模型可参见 [whisper.cpp 模型说明](https://github.com/ggml-org/whisper.cpp/blob/master/models/README.md) 和 [tiny 文件校验信息](https://huggingface.co/ggerganov/whisper.cpp/blob/main/ggml-tiny.bin)。模型需自行预置，程序不会自动下载。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-asr -am verify
jar=ddd4j-ai-samples/ddd4j-ai-sample-asr/target/ddd4j-ai-sample-asr.jar
java -jar "$jar" --cli /opt/homebrew/bin/whisper-cli ./models/ggml-tiny.bin ./voice.wav
```

成功时只打印转写文本。程序使用本地 CPU 和自动语种检测，实际结果可能存在同音字、简繁体和标点差异。调用前请确认程序和模型来自可信位置，两条路径都应由应用配置提供，不能接受模型或外部请求指定的可执行文件。

- 提供本地普通 WAV，文件上限 16 MiB、最长 120 秒。采样率 8 至 48 kHz，单声道或双声道，8、16 或 24 位 PCM。CLI 示例会转为 16 kHz 单声道、16 位 PCM，并在每次调用结束后删除临时 WAV。
- [WhisperCliAsrService](../../ddd4j-ai-extensions/ddd4j-ai-extension-asr/src/main/java/io/ddd4j/ai/extension/asr/service/impl/WhisperCliAsrService.java) 实现 `AsrService`。无格式参数的 `transcribe(File)` 只接受 WAV。有格式参数的两个重载对裸 PCM 使用指定的格式，检测到 WAV 头时优先读取文件中的参数。
- 每次识别启动一个独立进程，超时 90 秒，标准输出最多 64 KiB。程序不会把 stderr 混入转写内容。超时、输出超限、空结果或非零退出码均上报失败。不在 CLI 和 JNA 之间自动重试。
- 用 `java -jar "$jar" --cli whisper-cli ./models/ggml-tiny.bin ./voice.wav` 可验证相对可执行文件路径被拒绝。自动测试覆盖 PCM 转换、WAV 格式优先级、超时清理、输出超限和子进程失败，实际识别还需要上述本地程序、模型和录音。
