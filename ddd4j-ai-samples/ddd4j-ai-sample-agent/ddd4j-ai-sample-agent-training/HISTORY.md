# 从授权客服导出到订单 Agent 训练集

[应用和环境准备](README.md) · [导入程序](training/history.py) · [数据转换与分级](training/conversations.py) · [切分与封存](training/corpus.py) · [合成示范](training/history_demo.py)

第二阶段沿用第一阶段的 Chat 订单工具、受限 AgentScope 会话、Qwen3 LoRA 和本机 Ollama。输入是一家租户的离线导出。审核通过后，用户问法和服务风格用于学习，订单状态、物流位置和时限由演示台账提供。全程没有接入生产订单库。

## 1. 先跑一份合成导出

从仓库根目录执行。导入、复核、构建数据集和离线测试只用 Python 3.9+ 标准库。真实训练需要按[第一阶段](README.md)准备 JDK 21、Training JAR、Python 3.13 虚拟环境、基座目录和本机 Ollama。

```sh
M=ddd4j-ai-samples/ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-training
T="$M/training"
WORK="$HOME/ddd4j-order-lab"
ID="history-$(date +%Y%m%d-%H%M%S)"
LAB="$WORK/$ID"
umask 077
python3 -B -m unittest discover -s "$T"
python3 -B "$T/history_demo.py" --output "$LAB/demo"
DATA="$LAB/demo/dataset"
KEY="$LAB/demo/demo.key"
```

[演示程序](training/history_demo.py)只生成固定的虚构会话，在新目录内创建独立随机密钥。它分别导入倒序 CSV 和 JSONL，逐项比对，随后按预定义的演示审核清单修正意图、批准或拒绝。程序没有接收真实文件或批准任意记录的入口。

| 文件 | 可观察结果 |
| --- | --- |
| `export.csv`、`export.jsonl` | 同一批 44 个合成会话，包含追问、补充单号、结尾致谢、跨期重复客户和异常质检信号 |
| `ingest/review.jsonl`、`ingest/summary.json` | 只读证据、建议标签、待复核状态以及各级数量和理由。S 26、A 12、B 3、C 2、D 1 |
| `workbench.jsonl` | [工作台练习](WORKBENCH.md)专用，保留多轮、预售、投诉三条待审，其余使用相同的合成预置决定 |
| `decisions.jsonl` | 对这批合成样本预置的复核结果，拒绝 6 条，另外 38 条接受隔离检查 |
| `dataset/train.jsonl`、`dataset/holdout.jsonl` | 隔离 2 个跨期关联会话，再去除 1 个重复会话，最终训练 24 条、独立评测 11 条 |
| `dataset/manifest.json` | 签名、文件及台账摘要、时间分界、关联组、排除原因、分组数量与意图分布 |

每次示范生成新的密钥，对应的关联码和示例订单分配可能变化。复验同一实验应保留原数据包与原密钥。演示密钥只供合成样本使用。完成此节可直接转至第 4 节。

## 2. 导入获准处理的历史文件

只在具备相应数据使用权限的本机工作目录操作。导入授权、人工复核和训练授权分别确认。原始文件、复核文件、密钥、数据包和模型全部存放在仓库外。请勿提交文件到 Git、上传到远端服务或在命令行传递密钥值。当前实现按批次在内存中组装会话。

支持 UTF-8 或带 BOM 的两种导出。CSV 每条消息一行，会话字段每行一致。JSONL 每行一个会话，`messages` 是消息对象数组。一个文件只允许一个租户，每个会话最多 500 条消息，单条内容最多 8192 个字符。建议用字符串保存编号以保留前导零。

| 字段 | 约定 |
| --- | --- |
| `tenant_id`、`conversation_id`、`customer_id` | 必填。会话与客户关系须稳定。禁止为同一客户的不同会话临时分配不同客户编号 |
| `order_id`、`waybill` | 有业务编号时提供原始编号以匹配用户文本。一个会话单个订单及单个运单，混合多笔业务应先人工梳理 |
| `timestamp` | 消息时间，ISO 8601 且带时区，转换为 UTC 后排序。时间相同按输入顺序保留 |
| `role`、`content` | 用户角色可用 `customer`、`user`、客户、用户。客服角色可用 `agent`、`assistant`、客服。仅接收纯文本 |
| `resolved`、`complaint`、`escalated`、`reopened`、`spam` | 会话级是否解决、投诉、转接、再次咨询、垃圾信息。支持布尔、0/1、缺省。未知解决状态进入待复核 |
| `satisfaction`、`qa_score` | 可选。满意度 1～5，质检 0～100，均为整数 |
| `name`、`customer_name`、`agent_name`、`phone`、`email`、`address`、`id_number` | 可选。用于在消息文本内精确消除已知身份信息，原值不进入复核文件 |

