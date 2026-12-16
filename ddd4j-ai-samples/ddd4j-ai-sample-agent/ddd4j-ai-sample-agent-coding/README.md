# Coding Java 代码修复

[返回智能体目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/agent/coding/CodingAgentApplication.java) · [配置](src/main/resources/application.properties)

在仓库根目录使用 JDK 21。下例假设本机 Ollama 正在运行且有 `qwen3:4b-instruct`。其他推理服务见[模型配置](../README.md)。

```sh
./mvnw -pl :ddd4j-ai-sample-agent-coding -am package
export LLM_BASE_URL=http://127.0.0.1:11434
export LLM_MODEL_NAME=qwen3:4b-instruct
app=ddd4j-ai-samples/ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-coding
java -jar "$app/target/ddd4j-ai-sample-agent-coding.jar"
```

打开 [http://127.0.0.1:18082/](http://127.0.0.1:18082/)。工作区根目录默认是 `~/.ddd4j-ai`，可用 `AGENT_HOME` 指向独立目录。只使用适合发给模型的资料。

## 从模型生成的补丁到实际测试

1. 首次启动将 [PriceCalculator.java](src/main/resources/fixture/PriceCalculator.java) 复制到 `coding/workspace/`，保留已有文件。[测试](src/main/resources/fixture/PriceCalculatorTest.java) 从包内读取。先问“读取代码和测试，记录金额精度问题”，再让智能体列出意见。评审意见按会话保存在进程内。
2. 输入“请读取 PriceCalculator.java 和 PriceCalculatorTest.java，修复金额精度问题并提交一份替换预览，请使用 BigDecimal.valueOf 精确计算，保留 double 类型的返回值。”检查 `read_file`、`propose_patch` 和第二次独立模型评审的结果。独立评审复用同一真实模型，使用全新会话和空工具集，意见供用户判断。
3. 检查差异，确认前准备 Docker 和镜像。用户可以取消。批准将编译和执行模型生成的 Java，请只接受已检查的改动。

```sh
docker pull eclipse-temurin:21-jdk-alpine
```

[TestAgent](src/main/java/io/ddd4j/ai/samples/agent/coding/TestAgent.java) 分别验证原版和候选版。容器禁用网络，不挂载宿主目录，以非特权用户在临时目录运行固定命令。新鲜工作区通常为原版失败，候选版四个断言通过。编译失败、断言失败、镜像缺失、超时、源码过期均不替换原文件。通过后对比工作区源码和页面结果。再次体验原始缺陷可换新的 `AGENT_HOME`。

仅限演示文件。不接收任意 shell 命令，不触碰当前 Git 仓库或发布评论。四个用例只验证演示金额计算，不能证明任意补丁的安全性或正确性。

## 切换编码任务

停止当前应用后指定 `CODING_TASK`。每次仅暴露所选任务的原文件和类路径中的验收资料。默认不设置时沿用原金额示例的 `coding/workspace/`，显式选择时位于 `coding/<任务名>/workspace/`。无需访问本地业务仓库。

```sh
CODING_TASK=feature java -jar "$app/target/ddd4j-ai-sample-agent-coding.jar"
```

| 配置值 | 模型需要完成的工作 | 独立验收 |
| --- | --- | --- |
| `bugfix` | 修复 PriceCalculator 精度 | 预设金额边界原版失败，候选版四项通过 |
| `feature` | 实现 OrderDiscount 满减 | 非正数、门槛前、倍数、封顶四项 |
| `test` | 在 BoundaryCases 中补充免运费测试 | 必须覆盖 99、100、101，正确实现通过并检出错误门槛。容器启用 Java 断言 |
| `review` | 阅读 ImportReader，按行记录原因与建议 | 不注册补丁工具。列表按固定样例的文件、位置和关键词核对两类问题，评分仅用于本示例 |
| `refactor` | 将 ShippingPolicy 的复杂判断抽取成方法 | 四种会员与地区组合逐一遍历金额，原版和候选结果均与规则一致，候选还需声明辅助方法 |
| `diagnose` | 结合 stacktrace.txt 定位 QuantityParser 的异常并提出补丁 | 原版复现异常，修复后核对无效值、空值、前后空格和负数 |

点击应用给出的第一个问题，核对独立评审、人工预览和执行结果。包内 [fixture](src/main/resources/fixture) 的验收套件不从工作区读取，同名工作区文件不会影响判定。生成的测试也属于候选源码。成功后才原子替换，审批失效、文件变化或候选未通过时重新提出建议。隔离容器和样例断言不能保证任意生成代码的安全性，执行前仔细核对建议。

准备好上述本地镜像后，可用 `AGENT_DOCKER_TESTS=true ./mvnw -B -nsu -ntp -DskipTests=false -pl :ddd4j-ai-sample-agent-coding -am -Dtest=CodingToolsTest,CodingTasksTest,CodingDockerTest -Dsurefire.failIfNoSpecifiedTests=false test` 在临时工作区验证固定样例。真实模型验收见[上级目录](../README.md)。
