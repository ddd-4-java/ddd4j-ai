# 文生图并保存 PNG

[示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/image/ImageApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在仓库根目录执行。运行前通过环境或密钥管理器注入 `OPENAI_API_KEY`。真实请求会向指定服务发送提示词并可能产生费用。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-image -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-image/target/ddd4j-ai-sample-image.jar
java -jar "$jar" "晨光下的竹林山道，水彩插画" bamboo.png
```

默认使用 `OPENAI_IMAGE_BASE_URL=https://api.openai.com/v1` 和 `OPENAI_IMAGE_MODEL=gpt-image-1`。切换兼容服务时请指定可信的 API 根路径和对应密钥，服务地址需使用 HTTPS，仅本机回环允许 HTTP。禁止地址携带凭据或查询参数。

[ImageSample](src/main/java/io/ddd4j/ai/samples/image/ImageSample.java) 将描述作为 `ImagePrompt` 交给 Spring AI `OpenAiImageModel`。每次请求生成一张 1024×1024 图片，超时三分钟，关闭 SDK 自动重试。成功后打印新文件路径。可打开 PNG 核对构图、内容和尺寸。

- 提示词最长 4096 个字符，文件名必须以 `.png` 结尾，父目录需要存在且可写。重复执行同一条命令应在请求前非零退出，原文件保持不变。
- 请求返回空结果、URL、损坏的 Base64、无法解码的 PNG、超过 16 MiB 或 1600 万像素的图片时会失败，不下载外部地址。兼容服务需要返回 `data[0].b64_json`。
- 缺少密钥时启动失败。若已向服务发出请求后超时，请核对服务侧记录再决定是否重试。

构建会验证输出内容、地址限制和重复文件保护。打包 OCR、Vision、Image、TTS 后可执行 `python3 -B scripts/verify_media.py --contract`。脚本在本机验证打包后 JAR 的图像请求、PNG 字节和重复运行行为，不使用真实密钥。
