# 订单客服 Agent 的 LoRA 微调

[五个智能体](../README.md) · [组件设计](../../../docs/superpowers/specs/2026-08-12-agent-component-design.md) · [入口脚本](training/run.py) · [对比题](training/evaluation/holdout.jsonl)

这个示例训练模型回答“我的订单运到哪了，仓库几小时内发货”。模型需要先查订单，再用返回的物流号和仓库查证。订单状态、物流位置和发货时限都来自工具。缺少编号或查无此单时，应当停下来请用户补充或核对信息。

Training 是 `3.0.x` 上的独立 Spring Boot 应用。它与 Chat 共用 [OrderTools](../shared/java/io/ddd4j/ai/samples/agent/chat/OrderTools.java)、受限的 AgentScope Harness 和 SSE 接口，单独加载[合成台账](src/main/resources/orders.properties)。训练流程参考 `spring-ai-examples` 的 `spring-ai-ollama-fine-tuning`（`0a27a69`），增加多轮工具调用、回填核验和会话隔离。默认训练使用固定合成问题。第二阶段支持[显式导入历史客服数据](HISTORY.md)，Web 应用不提供导入、训练或部署接口。

**要学习用历史对话训练**，先完成下方环境准备，再按[第二阶段指南](HISTORY.md)运行。`history_demo.py` 会生成 44 个合成客服会话。`history.py import` 与 `history.py build` 提供独立的导入、复核、分级和时间切分流程。审核包通过 `--dataset` 和 `--key-file` 传给现有 `experiment`、`evaluate`。

**要在浏览器复核会话**，按[第三阶段工作台指南](WORKBENCH.md)启动本机质检台。用合成数据可以独立练习脱敏预览、意图纠正、回答改写、错误归因和版本发布。训练与模型评测沿用下方环境，质检页面通过离线报告查看逐题结果。

**要分析工具调用退步**，参照[工具选择与归因指南](ROUTING.md)。可在原签名版本上追加对照示范训练，分别回放历史回归题和补充诊断题，并按第一处错误工具、参数或回填定位原因。

**要对照多个训练种子与用量**，参照[多种子训练与独立评测](STUDY.md)。使用本机 Ollama，复用签名基座采集，分别核验多订单、多运单及预售规则。执行一次性封存后，分别训练、回放和离线复算。每个模型使用相同题组比较标准和紧凑工具声明，默认保留标准格式。

## 1. 构建并准备环境

在仓库根目录操作，使用 JDK 21、Maven Wrapper、Python 3.13。启动本机 Ollama，实测版本为 0.40.22。脚本固定访问 `127.0.0.1:11434`，无需云模型密钥。准备独立目录保存环境、基座、适配器和合并权重，同时为 Ollama 的两份模型留出空间。

```sh
M=ddd4j-ai-samples/ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-training
WORK="$HOME/ddd4j-order-lab"
mkdir -p "$WORK"
./mvnw -nsu -B -ntp -DskipTests=false -pl :ddd4j-ai-sample-agent-training -am verify
python3 -B -m unittest discover -s "$M/training"

python3.13 -m venv "$WORK/venv"
PY="$WORK/venv/bin/python"
"$PY" -m pip install -r "$M/training/requirements.txt"
OLLAMA_HOST=127.0.0.1:11434 ollama list
```

