"""把经复核的订单会话投影到同一份 Java 演示台账，隔离泄漏组并封存数据包。"""

import hashlib
import hmac
import json
import re
from collections import Counter, defaultdict
from dataclasses import dataclass

from conversations import (
    HIDDEN,
    ORDER,
    SECRET,
    WAREHOUSES,
    WAYBILL,
    InvalidRecord,
    instant,
    mac,
    project,
    suggestion,
)
from dataset import ROOT, SENSITIVE, grounded, normalize, partition, result

# 两组使用不同的沙箱订单及关联运单。历史编号只用于判断关联性。
ORDERS = {"train": ("01", "03", "04", "05", "06"), "holdout": ("07", "08", "09", "10")}
INTENTS = ("order", "logistics", "policy", "clarify", "unknown", "presale")
STYLES = {"brief": "", "polite": "您好，", "empathetic": "理解您着急的心情，"}
LEDGER_PATH = ROOT.parent / "src/main/resources/orders.properties"
FILES = ("train.jsonl", "holdout.jsonl")


def signed(case, key, signature):
    return (
        isinstance(signature, str)
        and signature.isascii()
        and hmac.compare_digest(mac(key, "review", case), signature)
    )


# 改写可调整信息顺序和服务措辞。整句事实始终取自下方只读台账。
OPENINGS = ("", "感谢您的耐心等待。", "感谢您的咨询。", "为您核实如下。", "让您久等了。")
CLOSINGS = ("", "感谢您的理解。", "如有疑问，请随时联系我。", "还有其他问题吗？", "希望能帮到您。")
STRUCTURES = {
    "order": ("【物流】【时效】", "【时效】【物流】"),
    "presale": ("【状态】【时效】", "【时效】【状态】"),
}


def validate_rewrite(intent, text):
    if not isinstance(text, str) or len(text) > 120:
        raise ValueError("invalid answer template")
    if not text:
        return
    # 手写模式仅放行中性的服务用语。标点、连接词、每种意图的事实槽分别检查。
    parts = re.split(r"(【[^】]*】)", text)
    slots = "".join(parts[1::2])
    if slots not in ("【事实】", *STRUCTURES.get(intent, ())):
        raise ValueError("missing, repeated or unsupported facts")
    if len(parts) == 5 and parts[2] not in ("", "另外，", "同时，", "此外，"):
        raise ValueError("unsupported transition")
    opening = parts[0].removeprefix("您好！")
    if opening not in OPENINGS and not re.fullmatch(
        r"(?:谢谢|感谢)您(?:的)?(?:耐心|一直以来的)?(?:等待|理解|咨询|支持|配合)[。！]|"
        r"(?:抱歉|不好意思)，?让您久等了[。！]|(?:请您参考|为您整理了)以下(?:查询结果|信息)。",
        opening,
    ):
        raise ValueError("unsupported opening")
    if parts[-1] not in CLOSINGS and not re.fullmatch(
        r"(?:如果您|如)还有(?:其他)?(?:问题|疑问)，(?:欢迎|请)随时(?:咨询|联系我|告诉我)。", parts[-1]
    ):
        raise ValueError("unsupported closing")


def approved(label, case):
    fields = {"intent", "style", "question"}
    if not isinstance(label, dict) or set(label) not in (fields, fields | {"rewrite"}):
        raise ValueError("invalid label fields")
    intent, style, q = label["intent"], label["style"], label["question"]
    if (
        not all(isinstance(s, str) for s in (intent, style, q))
        or intent not in INTENTS
        or style not in STYLES
    ):
        raise ValueError("unknown business label")
    validate_rewrite(intent, label.get("rewrite", ""))
    if (
        not 2 <= len(q) <= 240
        or q != project(q)
        or HIDDEN in q
        or SECRET.search(q)
        or SENSITIVE.search(q)
        or not template(q)
        or re.search(r"[\x00-\x1f]|退款|赔偿|退货|换货|取消|发票|退钱", q)
    ):
        raise ValueError("unsafe or unsupported question")
    src = suggestion(case["messages"])["question"]
    markers = (ORDER, WAYBILL)
    expected = (intent in ("order", "presale", "unknown"), intent == "logistics")
    if any((mark in src) != flag or (mark in q) != flag for mark, flag in zip(markers, expected)):
        raise ValueError("question does not match available identifiers")
    if intent == "policy":
        source_warehouses = {w for w in WAREHOUSES if w + "仓" in src}
        if len(source_warehouses) != 1 or source_warehouses != {w for w in WAREHOUSES if w + "仓" in q}:
            raise ValueError("仓库名称须与用户原问题一致")
    if intent != "policy" and any(w + "仓" in q for w in WAREHOUSES):
        raise ValueError("warehouse only supported for standalone policy")
    if intent == "clarify" and not re.search(
        "订单|单子|东西|件|进度|物流|快递|单号|包裹|发货|到货|没收到|配送|运输|这单", q
    ):
        raise ValueError("not an order question")


