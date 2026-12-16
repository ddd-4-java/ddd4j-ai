# 分句、音色与语音合成

[示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/tts/TtsApplication.java) · [项目依赖](pom.xml)

在仓库根目录使用 JDK 21 构建。下面两个命令都可以离线运行。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-tts -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-tts/target/ddd4j-ai-sample-tts.jar
java -jar "$jar"
java -jar "$jar" --voices
```

无参数依次打印分句结果，包括“订单已确认”和“送达”。`--voices` 展示普通话、英语的常用 Edge 音色示例。服务可用音色以实际合成结果为准。

## macOS 本地合成 AIFF

希望文本留在本机时，显式指定 `--say` 并通过标准输入传入 UTF-8 文本，最后一个参数是本机音色名，省略时采用系统默认语音。可以先用 `/usr/bin/say -v '?'` 查看本机可用音色。

```sh
printf '%s' '订单已确认，预计明天下午送达。' | java -jar "$jar" --say notice.aiff Tingting
printf '%s' 'Hello, your order is confirmed.' | java -jar "$jar" --say order.aiff
```

[LocalSayTtsService](../../ddd4j-ai-extensions/ddd4j-ai-extension-tts/src/main/java/io/ddd4j/ai/extension/tts/service/impl/LocalSayTtsService.java)
只调用 `/usr/bin/say`，固定要求 AIFF，合成后删除临时文件。读取上限 4096 字节，正文最长 1024 字符，禁止内嵌朗读命令。单次合成超时 45 秒，文件上限 32 MiB。已有输出文件、平台缺少该命令、参数不合法或结果没有音频帧均会失败，不会把文本转发给 Edge。macOS 上的本地测试会实际生成默认语音并校验 AIFF 类型和帧数。

## Edge 在线合成 MP3

以下命令将文本发送给在线 Edge 服务，请仅使用获准的脱敏文本。每次需要一个尚不存在的输出路径。

```sh
java -jar "$jar" "订单已确认" order.mp3
java -jar "$jar" "订单已确认，预计明天下午送达。" notice.mp3 zh-CN-YunxiNeural 10 -5 8
java -jar "$jar" "Your order has shipped." shipped.mp3 en-US-JennyNeural -10
```

| 位置 | 参数 | 取值 |
| --- | --- | --- |
| 1、2 | 文本、新 MP3 路径 | 必填，文本最多 4096 个字符 |
| 3 | 音色 shortName | 默认 `zh-CN-XiaoxiaoNeural` |
| 4 | 语速百分比增量 | 整数 -99 到 100，默认 0 |
| 5 | 音量百分比增量 | 整数 -100 到 100，默认 0 |
| 6 | 音高赫兹增量 | 整数 -100 到 100，默认 0 |

成功时打印新建文件路径。用播放器核对语音内容、音色和语速。已有文件、非法参数、空音频和缺少 MP3 帧头或 ID3 的结果都会失败。重复执行同一条命令不会覆盖原文件，使用超范围参数可离线检查拒绝行为。

```sh
java -jar "$jar" "示例" invalid.mp3 zh-CN-YunxiNeural 999
```

## 在应用中复用

[TtsSample](src/main/java/io/ddd4j/ai/samples/tts/TtsSample.java) 通过统一的 `TtsService` 合成完整音频、流式接收或保存 MP3、AIFF。Edge 和本机 say 都使用单元素流。[TtsPipelineSample](src/main/java/io/ddd4j/ai/samples/tts/TtsPipelineSample.java) 演示按后端路由、桥接智能体增量和采集指标。示例依赖 `agentscope-core` 以编译事件桥接，无需启动完整智能体。

在使用 TTS 自动配置的 Spring Boot 应用中，可设置 `ddd4j.ai.tts.edge.default-voice`、`rate-percent`、`volume-percent`、`pitch-hz`，三个增量与上表相同。命令行示例直接用位置参数创建 Edge 服务。DashScope 的音色和实时连接配置独立，见 [TTS 扩展](../../ddd4j-ai-extensions/ddd4j-ai-extension-tts/README.md)。

构建会用本地 SDK 契约测试核对传入的文本、音色全名、语言区域、语速、音量和音高，并验证文件保护。打包 OCR、Vision、Image、TTS 后可执行 `python3 -B scripts/verify_media.py --contract`。该脚本不访问 Edge，音质与可用性需要实际联机验收。
