# Data 经营数据分析

[返回智能体目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/agent/data/DataApplication.java) · [配置](src/main/resources/application.properties)

在仓库根目录使用 JDK 21。下例假设本机 Ollama 正在运行且有 `qwen3:4b-instruct`。其他推理服务见[模型配置](../README.md)。

```sh
./mvnw -pl :ddd4j-ai-sample-agent-data -am package
export LLM_BASE_URL=http://127.0.0.1:11434
export LLM_MODEL_NAME=qwen3:4b-instruct
app=ddd4j-ai-samples/ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-data
java -jar "$app/target/ddd4j-ai-sample-agent-data.jar"
```

打开 [http://127.0.0.1:18083/](http://127.0.0.1:18083/)。工作区根目录默认是 `~/.ddd4j-ai`，可用 `AGENT_HOME` 指向独立目录。只使用适合发给模型的资料。

## 核对查询和图表

先问“有哪些数据表？查看订单表的结构和样本”，再问“请按商品统计销售额和退款率，生成对比图。请用实际查询结果回答”。点击 `run_sql_preview` 核对参数、实际 SQL 和结果。表格与 ECharts 使用相同的查询结果，页面刷新后可从本机历史恢复图表。

| 商品 | 销售额（元） | 退款额（元） | 退款率 |
| --- | ---: | ---: | ---: |
| 键盘 | 480 | 60 | 12.5% |
| 鼠标 | 260 | 10 | 3.85% |

退款率用退款额合计除以销售额合计，分母为零时查询返回空值。再按月份或仓库提问，比较分组结果。

[DataAgentToolkit](src/main/java/io/ddd4j/ai/samples/agent/data/DataAgentToolkit.java) 实际查询[七个样例 CSV](src/main/resources/data)。`list_data_sources` 展示目录，`describe_table` 返回前三行和字段，`run_sql_preview` 在独立 H2 内存连接中对订单执行固定的 SELECT。单维入口接受 `product`、`month` 和 `warehouse` 三种分组。所有统计查询超时 3 秒，上限 50 行。无业务库凭据、任意 SQL 输入或写入接口。

## 多维计划和追问

请模型调用 `run_query_plan` 统计 2026 年 10 月两种商品的销售额和退款率，并按退款率降序排列。可以在执行记录中检查实际的 `plan` 对象。

```json
{
  "dataset": "orders",
  "dimensions": ["product", "month"],
  "metrics": ["sales_amount", "refund_rate"],
  "filters": [{"field": "month", "operator": "EQ", "value": "2026-10"}],
  "sort": [{"field": "refund_rate", "direction": "DESC"}],
  "limit": 10,
  "chart": "bar"
}
```

第一行应为键盘 160 元、退款率 25%。再问“只将上次结果换成折线图”，`redraw_chart` 直接使用本会话上次成功查询的数据。若要求改成按月汇总，则需要重新传入分组和应保留的筛选条件。最近 256 个会话缓存于本进程，重启后可查看浏览器历史，重新查询后才能继续换图。

| 可分析数据集 | 维度 | 指标 | 额外可过滤字段 |
| --- | --- | --- | --- |
| `orders` | product、month、warehouse | sales_amount、refund_amount、refund_rate、net_income、order_count | amount、refund |
| `hotels` | type、price_band | avg_price、avg_rating、hotel_count | price、rating |

[QueryPlan](src/main/java/io/ddd4j/ai/samples/agent/data/QueryPlan.java) 只允许上表的字段、最多八个过滤条件与四个排序条件。过滤支持 `EQ/NE/GT/LT/GTE/LTE`，排序仅允许已选字段和 `ASC/DESC`，图表选 `bar/line`。筛选值和条数通过 JDBC 参数绑定，模型不能传 SQL、文件地址或外部数据源。无结果时不绘制虚构图表。

- “最近三个月哪些商品的退款率持续上升？”按商品和月份统计 2026 年 9 至 11 月的 `refund_rate`。键盘为 0%、25%、20%，鼠标为 0%、0%、9.09%，两者都没有逐月严格上升。
- “哪个仓库的销售额最高？”按仓库分组，销售额降序，限制一行。杭州仓为 480 元。
- “排除退款订单后，各类商品的实际收入是多少？”用 `refund EQ 0` 和 `net_income`，键盘为 220 元，鼠标为 150 元。只计算净额会保留部分退款订单，含义不同。
- “酒店价格区间和评分有什么关系？”选择 `price_band`、`avg_rating` 和 `hotel_count`。酒店快照沿用 [Chat 的原创样例与可选路径](../ddd4j-ai-sample-agent-chat/README.md)。H2 通过数组参数接收酒店类型、价格和评分，排除未知价格。样例有六条已知价格，不能据此推断因果。
