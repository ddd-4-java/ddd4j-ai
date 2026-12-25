"""独立编写的沙箱工具示范和诊断题。生成只依赖固定输入与台账，留出题只用于冲突检查。"""

import hashlib
from collections import Counter

from conversations import ORDER, WAYBILL, documents
from corpus import ORDERS, connect, render_label
from dataset import ROOT, partition

TRAINING = ROOT / "datasets/tool-examples.jsonl"
DIAGNOSTIC = ROOT / "evaluation/tool-probes.jsonl"


PROBE_POOL, DEMO_POOL = ORDERS["train"][:1], ORDERS["train"][1:]


def materialize(items, diagnostic):
    # 一个沙箱订单和对应的运单专供补充诊断。若所选历史版本已用过该编号则拒绝诊断。
    if not items:
        raise ValueError("empty tool examples")
    pool = PROBE_POOL if diagnostic else DEMO_POOL
    source = "probe" if diagnostic else "demo"
    counts = Counter()
    rows = []
    for i, item in enumerate(items, 1):
        if set(item) != {"intent", "question"}:
            raise ValueError("unexpected demonstration fields")
        intent, question = item["intent"], item["question"]
        if (
            not isinstance(intent, str)
            or not isinstance(question, str)
            or question.count(ORDER) + question.count(WAYBILL) > 1
        ):
            raise ValueError("invalid demonstration")
        case = {
            "id": f"{source}-{i:03d}",
            "grade": "synthetic",
            "messages": [{"role": "user", "content": question}],
        }
        # 同意图在训练池轮转，编号由独立来源域产生，禁止从评测标签或历史订单中取值。
        index = counts[intent]
        counts[intent] += 1
        seed = int.from_bytes(hashlib.sha256(case["id"].encode()).digest()[:8], "big")
        rows.append(
            render_label(
                case,
                dict(item, style="brief"),
                pool[index % len(pool)],
                seed,
                "holdout" if diagnostic else "train",
            )
        )
    return rows


def demonstrations():
    return materialize([r for _, r in documents(TRAINING)], False)


def probes():
    return materialize([r for _, r in documents(DIAGNOSTIC)], True)


def check_split(training, held):
    """复用历史业务关联及二元组相似度门禁。冲突时整批拒绝，不按题目过滤示范。"""
    partition(training, held)
    items = [{"case": {"id": r["id"], "links": {}, "messages": []}, "label": r} for r in training + held]
    groups, _ = connect(items)
    seen = {groups.root(r["id"]) for r in training}
    if any(groups.root(r["id"]) in seen for r in held):
        raise ValueError("near duplicate or related groups cross the split")


def prepare(bundle, diagnostic=False):
    if bundle is None:
        raise ValueError("a signed historical dataset is required")
    extra = demonstrations()
    train = [*bundle.train, *extra]
    check_split(train, bundle.holdout)
    if diagnostic:
        checks = probes()
        check_split(train + bundle.holdout, checks)
        return checks
    return extra


def coverage(rows):
    first, identifiers, positions = Counter(), {}, Counter()
    for row in rows:
        if not row["steps"]:
            first["clarify"] += 1
            continue
        name, value = row["steps"][0]
        first[name] += 1
        identifiers.setdefault(name, set()).add(value)
        q = row["question"]
        pos = "first" if q.startswith(value) else "last" if q.endswith(value) else "middle"
        positions[name + "." + pos] += 1
    return {
        "count": len(rows),
        "first": dict(first),
        "distinct_arguments": {k: len(v) for k, v in identifiers.items()},
        "positions": dict(positions),
    }