离线测试只需 Python 3.9 以上版本的标准库。真实实验还需要 [Qwen3-0.6B 原始权重和分词器](https://huggingface.co/Qwen/Qwen3-0.6B/tree/c1899de289a04d12100db370d81485cdf75e47ca)。已有同一版本可直接指定 `BASE`，首次下载可用以下命令。

```sh
BASE="$WORK/qwen3-0.6b"
"$PY" - "$BASE" <<'DOWNLOAD'
import sys
from huggingface_hub import snapshot_download
snapshot_download(
    "Qwen/Qwen3-0.6B", revision="c1899de289a04d12100db370d81485cdf75e47ca",
    local_dir=sys.argv[1], allow_patterns=[
        "model.safetensors", "config.json", "generation_config.json", "tokenizer.json",
        "tokenizer_config.json", "vocab.json", "merges.txt", "chat_template.jinja", "LICENSE"])
DOWNLOAD
```

脚本要求 `model.safetensors` 的 SHA-256 为 `f47f71177f32bcd101b7573ec9171e6a57f4f4d31148d38e382306f42996874b`。训练从这份基座读取参数，Ollama 用仓库中的 [Modelfile](training/export/Modelfile) 从同一份文件创建对照模型。

## 2. 完成一次实验

```sh
ID=$(date +%Y%m%d-%H%M%S)
OUT="$WORK/results/$ID"
BASE_TAG="ddd4j-order:base-$ID"
TUNED_TAG="ddd4j-order:lora-$ID"
export HF_HUB_OFFLINE=1
"$PY" -B -u "$M/training/run.py" experiment \
  --id "$ID" --base "$BASE" --output "$OUT" --epochs 2 --device auto
cat "$OUT/cleaning.json" "$OUT/loss.json"
"$PY" -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d["base"], d["tuned"], d["regressed"])' "$OUT/comparison.json"
```

命令自动启动临时 Java 进程和本地模板服务，每道题创建单独会话，结束后关闭进程。`auto` 优先使用 MPS，其次 CUDA，最后 CPU。实测设备为 Apple Silicon MPS。训练中断会保留已经生成的文件和标签。重跑请更换编号和仓库外的输出目录，程序拒绝覆盖已有目录和标签。两个部署标签将保留在本机，切换服务使用的模型名即可回到基座。

| 实验输出 | 阅读方式 |
| --- | --- |
| `contract.json`、`trajectories.jsonl` | 实际系统提示、工具定义和逐题执行记录。用调用 ID 关联参数和 Java 工具返回，查看最终答复、轮数、用量、耗时及错误 |
| `train.jsonl`、`cleaning.json` | 默认数据标注 `verified` 或 `reference`，分别来自校验过的轨迹和台账示范。审核数据包标注 `reviewed`，基座表现另外计数 |
| `loss.json`、`adapter/` | 训练设备、种子、助手回合数、每轮训练集损失和 PEFT 权重 |
| `merged/`、`manifest.json` | 合并的 BF16 Safetensors、分词器、Modelfile，以及主要输入输出的 SHA-256 和软件版本 |
| `base-<编号>.jsonl`、`lora-<编号>.jsonl`、`comparison.json` | 同题回放原始结果、模型摘要、推理参数、逐题判定、改善与退步项。核验时一起阅读 |

## 3. 在浏览器验证部署

在保持上述变量的终端启动模板服务。它只监听本机，将 OpenAI 兼容请求渲染为 Qwen3 非思考模式的原始提示，再通过 Ollama `/api/generate` 推理。两组模型使用同一个模板、工具顺序和采样配置。直接使用导入模型的默认聊天模板可能产生不同的工具调用格式。

```sh
"$PY" -B "$M/training/run.py" serve --model "$TUNED_TAG" --tokenizer "$OUT/merged" --port 18185
```

在仓库根目录另开终端，把编号换成上一步输出的实际编号。服务启动行也会输出三个模型环境变量。

```sh
M=ddd4j-ai-samples/ddd4j-ai-sample-agent/ddd4j-ai-sample-agent-training
ID=20261216
LLM_BASE_URL=http://127.0.0.1:18185 LLM_STREAM=false LLM_MODEL_NAME="ddd4j-order:lora-$ID" \
  java -jar "$M/target/ddd4j-ai-sample-agent-training.jar"
```

打开 [Training 页面](http://127.0.0.1:18085/)，输入“想知道 DDD20260009 现在运到哪个城市了，仓库承诺几小时内发货？”核对 `query_order` 查到杭州仓、`SF-290`，随后物流工具返回嘉兴，政策工具返回 48 小时。另建会话询问“我有笔订单需要查进度，需要提供什么？”应当先追问订单号。两个进程均可用 Ctrl+C 结束。切换基座时同时替换模板服务和 Java 应用的模型名，另建会话。

## 4. 单独重跑对比

```sh
"$PY" -B -u "$M/training/run.py" evaluate \
  --base-tag "$BASE_TAG" --tuned-tag "$TUNED_TAG" --tokenizer "$OUT/merged" \
  --output "$WORK/replay/$(date +%Y%m%d-%H%M%S)"
```

两个标签必须已经部署且模型摘要不同。评测会在回放前预热，固定温度 0、种子 42、上下文长度 4096、单次最多生成 192 个 token。工具题逐例判断完整的调用序列与参数，先查订单后允许物流和政策互换次序。任务完成还要求事件成功、调用与结果对应、命中标注事实并通过有限的冲突检查。错误留在分母内。用量按 Ollama 每轮输入与输出相加，缺失量单列。延迟覆盖一次完整的 Java 会话请求，含所有模型轮次和工具执行。

### 2026-12-16 本机实测

[训练集](training/datasets/train.jsonl) 的 23 个问题中，6 条轨迹通过校验，另外 17 条使用示范。53 个助手回合训练两轮，共 106 次参数更新。训练集平均损失由 0.68438 降到 0.15844，再到 0.05307。使用同一批 11 道留出题，包含 9 道工具题和 2 道追问题。

| 指标 | 基座 | LoRA 合并后 |
| --- | ---: | ---: |
| 工具路径正确 | 2/9 | 9/9 |
| 工具路径及参数正确 | 2/9 | 9/9 |
| 完整任务通过 | 3/11 | 11/11 |
| 全部请求的输入与输出 token | 8,685 | 14,009 |
| 平均延迟 / P95 | 414 / 845 ms | 539 / 1,456 ms |

两次独立训练的适配器权重和合并权重分别具有相同的 SHA-256。完整复跑与单独 `evaluate` 得到相同的逐题判定。表中用量和延迟取首轮记录，基座在第二次评测的 `eval-06` 回答较短，合计用量为 8,668 个 token。

例如 `eval-01`，基座只查订单就把杭州仓当成物流当前位置，回答 2 小时。合并模型继续查物流和政策，回答嘉兴中转中心和 48 小时。调用更完整也增加了用量及耗时。`eval-09` 中基座的“请提供订单编号”含义合理，但没有命中要求的“订单号”。这里保留原始严格评分。样本量小、题型集中、部分仓库政策在两组中共享，11 条的 P95 即最大耗时。这组结果只描述该台账与评分规则下的表现，不能用于估算真实客服准确率或生产容量。

## 5. 改动数据或模型时的检查

- [dataset.py](training/dataset.py) 按案例编号、订单号、物流号和去标识问题检查训练集与留出集重叠。示范来自标注的 `steps`、`facts`、`answer` 及同一份台账。修改台账须重建 JAR。先固定留出题，再训练。不要根据评测结果回填训练标签。
- [runtime.py](training/runtime.py) 校验工具白名单和单次调用格式。工具选择和参数由模型生成，Java 负责执行。提示、工具定义或模型摘要变化时停止对比。请求凭据和内部推理不会写入训练轨迹。该层不承担原始历史数据脱敏。真实导出必须先按[历史数据指南](HISTORY.md)完成脱敏、业务复核与分组。
- [train.py](training/train.py) 使用 `q_proj` 和 `v_proj`、秩 8、缩放参数 16、学习率 0.00015。逐个助手回合复用推理模板，历史、用户消息和工具结果的标签全部设为 `-100`。只对本轮工具调用或最终答复计算损失。长度超过 2048 个 token 时拒绝该回合并终止实验。
- `scripts/verify_samples.py` 覆盖离线测试和 HTTP 契约。真实验收还要运行 `experiment`，核对两个不同的模型摘要、原始轨迹和指标。Web 示例只面向本机单用户，禁止向对话接口发送真实订单、生产密钥或未经授权的会话。
