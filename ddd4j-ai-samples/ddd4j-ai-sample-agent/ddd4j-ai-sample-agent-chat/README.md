# Chat 订单与酒店助手

[返回智能体目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/agent/chat/ChatApplication.java) · [配置](src/main/resources/application.properties)

在仓库根目录使用 JDK 21。下例假设本机 Ollama 正在运行且有 `qwen3:4b-instruct`。其他推理服务见[模型配置](../README.md)。

```sh
./mvnw -pl :ddd4j-ai-sample-agent-chat -am package
export LLM_BASE_URL=http://127.0.0.1:11434
export LLM_MODEL_NAME=qwen3:4b-instruct
app=ddd4j-ai-samples/ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-chat
java -jar "$app/target/ddd4j-ai-sample-agent-chat.jar"
```

打开 [http://127.0.0.1:18081/](http://127.0.0.1:18081/)。工作区根目录默认是 `~/.ddd4j-ai`，可用 `AGENT_HOME` 指向独立目录。只使用适合发给模型的资料。

## 一次有依据的订单追问

1. 输入“查询订单 DDD20260001，告诉我最新物流状态和该仓的发货规则”。订单、物流、时效分别由 `query_order`、`query_logistics` 和 `search_shipping_policy` 查询。打开工具详情，应能核对物流号 SF-217、南京中转和杭州仓付款后 48 小时内发货的规则。
2. 在原会话追问“刚才的订单号是什么”，再新建会话问同样的问题，核对第二个会话没有收到前一个会话的消息。
3. 尝试 DDD20260002。该订单是预售，暂无物流号。若模型承诺具体送达日期，检查执行记录有无对应依据。

[OrderTools](src/main/java/io/ddd4j/ai/samples/agent/chat/OrderTools.java) 使用包内[示例订单](src/main/resources/orders.properties)。订单数据可复现，实际工具选择、参数和最终回答由模型产生。该应用没有写入订单、退款或发货权限。

## 酒店模式

停止默认订单示例后用相同模型配置启动酒店模式。两个场景的会话、前端历史及模型工具目录互相隔离。只有酒店场景可用以下五个只读工具。

```sh
CHAT_SCENE=hotel java -jar "$app/target/ddd4j-ai-sample-agent-chat.jar"
```

依次问“帮我找北京有游泳池的酒店”“控制在 500 元以内”“评分至少 4.5”“哪家适合带孩子”。在[原创酒店样例](../shared/resources/sample-hotels.json)中，前三轮应依次命中 5、3、2 家。最后两家是玉泉小院和白桦庭酒店，前者有儿童乐园和亲子房。打开工具输入和酒店卡片核对理由。卡片上的详情按钮会把问题放入输入框，确认后再发送。

| 工具 | 输入及规则 |
| --- | --- |
| `search_hotels` | `criteria` 对象可含 `city`、`type`、`minPrice`、`maxPrice`、`minRating`、`maxRating`、`subway`、`facilities`、`reset`。价格和评分是闭区间，未知价格在提供价格条件时排除。类型必须一致。 |
| `get_hotel_detail` | `id` 为检索结果的数字编号。卡片展示地址、地铁、价格、评分和设施。 |
| `compare_hotels` | `ids` 传 2 至 5 个不同编号，已有条件时再次检查。 |
| `find_near_subway` | `station` 匹配地铁信息，不推测距离。 |
| `search_by_facilities` | `facilities` 传字符串数组，每项都要匹配。“游泳池”可匹配室内或室外游泳池。 |

同一会话追加设施并覆盖新提供的字段。用户明确重查时传 `reset=true`。无命中时返回空数组，不擅自放宽条件。按评分降序、编号升序返回前八张卡片及完整命中数。最近 256 个会话在进程内保留条件，重启或被移出缓存后应重新传齐条件。模型自行理解用户意图，不能保证每次主动选用相同的工具。

### 可选本地资料

[HotelRepository](../shared/java/io/ddd4j/ai/samples/agent/hotel/HotelRepository.java) 可读取已获授权的本地 `spring-ai-project-hotel-recommend/src/main/resources/hotel.json`，文件应为不超过 8 MiB 的普通 JSON 数组，包含 1 至 10000 个不同的酒店编号。工具不会向模型返回电话字段。资料仅在启动时按配置加载，原文件不在仓库内。运行前确认所选模型可接收相关酒店资料。

```sh
export HOTEL_DATA_PATH=/path/to/spring-ai-examples/spring-ai-project-hotel-recommend/src/main/resources/hotel.json
CHAT_SCENE=hotel java -jar "$app/target/ddd4j-ai-sample-agent-chat.jar"
```

若要仅在本机复核上述 1133 条快照，可在设置路径后运行 `./mvnw -B -nsu -ntp -DskipTests=false -pl :ddd4j-ai-sample-agent-chat -am -Dtest=HotelToolsTest -Dsurefire.failIfNoSpecifiedTests=false test`。该测试按规则独立计算，泳池 154 家，叠加有效价格不超过 500 元为 13 家。不限设施时该价格条件为 619 家，400 至 500 元为 130 家，再限制评分至少 4.5 时为 47 家。对其他数据集不沿用这些快照断言。
