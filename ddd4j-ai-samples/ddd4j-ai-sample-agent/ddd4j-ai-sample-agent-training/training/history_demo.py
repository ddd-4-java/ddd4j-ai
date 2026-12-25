"""只生成本文件定义的合成客服导出及固定复核结果。不接受任何外部原始数据。"""

import argparse
import csv
import os
import secrets
from pathlib import Path

from conversations import identifier, import_rows, instant, suggestion
from corpus import sandbox_slot
from dataset import normalize, save
from history import external
from history import main as pipeline
from routing import DEMO_POOL

CUTOFF = "2026-09-01T00:00:00Z"
# 每条固定意图在生成导出时就确定。示例中没有用于批准任意输入的开关。
EARLY = {
    "order": [
        "我想知道订单【订单】现在运到哪里了，仓库多久会发货",
        "帮忙查下【订单】的配送进度和发货规则",
        "核对订单【订单】的物流号和仓库时限",
        "我买的东西还没收到，快递到哪了？|单号是【订单】，发货时效也查一下",
        "查一下【订单】的物流和发货政策",
        "【订单】发出了吗？顺便查查包裹的位置和发货时间",
    ],
    "logistics": [
        "快递单号【运单】现在到哪了",
        "想知道运单【运单】的最新运输进度",
        "帮我追踪【运单】到了哪个中转中心",
        "【运单】物流查一下",
        "包裹【运单】走到哪一步了",
    ],
    "policy": [
        "杭州仓的现货付款后多久发货",
        "广州仓几小时内发货",
        "成都仓的交寄时限是多少",
        "麻烦核实苏州仓的发货规则",
        "北京仓预售商品什么时候起算",
    ],
    "clarify": [
        "我的东西怎么还没到",
        "能帮我看看我的订单吗",
        "我想知道发货进度",
        "订单物流查不到怎么办",
    ],
    "unknown": [
        "请查查这单【订单】有没有发货",
        "订单号【订单】还有物流进度吗",
        "查询这笔订单【订单】的状态",
    ],
    "presale": ["我想知道预售订单【订单】有没有发货，多久交寄"],
}
LATE = {
    "order": [
        "【订单】到哪个城市了，仓库需要几小时发出",
        "想看包裹进度和发货时限|订单编号【订单】",
        "帮我一并查询物流当前位置和交寄政策，订单【订单】",
    ],
    "logistics": ["配送单号【运单】目前在什么地方", "跟进一下快递【运单】到哪里了"],
    "policy": ["上海仓确认后需要等多少小时", "成都仓付款后最迟几小时发出"],
    "clarify": ["快递没收到，查询需要提供什么", "上周买的包裹能查一下吗"],
    "unknown": ["【订单】这单是否已经寄出", "可以核实订单【订单】的物流吗"],
}
EXTRA = [
    ("order", EARLY["order"][0], "08", {}),
    ("order", "核查这笔订单【订单】的发货状态", "08", {"customer_id": "linked"}),
    ("order", "订单【订单】快递发出以后现在到哪里了", "09", {"customer_id": "linked"}),
    ("order", "核实【订单】的运输进度", "08", {"reopened": True}),
    ("order", "订单【订单】配送延迟", "08", {"complaint": True}),
    ("order", "订单【订单】发出了没有", "08", {"spam": True}),
    ("order", "帮我追踪【订单】的运输状态", "09", {"escalated": True}),
    ("order", "查看【订单】的运输进度", "09", {"qa_score": 40}),
    ("order", "查询【订单】的进度", "09", {"resolved": False}),
]


def training_code(key, field, prefix):
    """仅在生成全新合成导出时分配虚构编号，预留补充诊断所需的沙箱订单。"""
    for index in range(64):
        code = f"{prefix}-{index:02d}"
        alias = identifier(key, field, ["fixture", code.casefold()])
        if sandbox_slot(alias, "train")[0] in DEMO_POOL:
            return code
    raise ValueError("cannot allocate a synthetic training identifier")