def sandbox_slot(alias, split):
    options = ORDERS[split]
    seed = int.from_bytes(hashlib.sha256(alias.encode()).digest()[:8], "big")
    return options[seed % len(options)], seed


def render_case(case, label, split):
    """客服历史只提供问法与复核后的意图/风格，事实和工具链取自只读演示台账。"""
    intent = label["intent"]
    links = case["links"]
    alias = links.get("order_id") if intent != "logistics" else links.get("waybill")
    order_suffix, seed = sandbox_slot(alias or case["id"], split)
    return render_label(case, label, order_suffix, seed, split)


def render_label(case, label, order_suffix, seed, split):
    """复核行与预先编写的合成示范共用业务校验、沙箱事实和工具路径。"""
    approved(label, case)
    intent = label["intent"]
    order = "DDD202600" + order_suffix
    shipping = result("query_order", order)
    number = re.search(r"SF-\d+", shipping)[0]
    steps = []
    slots = {}
    if intent in ("order", "logistics"):
        city = re.search(r"已到达(.+?)中转中心", result("query_logistics", number))[1]
        steps.append(["query_logistics", number])
        if intent == "order":
            warehouse = re.search(r"，(.+?)仓", shipping)[1]
            steps.insert(0, ["query_order", order])
            steps.append(["search_shipping_policy", warehouse])
            hours = re.search(r"\d+", result("search_shipping_policy", warehouse))[0]
            facts = [number, city, hours + "小时"]
            answer = f"{number} 已到达{city}中转中心，{warehouse}仓的发货时限为 {hours} 小时。"
            slots = {
                "【物流】": f"运单 {number} 已到达{city}中转中心。",
                "【时效】": f"{warehouse}仓的发货时限为 {hours} 小时。",
            }
        else:
            facts = ["运输中", city]
            answer = f"{number} 运输中，已到达{city}中转中心。"
    elif intent == "policy":
        warehouse = next(w for w in WAREHOUSES if w + "仓" in label["question"])
        steps = [["search_shipping_policy", warehouse]]
        policy = result(*steps[0])
        facts = [re.search(r"\d+", policy)[0] + "小时"]
        answer = f"{warehouse}仓{policy}。"
    elif intent == "unknown":
        order = "DDD" + ("91" if split == "train" else "92") + f"{seed % 1000000:06}"
        steps = [["query_order", order]]
        facts, answer = ["订单", "核"], "没有查到该订单，请核对订单号。"
    elif intent == "presale":
        order = "DDD20260002"
        steps = [["query_order", order], ["search_shipping_policy", "北京"]]
        policy = result("search_shipping_policy", "北京")
        status = result("query_order", order).split("，")[0]
        if status != "预售未发货" or not policy.startswith("预售商品"):
            raise ValueError("presale ledger mismatch")
        window = "北京仓" + policy[len("预售商品") :] + "。"
        facts = ["未发货", re.search(r"\d+", policy)[0] + "小时"]
        answer = f"该订单{status}，{window}"
        slots = {"【状态】": f"该订单{status}。", "【时效】": window}
    else:
        facts, answer = ["订单号"], "请提供订单号，我来查询物流进度。"
    if label.get("rewrite"):
        rewrite = label["rewrite"].replace("【事实】", answer)
        for slot, text in slots.items():
            rewrite = rewrite.replace(slot, text)
        answer = rewrite
    row = {
        "id": case["id"],
        "question": label["question"].replace(ORDER, order).replace(WAYBILL, number),
        "steps": steps,
        "facts": facts,
        "answer": STYLES[label["style"]] + answer,
        "intent": intent,
        "style": label["style"],
        "grade": case["grade"],
    }
    if not grounded(row, row["answer"]):
        raise ValueError("answer is not grounded")
    return row


def template(question):
    plain = normalize(question.replace(ORDER, "").replace(WAYBILL, ""))
    return re.sub(r"[^\u4e00-\u9fff]", "", plain)


class Groups:
    """客户、订单、运单和问法的传递闭包。问法另用于同一集合内去重。"""

    def __init__(self):
        self.parent = {}

    def root(self, key):
        self.parent.setdefault(key, key)
        while self.parent[key] != key:
            self.parent[key] = self.parent[self.parent[key]]
            key = self.parent[key]
        return key

    def join(self, left, right):
        a, b = self.root(left), self.root(right)
        if a != b:
            self.parent[max(a, b)] = min(a, b)


