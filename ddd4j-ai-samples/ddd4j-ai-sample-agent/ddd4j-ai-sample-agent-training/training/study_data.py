"""多种子教学实验的数据边界。训练和评测分开编写，不从模型预测反推标签。"""

import re
from collections import Counter
from contextlib import contextmanager

from conversations import HIDDEN, ORDER, WAYBILL, documents, project
from dataset import CURRENT_LEDGER, IDENTIFIER, LEDGER, ROOT, result
from routing import DEMO_POOL, check_split, prepare

RESOURCES = ROOT.parent / "src/main/resources"
FILES = {
    "practice": ROOT / "datasets/study-practice.jsonl",
    "evaluation": ROOT / "evaluation/study-evaluation.jsonl",
}
TABLES = {key: RESOURCES / f"orders-{key}.properties" for key in FILES}


def additions(mode):
    entries = {}
    for line in TABLES[mode].read_text(encoding="utf-8").splitlines():
        key, value = line.split("=", 1)
        if (
            key in LEDGER
            or key in entries
            or not value
            or not key.startswith(("order.", "logistics.", "policy."))
        ):
            raise ValueError("invalid or duplicate extension key")
        entries[key] = value
    return entries


@contextmanager
def ledgers(*modes):
    """离线跨集校验时加载两份台账。实际回放只启用对应的一份。"""
    data = LEDGER.copy()
    for mode in modes or FILES:
        for key, value in additions(mode).items():
            if key in data and (not key.startswith("policy.") or data[key] != value):
                raise ValueError("inconsistent or shared study identity")
            data[key] = value
    token = CURRENT_LEDGER.set(data)
    try:
        yield
    finally:
        CURRENT_LEDGER.reset(token)


def shipped(code):
    match = re.fullmatch(r"已发货，(.+?)仓，物流号 (SF-\d+)", result("query_order", code))
    if not match:
        raise ValueError("invalid shipped entry")
    return match.groups()


def location(number):
    return re.search(r"已到达(.+?)中转中心", result("query_logistics", number))[1]


def build_rows(mode):
    entries = additions(mode)
    presale, parcels = [], []
    for key, value in sorted(entries.items()):
        if key.startswith("order."):
            (presale if value.startswith("预售未发货") else parcels).append(key.split(".")[1])
    if mode == "practice":
        parcels = ["DDD202600" + suffix for suffix in DEMO_POOL]
    rows = []
    position = 0
    for index, (_, item) in enumerate(documents(FILES[mode]), 1):
        intent, question = item["intent"], item["question"]
        if set(item) != {"intent", "question"} or question != project(question) or HIDDEN in question:
            raise ValueError("unsupported study text")
        marker = WAYBILL if intent in ("logistics", "multi_logistics") else ORDER
        count = 2 if intent.startswith("multi_") else 1
        if question.count(marker) != count or question.count(ORDER) + question.count(WAYBILL) != count:
            raise ValueError("wrong identifier count")
        row = {"id": f"{mode}-{index:03d}", "intent": intent, "grade": "synthetic", "style": "brief"}
        if intent == "presale":
            code = presale.pop(0)
            status = result("query_order", code)
            warehouse = re.search(r"预售未发货，(.+?)仓，暂无物流号", status)[1]
            policy = result("search_shipping_policy", warehouse)
            hours = re.search(r"到货日期起算，(\d+) 小时内交寄", policy)[1]
            question = question.replace(ORDER, code)
            steps = [["query_order", code], ["search_shipping_policy", warehouse]]
            facts = ["预售未发货", warehouse + "仓", "到货", "起算", hours + "小时"]
            answer = f"该订单预售未发货，{warehouse}仓按页面标注的到货日期起算，{hours} 小时内交寄。"
        else:
            if mode == "evaluation" and position + count > len(parcels):
                raise ValueError("insufficient independent parcels")
            if mode == "practice":
                # 两个编号在多组组合中轮换，避免记住固定搭档。
                first = (position // 2) % len(parcels)
                offset = 1 + position // (2 * len(parcels))
                codes = [parcels[first], parcels[(first + offset) % len(parcels)]]
            else:
                codes = parcels[position : position + count]
            position += count
            orders = [shipped(code) for code in codes]
            numbers = [n for _, n in orders]
            for value in numbers if marker == WAYBILL else codes:
                question = question.replace(marker, value, 1)
            if intent == "order":
                warehouse, number = orders[0]
                steps = [
                    ["query_order", codes[0]],
                    ["query_logistics", number],
                    ["search_shipping_policy", warehouse],
                ]
                hours = re.search(r"\d+", result(*steps[-1]))[0]
                city = location(number)
                facts = [number, city, hours + "小时"]
                answer = f"{number} 已到达{city}中转中心，{warehouse}仓的发货时限为 {hours} 小时。"
            elif intent == "logistics":
                steps = [["query_logistics", numbers[0]]]
                facts = ["运输中", location(numbers[0])]
                answer = f"{numbers[0]} 运输中，已到达{facts[1]}中转中心。"
            elif intent in ("multi_order", "multi_logistics"):
                is_order = intent == "multi_order"
                keys = codes if is_order else numbers
                values = numbers if is_order else [location(n) for n in numbers]
                row["bindings"] = [[k, v] for k, v in zip(keys, values)]
                steps = [["query_order" if is_order else "query_logistics", k] for k in keys]
                facts = keys + values + ["已发货" if is_order else "运输中"]
                answer = "".join(
                    f"{k} 已发货，物流号 {v}。" if is_order else f"{k} 运输中，已到达{v}中转中心。"
                    for k, v in row["bindings"]
                )
            else:
                raise ValueError("unsupported intent")
        rows.append(dict(row, question=question, steps=steps, facts=facts, answer=answer))
    if presale or (mode == "evaluation" and position != len(parcels)):
        raise ValueError("unused study entries")
    return rows


def disjoint(left, right):
    """台账的同笔订单和运单属于同一业务实体，即使问题只出现其一。"""
    check_split(left, right)
    owners = {}
    for key, value in CURRENT_LEDGER.get().items():
        if key.startswith("order.") and value.startswith("已发货"):
            code = key.split(".")[1]
            number = shipped(code)[1]
            if number in owners:
                raise ValueError("ambiguous waybill")
            owners[number] = code

    def identities(rows):
        return {owners.get(v, v) for row in rows for v in IDENTIFIER.findall(str(row).upper())}

    if identities(left) & identities(right):
        raise ValueError("related order and waybill in different splits")


def prepare_study(bundle):
    training = [*bundle.train, *prepare(bundle), *build_rows("practice")]
    probes = prepare(bundle, True)
    held = build_rows("evaluation")
    if Counter(r["intent"] for r in held) != Counter(
        order=10, logistics=10, presale=10, multi_order=5, multi_logistics=5
    ):
        raise ValueError("missing evaluation coverage")
    disjoint(training, bundle.holdout)
    disjoint(training + bundle.holdout, probes)
    disjoint(training + bundle.holdout + probes, held)
    return training, {"regression": bundle.holdout, "probes": probes, "independent": held}