def fixtures(probe_key=None):
    data, labels = [], {}
    for month, mapping in (("08", EARLY), ("09", LATE)):
        for intent, prompts in mapping.items():
            for prompt in prompts:
                data.append((intent, prompt, month, {}))
    rows = []
    for i, (intent, prompt, month, changes) in enumerate(data + EXTRA, 1):
        order = f"TEST-ORDER-{i:06}" if "【订单】" in prompt else ""
        number = f"TEST-TRACK-{i:06}" if "【运单】" in prompt else ""
        if probe_key is not None and month == "08":
            if intent == "order":
                order = training_code(probe_key, "order_id", order)
            elif intent == "logistics":
                number = training_code(probe_key, "waybill", number)
        row = {
            "tenant_id": "fixture",
            "customer_id": f"buyer-{i}",
            "conversation_id": f"demo-{i}",
            "order_id": order,
            "waybill": number,
            "resolved": True,
            "satisfaction": 4 if i % 3 == 0 else 5,
            "qa_score": 94,
            "complaint": False,
            "escalated": False,
            "spam": False,
            "reopened": False,
            "customer_name": "虚拟甲",
        }
        row.update(changes)
        turns = []

        def message(role, text, turns=turns, month=month):
            turns.append(
                {
                    "timestamp": f"2026-{month}-15T09:{len(turns):02}:00+08:00",
                    "role": role,
                    "content": text,
                }
            )

        for j, part in enumerate(prompt.split("|")):
            if j:
                message("客服", "为了帮您查询，请提供订单号。")
            privacy = "，姓名：虚拟甲，电话：13800000000，邮箱：demo@example.invalid" if i == 1 else ""
            message("客户", part.replace("【订单】", order).replace("【运单】", number) + privacy)
        close = {
            "order": "物流已经发出，请查看包裹进度。",
            "logistics": "包裹正在运输中。",
            "policy": "请查看仓库的发货政策。",
            "clarify": "需要您提供订单号。",
            "unknown": "未找到该订单，请核对编号。",
            "presale": "预售还没发货。",
        }
        message("客服", ("您好，" if i % 2 else "") + close[intent])
        if i % 4 == 0:
            message("客户", "好的，谢谢")
        labels[row["conversation_id"]] = (intent, prompt.replace("|", "，"), i <= len(data) + 3)
        rows.append(dict(row, messages=turns))
    return rows, labels


def desk_examples(review):
    """仅对合成示例留下多轮、预售、投诉三个练习，其余沿用原决定。"""
    examples = []
    for item in review:
        case = item["case"]
        if (
            "complaint" in case["reasons"]
            or item["label"]["intent"] == "presale"
            or case["turns"] >= 4
            and case["end"] < instant(CUTOFF)
        ):
            item = dict(item, decision="pending", label=suggestion(case["messages"]))
        examples.append(item)
    return examples


def demo(output, reserve_probes=False):
    dest = external(output)
    dest.mkdir(mode=0o700, parents=True)
    key = secrets.token_bytes(32)
    secret = dest / "demo.key"
    with secret.open("xb") as f:
        f.write(key)
    secret.chmod(0o600)
    rows, labels = fixtures(key if reserve_probes else None)
    save(dest / "export.jsonl", rows)
    fields = [k for k in rows[0] if k != "messages"] + ["timestamp", "role", "content"]
    with (dest / "export.csv").open("x", encoding="utf-8-sig", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=fields)
        writer.writeheader()
        for row in rows:
            for message in reversed(row["messages"]):
                writer.writerow({**{k: v for k, v in row.items() if k != "messages"}, **message})
    review = import_rows(dest / "export.csv", key)
    if review != import_rows(dest / "export.jsonl", key):
        raise ValueError("export formats diverged")
    pipeline(
        [
            "import",
            "--input",
            str(dest / "export.jsonl"),
            "--key-file",
            str(secret),
            "--output",
            str(dest / "ingest"),
        ]
    )
    expected = {
        identifier(key, "conversation_id", ["fixture", cid]): spec for cid, spec in labels.items()
    }
    for item in review:
        intent, question, approve = expected[item["case"]["id"]]
        item["decision"] = "approve" if approve else "reject"
        if approve:
            if normalize(item["label"]["question"]) != normalize(question):
                raise ValueError("redacted fixture lost business context")
            # 采用实际导入的用户表达。复核只修正业务意图，例如识别预售场景。
            item["label"]["intent"] = intent
    save(dest / "decisions.jsonl", review)
    save(dest / "workbench.jsonl", desk_examples(review))
    pipeline(
        [
            "build",
            "--review",
            str(dest / "decisions.jsonl"),
            "--cutoff",
            CUTOFF,
            "--key-file",
            str(secret),
            "--output",
            str(dest / "dataset"),
        ]
    )


if __name__ == "__main__":
    os.umask(0o077)
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--output", type=Path, required=True)
    cli.add_argument("--reserve-probes", action="store_true", help="合成训练数据预留补充诊断的订单和运单")
    args = cli.parse_args()
    demo(args.output, reserve_probes=args.reserve_probes)