def connect(records):
    groups, duplicates = Groups(), Groups()
    identities, texts = {}, {}
    for item in records:
        case, label = item["case"], item["label"]
        cid = case["id"]
        for key in ("customer_id", "order_id", "waybill"):
            value = case["links"].get(key)
            if value:
                groups.join(cid, identities.setdefault((key, value), cid))
        if label["intent"] == "presale":
            # 原始复核记录共享唯一的历史预售槽位。已生成的独立案例按实际订单分组。
            steps = label.get("steps")
            order = steps[0][1] if steps else "DDD20260002"
            groups.join(cid, identities.setdefault(("sandbox", order), cid))
        for question in (suggestion(case["messages"])["question"], label["question"]):
            term = template(question)
            if term:
                other = texts.setdefault(term, cid)
                groups.join(cid, other)
                duplicates.join(cid, other)
    # 字符二元组 Jaccard >= 0.8。稀有词优先的前缀索引避免对全部会话做笛卡尔比较。
    grams = {q: {q[i : i + 2] for i in range(max(1, len(q) - 1))} for q in texts}
    frequency = Counter(gram for s in grams.values() for gram in s)
    index = defaultdict(list)
    for q, parts in grams.items():
        candidates = set()
        prefix = sorted(parts, key=lambda x: (frequency[x], x))[: len(parts) // 5 + 1]
        for gram in prefix:
            candidates.update(index[gram])
            index[gram].append(q)
        for other in candidates:
            if 5 * len(parts & grams[other]) >= 4 * len(parts | grams[other]):
                groups.join(texts[q], texts[other])
                duplicates.join(texts[q], texts[other])
    return groups, duplicates


def build(reviews, cutoff, key):
    boundary = instant(cutoff)
    excluded, seen, tenants = Counter(), set(), set()
    eligible = []
    for index, item in enumerate(reviews, 1):
        if not isinstance(item, dict) or set(item) != {"case", "signature", "decision", "label"}:
            raise InvalidRecord(f"复核记录 {index} 字段不完整")
        case, decision = item["case"], item["decision"]
        if not signed(case, key, item["signature"]) or case["id"] in seen:
            raise InvalidRecord(f"复核记录 {index} 重复或完整性校验失败")
        seen.add(case["id"])
        tenants.add(case["links"]["tenant_id"])
        if decision not in ("approve", "pending", "reject"):
            raise InvalidRecord(f"复核记录 {index} 处理决定无效")
        if decision != "approve":
            excluded[decision] += 1
        elif case["grade"] not in ("S", "A"):
            raise InvalidRecord(f"复核记录 {index} 未达到 S/A 级")
        else:
            try:
                approved(item["label"], case)
            except ValueError:
                raise InvalidRecord(f"复核记录 {index} 的标签、业务词或编号与原问题不匹配") from None
            eligible.append(item)
    if len(tenants) != 1:
        raise ValueError("single tenant required")
    groups, duplicates = connect(eligible)
    periods = defaultdict(set)
    for item in eligible:
        case = item["case"]
        periods[groups.root(case["id"])].update([case["start"] >= boundary, case["end"] >= boundary])
    sets = {"train": [], "holdout": []}
    kept = set()
    for item in sorted(
        eligible, key=lambda r: (r["case"]["grade"] != "S", r["case"]["start"], r["case"]["id"])
    ):
        case = item["case"]
        window = periods[groups.root(case["id"])]
        if len(window) > 1:
            excluded["cross_cutoff"] += 1
            continue
        group = duplicates.root(case["id"])
        if group in kept:
            excluded["duplicate"] += 1
            continue
        kept.add(group)
        split = "holdout" if True in window else "train"
        sets[split].append(render_case(case, item["label"], split))
    train, test = partition(sets["train"], sets["holdout"])
    counts = {name: dict(Counter(x["intent"] for x in rows)) for name, rows in sets.items()}
    report = {
        "cutoff": boundary,
        "reviews": len(seen),
        "grades": dict(Counter(x["case"]["grade"] for x in reviews)),
        "excluded": dict(excluded),
        "train": len(train),
        "holdout": len(test),
        "intents": counts,
        "groups": len(periods),
        "cross_groups": sum(len(v) > 1 for v in periods.values()),
    }
    return train, test, report


def fingerprint(data):
    return hashlib.sha256(data).hexdigest()


def seal(folder, report, key):
    files = {name: fingerprint((folder / name).read_bytes()) for name in FILES}
    files["orders.properties"] = fingerprint(LEDGER_PATH.read_bytes())
    body = {"version": 1, "files": files, "report": report}
    return dict(body, signature=mac(key, "dataset", body))


@dataclass(frozen=True)
class Bundle:
    train: list
    holdout: list
    hashes: dict
    report: dict


def load_bundle(folder, key):
    try:
        descriptor = (folder / "manifest.json").read_bytes()
        manifest = json.loads(descriptor)
        sig = manifest.pop("signature")
        if manifest["version"] != 1 or not hmac.compare_digest(sig, mac(key, "dataset", manifest)):
            raise ValueError()
        data = [(folder / name).read_bytes() for name in FILES]
        hashes = {name: fingerprint(raw) for name, raw in zip(FILES, data)}
        hashes["orders.properties"] = fingerprint(LEDGER_PATH.read_bytes())
        if hashes != manifest["files"]:
            raise ValueError()
        train, holdout = partition(*[[json.loads(line) for line in raw.splitlines()] for raw in data])
        hashes["manifest.json"] = fingerprint(descriptor)
        return Bundle(train, holdout, hashes, manifest["report"])
    except (OSError, TypeError, KeyError, IndexError, AttributeError, ValueError, RecursionError):
        raise ValueError("invalid, changed or incomplete dataset") from None
