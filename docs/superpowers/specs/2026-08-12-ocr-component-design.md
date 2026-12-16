# OCR 文档/图像识别组件设计

- 日期：2026-08-12
- 作者：ddd4j
- 状态：已实施（2026-08-25 组件补全批次）
- 范围：`ddd4j-ai-extension-ocr` —— 文档/图像文字识别
- 关联文档：整体架构见 `2026-08-07-ddd4j-ai-architecture-design.md`；可接入 rag 作为文档摄取前置

---

## 1. 背景

OCR 是知识库（RAG）摄取非结构化文档（PDF、Office、图像）的前置能力。ocr 组件规划对接 Apache PDFBox（PDF 文本提取）、Apache
Tika（多格式文档解析），并预留图像 OCR 扩展（Azure Vision / Tesseract）。

## 2. 目标

- 提供 PDF 文本提取（PDFBox）。
- 提供多格式文档解析（Tika：doc/docx/xls/xlsx 等）。
- 预留图像 OCR 扩展点。
- 输出统一 `Document` 结构，便于接入 rag 摄取管道。

### 非目标

- 不实现向量嵌入/检索（交 vectordb/rag）。
- 不内置图像模型训练。

## 3. 关键决策（建议）

| #  | 决策候选                                          | 理由                            |
|----|---------------------------------------------------|---------------------------------|
| O1 | PDF 走 PDFBox、Office/其他走 Tika                 | 各取所长                        |
| O2 | 端口接口统一 `OcrService.parse(...)` → `Document` | 与 rag 解耦                     |
| O3 | 图像 OCR 以扩展点暴露，默认不绑定模型             | 按需引入 Azure Vision/Tesseract |

## 4. 总体架构

```
rag/业务 → OcrService（端口）→ impl/{PdfBox, Tika, Image}Parser → Document
```

## 5. 接口方向

- `OcrService`：`parse(InputStream, format)` → `List<Document>`（支持分页/分块）。

## 6. 模块落点

```
ddd4j-ai-extension-ocr/src/main/java/io/ddd4j/ai/cmpt/ocr
├── properties/ (OcrProperties: 图像 OCR 提供方)
├── service/OcrService.java
└── service/impl/{PdfBox, Tika, Image}Parser.java
```

## 7. 依赖

> ⚠️ **待引入依赖**：README 历史版本表列出 `Apache PDFBox 3.0.5` 与 `Apache Tika BOM 3.2.2`，但
> `ddd4j-ai-dependencies/pom.xml` **当前未直接声明**。实施前需确认：
> - 是否经 `ddd4j-boot-dependencies` 间接提供；
> - 若未提供，需在本组件 pom 或 `ddd4j-ai-dependencies` 补声明版本。

实施 Task 第一步即为依赖落地，详见 `2026-08-12-ddd4j-ai-v1x-rag-agent-mcp-ocr.md`。

## 8. 测试策略

- 各 Parser 对样例文档解析单测；大 PDF 分页/分块正确性；格式自动识别测试。

## 示例接入与验收（2026-12-16）

[本机文档读取](../../../ddd4j-ai-samples/ddd4j-ai-sample-document/README.md) 保持已有 DocumentReader 能力，PDFBox 和 Tika 文本层提取照常工作。显式选择视觉模型后，通过 `VisionOcrService` 将本地图片作为 Media 与问题一起发送给 ChatModel。图片必须为普通 PNG 或 JPEG 文件，每张不超过 8 MiB 和 1600 万像素，每个请求最多四张。拒绝链接、截断、过滤和非文本结果。

[OCR](../../../ddd4j-ai-samples/ddd4j-ai-sample-ocr/README.md) 将模型与任务组合限制在四套提示词清单中，JSON 请求明确指定结构化输出，金额、日期和单号由 Java 校验。多张票据逐张识别、按编号拒绝重复、以 BigDecimal 精确求和。[Vision](../../../ddd4j-ai-samples/ddd4j-ai-sample-vision/README.md) 支持理解与多图比较。[Image](../../../ddd4j-ai-samples/ddd4j-ai-sample-image/README.md) 独立调用图像生成接口，需用户配置端点与凭据，注意计费。
