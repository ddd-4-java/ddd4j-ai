# 仓库与酒店业务中的提示词和事实核查

[返回示例目录](../README.md) · [源码](src/main/java/io/ddd4j/ai/samples/prompt/) · [项目依赖](pom.xml)

需启动 Ollama。可通过 OLLAMA_BASE_URL 指定模型地址。 在仓库根目录使用 JDK 21。

```sh
./mvnw -pl :ddd4j-ai-sample-prompt -am -DskipTests=false package
jar=ddd4j-ai-samples/ddd4j-ai-sample-prompt/target/ddd4j-ai-sample-prompt.jar
export OLLAMA_CHAT_MODEL=qwen3:4b-instruct
java -jar "$jar" template "订单 E-21 付款后多久发货？"
java -jar "$jar" role
java -jar "$jar" few-shot
java -jar "$jar" structured
java -jar "$jar" advisor
java -jar "$jar" evaluate
OLLAMA_CHAT_MODEL=bespoke-minicheck java -jar "$jar" fact "E-21 在 24 小时内发货。"
```

| 模式 | 核对内容 |
| --- | --- |
| `template` | 从 [customer-service.st](src/main/resources/prompts/customer-service.st) 加载模板，分别绑定问题和规则。 |
| `order`、`hotel`、`summary` | 使用[独立模板](src/main/resources/prompts/)做订单分析、酒店筛选、资料摘要。酒店任务只能在给定候选内回答，实际查询见酒店智能体。 |
| `judge` | 使用当前对话模型和事实核查模板对照原文与主张。`java -jar "$jar" judge "E-21 的发货时效为 48 小时"` 应得到 true，改为 24 小时应得到 false。 |
| `role` | 使用独立的系统消息限定客服角色，用户问题保留在用户消息里。 |
| `few-shot` | 先提供 A-15 的抽取示范，再抽取固定规则中的 E-21 和 48。 |
| `structured` | 用 BeanOutputConverter 构造格式说明并反序列化到 Java 类，校验订单与时效，预期为 `E-21 48 小时`。 |
| `advisor` | 请求端追加依据不足的处理规则，响应端拒绝空回答。 |
| `evaluate` | 同一个问题分别直接提问、附材料提问。是否包含 48 小时只是一条可复算的检查。 |
| `fact` | 使用 FactCheckingEvaluator 与单独准备的 bespoke-minicheck 核查给定断言。资料写明 48 小时，24 小时的主张应判为 false。 |

`few-shot` 和 `structured` 使用固定的抽取材料。模板、角色、Advisor 和对比模式接受第二个参数作为问题。模型回答可能变化。`fact` 需要与评估器匹配的模型。两个核查模式均把原文作为 Document 放入 EvaluationRequest 的 dataList，主张放入 responseContent。`verify_foundation.py --contract` 验证评估请求与否定响应，不能证明模型判定的准确率。