以下两行 CSV 对应一个虚构会话。

```csv
tenant_id,customer_id,conversation_id,order_id,waybill,resolved,satisfaction,qa_score,timestamp,role,content
shop-a,buyer-a,ticket-a,SHOP-001,,true,5,96,2026-08-08T09:00:01+08:00,客户,请查订单SHOP-001的物流和发货时效
shop-a,buyer-a,ticket-a,SHOP-001,,true,5,96,2026-08-08T09:01:26+08:00,客服,您好，包裹已发货
```

对应 JSONL 为一行。

```json
{"tenant_id":"shop-a","customer_id":"buyer-a","conversation_id":"ticket-a","order_id":"SHOP-001","resolved":true,"satisfaction":5,"qa_score":96,"messages":[{"timestamp":"2026-08-08T09:00:01+08:00","role":"客户","content":"请查订单SHOP-001的物流和发货时效"},{"timestamp":"2026-08-08T09:01:26+08:00","role":"客服","content":"您好，包裹已发货"}]}
```

该片段只用于核对格式。单个会话不足以构建两个独立集合。先将已授权文件放在专用目录。首次为同一批历史创建 32 字节随机二进制密钥，已有专用密钥时跳过生成步骤。

```sh
KEY="$WORK/keys/orders.key"
mkdir -p "$WORK/keys"
python3 - "$KEY" <<'KEYGEN'
import os, secrets, sys
os.umask(0o077)
with open(sys.argv[1], "xb") as dest:
    dest.write(secrets.token_bytes(32))
KEYGEN
python3 -B "$T/history.py" import --input "$WORK/private/orders.csv" \
  --key-file "$KEY" --output "$LAB/ingest"
cp -n "$LAB/ingest/review.jsonl" "$LAB/decisions.jsonl"
```

导入会拒绝混租户、同会话冲突、未知角色、无时区时间、重复 JSON 字段、列错位和越界指标。格式错误只显示记录位置与类别。时间、角色、内容完全相同的消息去重，再合并连续的同角色消息。

**脱敏范围**　先做 Unicode 规范化和已知个人字段替换。客户、会话、订单、运单使用区分字段和租户的 HMAC 关联码。只有用户明确提到的业务编号才会转成 `【订单】`、`【运单】`。手机号、邮箱、证件、卡号、链接、姓名和地址等经过规则过滤，未知片段按[订单词表](training/conversations.py)投影成 `【隐去】`。命中凭据或指令注入标记的会话整条隔离。复核文件保留时间、关联码和脱敏上下文，仍按受限资料管理。词表可能丢失自然表达，别名或与业务词重合的姓名也可能漏判，必须人工核对。

## 3. 质量分级、业务复核与固定切分

| 等级 | 规则与去向 |
| --- | --- |
| S | 已解决，无风险和待复核信号，满意度 5、质检至少 90。候选示范 |
| A | 已解决，无风险和待复核信号，未达到 S 条件。候选示范 |
| B | 未确认解决、转接、再次咨询、上下文缺失、未绑定编号、域外请求、满意度 3 或质检 60～79。留待核查 |
| C | 投诉、低满意度、质检低于 60 或明显越权承诺。用于错误分析 |
| D | 垃圾信息、空对话、受保护内容。隔离，复核行不保留对话 |

按 D、C、B、S/A 的优先级判定。规则无法证明人工客服的事实正确性。复核人员查看 `case.messages` 和 `case.reasons`，仅编辑 `decision` 和 `label`。`case` 与 `signature` 受完整性校验保护。默认 `pending`，驳回写 `reject`，确认后写 `approve`。强行批准 B/C/D 会拒绝构建。核查后确实有源数据错误，应由数据责任人修正源导出再导入。

```json
{"decision":"approve","label":{"intent":"order","question":"请查订单【订单】的物流和发货时效","style":"polite"}}
```

上面只展示可编辑字段，必须保留完整行。`question` 从用户消息按时间合并，忽略结束致谢。每个会话投影为一个能单独回放的请求，再由 Agent 执行多轮工具调用。检查问题是否保留必要上下文，拒绝含有多笔订单、不确定主体、异常承诺和残余个人信息的记录。问题长度 2～240 字符，只接收业务词表内的文字及原有编号占位符。`style` 可选 `brief`、`polite`、`empathetic`。

| `intent` | 审核条件与工具动作 |
| --- | --- |
| `order` | 明确订单号。查订单，再查物流和政策 |
| `presale` | 预售未发货。查订单和北京仓政策，停止物流查询 |
| `unknown` | 查无此单。只查订单，要求核对编号 |
| `logistics` | 已有运单号。只查物流 |
| `policy` | 用户明确给出一个已知仓库。只查该仓政策，复核不能改换仓库 |
| `clarify` | 缺少必要编号。向用户追问，禁止猜测和工具调用 |

