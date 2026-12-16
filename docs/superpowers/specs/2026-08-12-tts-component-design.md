# TTS 文本转语音组件设计

- 日期：2026-08-12
- 作者：ddd4j
- 状态：已实施（2026-08-25 组件补全批次）
- 范围：`ddd4j-ai-extension-tts` —— 独立文本转语音（免费在线方案）
- 关联文档：整体架构见 `2026-08-07-ddd4j-ai-architecture-design.md`；与 sst 的 Azure TTS 互补

---

## 1. 背景

sst 的 TTS 基于 Azure Cognitive Speech（付费、高质量）。tts 组件规划对接 Edge TTS（`tts-edge-java:1.3.1`），提供 **免费在线**
文本转语音，满足低成本/非关键场景，与 sst 的 Azure TTS 形成付费/免费互补。

## 2. 目标

- 集成 tts-edge-java 1.3.1 提供免费在线 TTS。
- 提供音色管理（多语种/多音色）。
- 预留流式合成扩展。

### 非目标

- 不替代 sst 的 Azure TTS（二者并存，业务按质量/成本选）。
- 不实现离线 TTS。

## 3. 关键决策（建议）

| #  | 决策候选                               | 理由                  |
|----|----------------------------------------|-----------------------|
| T1 | 对接 tts-edge-java 1.3.1（BOM 已声明） | 免费、多语种          |
| T2 | 端口接口与 sst TTS 语义对齐            | 业务可平滑切换        |
| T3 | 音色枚举可配置                         | Edge TTS 音色频繁更新 |

## 4. 总体架构

```
业务 → TtsService（端口）→ impl/EdgeTtsService → tts-edge-java
```

## 5. 接口方向

- `TtsService`：`synth(String text, String voice)` → `byte[]`（音频）；`synthStream(...)`。

## 6. 模块落点

```
ddd4j-ai-extension-tts/src/main/java/io/ddd4j/ai/cmpt/tts
├── dto/vo/enums/ (VoiceEnum)
├── properties/ (EdgeTtsProperties: 默认音色/格式)
├── service/TtsService.java
└── service/impl/EdgeTtsService.java
```

## 7. 依赖

- tts-edge-java 1.3.1（`tts-edge-java.version`）

## 8. 测试策略

- 端口契约测试；样例文本合成冒烟（需网络）；音色枚举有效性校验。

## 示例接入与验收（2026-12-16）

[语音示例](../../../ddd4j-ai-samples/ddd4j-ai-sample-tts/README.md) 支持音色、语速、音量和音高。Edge 使用受限参数，网络可用性由调用者承担。macOS 可显式使用 `LocalSayTtsService`，通过标准输入把文本交给本机 say，验证进程状态、超时、输出大小与 AIFF 格式。临时文件在调用后清理。综合场景默认选择 say，使用 Edge 须显式选择并接受文本外发。输出文件只允许新建。

## 3.0.x 的 DashScope 适配（2026-12-16）

DashScope SDK 3.0.1 的通用实时会话直接提交音频缓冲，Qwen 实时语音合成需要提交文本缓冲。
保留现有业务接口和 SDK 自带的 Qwen 专用客户端，将 `legacy_2x` 类型限于包内适配器和适配测试。
该兼容包已标记废弃，下一次升级需复核专用客户端是否迁移。

先连接再配置音色。配置音色时选择手动提交模式，与现有 `appendText → commit → finish` 一致。
缺省音色保留服务端默认值。握手期间的取消须使这次连接失效，握手返回后关闭连接，禁止继续配置或发送文本。
验证事件转发、连接失败及中断、关闭幂等性和语音流的异步完成顺序。
