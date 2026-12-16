# 本地文档提取、视觉 OCR 和发票校验

[示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/ocr/OcrApplication.java) · [任务定义](src/main/java/io/ddd4j/ai/samples/ocr/OcrProfile.java) · [项目依赖](pom.xml)

使用 JDK 21，在仓库根目录执行。

```sh
./mvnw -B -ntp -nsu -DskipTests=false -pl :ddd4j-ai-sample-ocr -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-ocr/target/ddd4j-ai-sample-ocr.jar
java -jar "$jar"
java -jar "$jar" ./report.pdf
```

无参数时用 Tika 提取内置 HTML 中的 `Order 217`。单个路径参数让 PDFBox 提取不超过 32 MiB 的普通 PDF 文件的文字层。两个命令均在本地运行，不访问模型，纯扫描件可能没有文字层。文档结构解析另见 [Document](../ddd4j-ai-sample-document/README.md)。

## 四种视觉模型

准备可通过 Ollama 访问的模型。下表给出的名称与参考工程使用的配置一致，请先确认服务端实际提供的模型标识。模型部署名称不同时，可在单条命令前设置 `OLLAMA_OCR_MODEL=部署名称`。第一个参数仍用于选择任务指令。

| 第一参数 | 默认模型 | 第二参数及用途 |
| --- | --- | --- |
| `paddleocr` | `MedAIBase/PaddleOCR-VL` | `text` 文字、`table` 表格、`formula` 公式、`chart` 图表、`markdown` 文档 |
| `deepseek` | `deepseek-ai/DeepSeek-OCR-2` | `document` 整页、`layout` 版面、`markdown` 文档、`text` 文字、`table` 表格、`formula` 公式 |
| `glm` | `glm-ocr` | `text` 文字、`fields` 关键字段、`chart` 图表、`table` 表格、`formula` 公式 |
| `qianfan` | `baidu/Qianfan-OCR` | `json` 整页结构、`layout` 版面、`table` 表格、`fields` 关键字段、`chart` 图表、`markdown` 文档、`invoice` 发票 |

```sh
export OLLAMA_BASE_URL=http://localhost:11434
java -jar "$jar" paddleocr formula ./equation.png
java -jar "$jar" deepseek layout ./scan.jpg
java -jar "$jar" glm fields ./receipt.png
java -jar "$jar" qianfan table ./table.png
java -jar "$jar" qianfan invoice ./invoice.png
```

第三参数是单张本地 PNG 或 JPEG，限普通文件、8 MiB、1600 万像素。扫描件请使用页面图片。命令会将原图发给指定模型，并把识别结果输出到终端，演示请使用脱敏材料。对比多张图片见 [Vision](../ddd4j-ai-sample-vision/README.md)。

## 发票与错误校验

`fields` 和 `json` 要求返回一个非空 JSON 对象，拒绝重复键或附加说明。`invoice` 额外校验正金额报销票据，成功后输出 [Invoice](../../ddd4j-ai-extensions/ddd4j-ai-extension-ocr/src/main/java/io/ddd4j/ai/extension/ocr/service/Invoice.java) 对象的 JSON。下面是字段格式示例。

```json
{"invoiceNumber":"000123","seller":"示例文具店","amount":12.30,"date":"2024-02-29"}
```

票号和销售方均为非空字符串。金额以元计，必须为正、整数不超过 12 位、小数不超过 2 位。日期必须真实存在且不晚于当天。校验仅用于消除格式和取值错误，报销前仍需人工核对原件与真实性。红字发票超出这个示例的范围。

```sh
java -jar "$jar" glm document ./scan.png
java -jar "$jar" qianfan invoice ./README.md
```

不支持的任务组合、伪图片、空输出或无效字段都会非零退出。构建会验证上表全部模式、非法日期、金额精度和重复字段。打包 OCR、Vision、Image、TTS 后执行 `python3 -B scripts/verify_media.py --contract`，本地回环服务会检查四个模型标识、图文请求和票据输出。识别准确率需用真实模型另验。