在[工作台](WORKBENCH.md)中还可以生成可选字段 `label.rewrite`。留空时沿用原来的台账示范。受限模板只调整措辞与信息顺序，不能填写编号、地点、时限或任意事实。错误归因保存在本机复核快照，`history.py build` 的复核行顶层字段不变。

工具、参数和答复事实由[台账](src/main/resources/orders.properties)与[切分程序](training/corpus.py)重建。不得填写任意工具、参数或客服原答。训练与留出分别使用不同的沙箱订单池，实际客户和物流资料不会用于查生产系统。

```sh
DATA="$LAB/dataset"
python3 -B "$T/history.py" build --review "$LAB/decisions.jsonl" \
  --cutoff 2026-09-01T00:00:00Z --key-file "$KEY" --output "$DATA"
```

先固定分界再训练。将同客户、同订单、同运单、去标识后相同或近似的用户问题按传递关系分组。比较原问题和复核问法，使用字符二元组 Jaccard 相似度至少 0.8 的规则。唯一的预售订单也会归入同组。整组在分界前结束才能用于训练，整组在分界时刻或以后开始才能用于评测，跨界组全部隔离。组内重复问题保留等级更高、时间更早的一条。若任一集合为空，停止构建。相似度仅识别字面近似，发布评测集前应另查同义改写。

完整性校验只证明持有同一密钥的处理流程及文件一致性。复核人员权限、审批审计与密钥保管由使用方管理。按全量批次一次切分并冻结，不能把独立构建的多批训练和评测文件自行拼接。

## 4. 用审核数据重跑 LoRA 和独立评测

```sh
PY="$WORK/venv/bin/python"
BASE="$WORK/qwen3-0.6b"
OUT="$LAB/experiment"
export HF_HUB_OFFLINE=1
"$PY" -B -u "$T/run.py" experiment --base "$BASE" --id "$ID" --output "$OUT" \
  --dataset "$DATA" --key-file "$KEY" --device auto --epochs 2
"$PY" -B -u "$T/run.py" evaluate --tokenizer "$OUT/merged" \
  --base-tag "ddd4j-order:base-$ID" --tuned-tag "ddd4j-order:lora-$ID" \
  --dataset "$DATA" --key-file "$KEY" --reference "$OUT/comparison.json" \
  --output "$LAB/replay"
```

两条命令都接受成对的 `--dataset`、`--key-file`。两个参数同时省略才使用第一阶段数据。历史模式先核对签名、训练集、留出集和台账摘要，再调用模型。`--reference` 用于重放同一对模型，要求模型标签及摘要、留出集和数据包摘要均一致。新一轮对比请使用新目录。

复核样本标为 `source=reviewed`，基座的实测轨迹只作对照。训练数据不接收未经审核的助手原话。训练后检查 `dataset-report.json`、`cleaning.json`、`loss.json`、`manifest.json` 与 `comparison.json`。`by_intent` 分别列出每种意图下两模型的工具路径、参数、通过率、失败、用量和耗时，不调用工具的题型不计算工具正确率。逐题核对实际轨迹，保留失败和退步项。小样本结果只用于验证流程。

## 5. 2026-12-16 本机验证

使用上述 44 个合成会话，真实运行 Qwen3-0.6B、Java 订单工具和本机 Ollama。CSV 与 JSONL 重建结果一致，训练集与留出集在会话、客户、订单及运单上均无交集。按相同复核结果重建后，训练集和评测集摘要一致。修改留出集的临时副本后，两条命令均在加载分词器前停止。

24 个审核样本共 57 个助手回合，MPS 上两轮 114 步更新，训练集平均损失从 0.84844 降到 0.16427，再到 0.04234。两次回放的 11 道题逐题判定一致。下表使用第一次的用量和耗时。

| 指标 | 基座 | 合并模型 |
| --- | ---: | ---: |
| 完整任务通过 | 3/11 | 10/11 |
| 工具路径正确 | 3/9 | 8/9 |
| 路径及参数正确 | 3/9 | 8/9 |
| 输入加输出 token | 8,622 | 12,635 |
| 平均 / P95 耗时 | 433 / 710 ms | 657 / 1,414 ms |

第 6 题从订单号开始询问物流和发货时效。合并模型把 `DDD` 当作仓库，跳过订单查询。另有重复问候语，未计入当前事实评分。预售只出现在训练集，尚无该意图的留出结果。本次与第一阶段使用不同的题目，不能横向比较两个阶段的百分比。两次回放共用 11 道题，不能当作 22 道独立题。
