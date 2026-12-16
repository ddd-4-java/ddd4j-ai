# ddd4j-ai-samples 集成示例完善计划

## 目标

从"每个组件一个独立 Sample"升级为"7 个集成场景 + 13 个基础组件示例共存"，每个场景串联多个组件，展示真实业务能力。

## 7 个集成场景

| # | 目录                  | 组件串联                                     | 关键方法                               |
|---|-----------------------|----------------------------------------------|----------------------------------------|
| 1 | `chat-memory-sse/`    | chat + memory                                | `multiTurn()`/`streamFlux()`           |
| 2 | `rag-pipeline/`       | document + embedding + vectordb + rag + chat | `ingestDocument()`/`askWithRag()`      |
| 3 | `smart-agent/`        | agent + document + rag + mcp                 | `run()`/`runWithKnowledge()`           |
| 4 | `knowledge-base/`     | document + embedding + vectordb + rag        | `ingestFile()`/`search()`              |
| 5 | `multi-model-router/` | router + chat                                | `route()`/`routeStream()`              |
| 6 | `doc-understanding/`  | document + ocr + chat + agent                | `askAboutPdf()`/`extractAndAsk()`      |
| 7 | `orchestration/`      | flow + agent + router                        | `runSequentialFlow()`/`runAgentNode()` |

## 约束

- samples pom 补 document 依赖
- 每个 Sample 是 `@Component`，通过构造器注入多个端口接口
- SSE 流式由方法返回 `Flux<String>`（HTTP 端点由 sample-app 或用户业务代码提供）
- 不引入新第三方依赖
- 提交到 feature/2.0.x → cherry-pick 1.0.x

## 验证

- `./mvnw -pl ddd4j-ai-samples compile` 编译通过
- 全量 reactor `clean test` BUILD SUCCESS

## 2026-12-16 全量扩展示例

本轮按[架构设计](../specs/2026-08-07-ddd4j-ai-architecture-design.md)增量验收。先校验场景和输入约束，再进行模块打包与端到端验证。保留原有验证门禁。

- [x] 基础示例、结构化输出、文档向量化、知识来源与过滤
- [x] 四个智能体业务扩展与会话、授权、隔离验收
- [x] 多模态、语音、图像、向量后端和综合场景
- [x] MCP 独立运行与指标追踪
- [x] 全仓构建、契约、真实服务和交付边界记录

### 本地验收记录

- JDK 21 下按仓库必跑分组执行 Maven `verify`，51 个模块成功。501 项中通过 499 项，失败和错误均为 0。Whisper 缺少 JNA 原生库、Edge 在线服务测试按原有条件各跳过一项。Docker 数据分区已满，末次复验仅在临时副本的测试输出中给数据库容器挂载内存卷，未改变源码和断言。
- `scripts/verify_samples.py` 覆盖 27 个可执行应用的本地契约。逐个检查启动类及依赖隔离。四个智能体在本地 Qwen3 4B 上连续通过 12 个业务场景，并验证了定时执行。浏览器使用契约服务，在三种尺寸检查四个页面。
- 本地语音链路实测从录音转写、智能体和跨进程 MCP 查询到合成文件。Qwen3-VL 识别票据，重复编号被拒绝。通用事实核查、检索与重排、Prometheus 指标均有实际运行结果。
- 17 个外部向量后端分别构建通过。PGVector 与 Redis 实测了租户过滤、检索和删除。PostgresML 验证了组合构建和扩展缺失时的失败路径，未验证安装扩展后的正常查询。
- 仓库单列的四个 Ollama 容器用例因 Docker 分区无可用空间未完成。文生图、OTLP、专用事实核查和四种 OCR 配置完成契约检查，尚未逐一连接原厂服务。未运行远程 CI。
