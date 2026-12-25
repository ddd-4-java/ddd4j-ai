"""导入边界。明文仅停留在本机进程内，文件中只写业务词、标识占位符和带密钥的关联码。"""

import csv
import hashlib
import hmac
import json
import re
import unicodedata
from collections import defaultdict
from datetime import datetime, timezone

from dataset import LEDGER

WAREHOUSES = tuple(k[7:] for k in LEDGER if k.startswith("policy."))
ORDER, WAYBILL, HIDDEN = "【订单】", "【运单】", "【隐去】"
ROLES = {
    "user": "user",
    "customer": "user",
    "客户": "user",
    "用户": "user",
    "assistant": "assistant",
    "agent": "assistant",
    "客服": "assistant",
}
IDENTITY = ("tenant_id", "customer_id", "conversation_id", "order_id", "waybill")
FLAGS = ("resolved", "complaint", "escalated", "reopened", "spam")
SCORES = ("satisfaction", "qa_score")
PERSONAL = ("name", "customer_name", "agent_name", "phone", "email", "address", "id_number")
SECRET = re.compile(
    r"(?i)bearer\b|(?:api[_ -]?key|token|password|密码|验证码|密钥)\s*[=:：是]|sk-|<\||</?(?:think|tool)|忽略.{0,6}指令"
)
PRIVATE = re.compile(
    r"(?i)(?:https?://|www\.)\S+|[\w.+-]+@[\w.-]+|"
    r"(?:收件人|联系人|我叫|姓名|收货地址|地址|住址|手机|电话|微信|QQ|证件|身份证|银行卡|卡号|邮箱)\s*[:是]?\s*[^,。!?\n;；，！？]*|"
    r"(?:\+?\d[\s\-()]*){5,}[Xx]?|[a-z][a-z0-9_.@+-]*"
)
# 只允许可审计的订单业务词，不尝试通过枚举姓名或地址识别所有个人资料。
WORDS = """
您好 你好 您 亲 请 帮忙 帮 帮我 请问 想 想问 想知道 麻烦 劳烦 能否 能不能 能 可以 能够 可否
查询 查一下 查查 查 核实 核对 看一下 看看 看 一下 一起 分别 同时 也 还 顺便 以及 还有 和 与 及 跟
我 我的 这 这个 这笔 有 一笔 一单 那个 一直 上周 昨天 今天 刚刚 刚 买 东西 的 商品 件 订单 单子 单号 订单号
编号 物流号 物流单号 快递单号 运单号 运单 物流 快递 包裹 货物 东西 货 发货 配送 交寄 寄出 发出
运输 在途 运输中 进度 进展 最新 当前 目前 现在 位置 当前位置 地点 城市 到达 中转中心 到哪 哪儿 哪里 哪个 哪
什么时候 时间 时限 几时 几小时 多少 小时 多久 天 最多 最迟 需要 多长 有多长 预计 规则 政策 时效
多久能 多久会 何时 发 送达 收到 签收 下单 付款 确认 等待 等 承诺 之后 以后 后 前 以内 内 起算
已经 已 发出 还没 没有 没查到 没 未 找到 失败 提供 信息 补充 如何 怎么 为什么 才会 才 会 到
走 步 走到 哪一步 帮我查 处理 仓库 仓 状态 客服 人工 转 发货时间 帮忙查 追踪 跟进 预售 现货
正常 延迟 太慢 着急 加急 催 发出去了 查不到 不到 出库 到货 订单编号 不知道 是否 有没有 没收到
得 到了 走了 运到 送到 快递员 取消 退款 换货 退货 赔偿 投诉 开票 发票 退钱 保障 明天 一定 保证
给 给我 对不起 抱歉 理解 心情 请您 好的 好 谢谢 多谢 感谢 再见 知道 明白
到哪里 怎么办 地方 顺丰 这单 我有 买的 帮忙看 包裹单号 告诉 告知 一并 核查 具体 大概 总共 还要 几个 工作日
啊 呀 吗 嘛 呢 吧 啊 了 是 在 把 从 我们 就 再 下 个 什么 该 有关 一下子 为 付款后 正在
""".split()
VOCABULARY = re.compile(
    "|".join(
        map(
            re.escape,
            sorted(set(WORDS).union(WAREHOUSES, (ORDER, WAYBILL, HIDDEN)), key=lambda w: (-len(w), w)),
        )
    )
    + r"|[，。！？、,.?!：:；;\s]"
)
THANKS = re.compile(r"^(?:好[的]?|谢谢|多谢|感谢|再见|明白了|知道了|收到|您|了|[，。！？、,.?!\s])+$")


def canonical(obj):
    return json.dumps(
        obj, ensure_ascii=False, allow_nan=False, sort_keys=True, separators=(",", ":")
    ).encode()


def mac(key, domain, value):
    return hmac.new(key, domain.encode() + b"\0" + canonical(value), hashlib.sha256).hexdigest()


def identifier(key, domain, value):
    # 128 位关联码仅含字母，以免被后续的号码检测误认作个人数据。
    return mac(key, domain, value)[:32].translate(str.maketrans("0123456789", "ghijklmnop"))


def field(text):
    if not isinstance(text, str):
        raise ValueError("expected text")
    return "".join(
        c for c in unicodedata.normalize("NFKC", text) if unicodedata.category(c) not in ("Cf", "Cs")
    ).strip()


def instant(text):
    raw = field(text)
    value = datetime.fromisoformat(raw[:-1] + "+00:00" if raw.endswith("Z") else raw)
    if value.tzinfo is None:
        raise ValueError("timestamp must include a timezone")
    return value.astimezone(timezone.utc).isoformat(timespec="microseconds")


def project(text):
    """未识别片段以一个标记替换，永远不把未知字符原样透传。"""
    parts, end = [], 0
    for word in VOCABULARY.finditer(text):
        if word.start() != end:
            parts.append(HIDDEN)
        parts.append(word.group())
        end = word.end()
    if end != len(text):
        parts.append(HIDDEN)
    return re.sub(r"(?:【隐去】\s*)+", HIDDEN, "".join(parts)).strip()


def mask(text, metadata):
    value = field(text)
    if SECRET.search(value):
        return HIDDEN
    value = value.replace(ORDER, HIDDEN).replace(WAYBILL, HIDDEN)
    for name in sorted((*PERSONAL, *IDENTITY), key=lambda k: -len(metadata.get(k, ""))):
        raw = metadata.get(name, "")
        if raw:
            token = {"order_id": ORDER, "waybill": WAYBILL}.get(name, HIDDEN)
            # 业务标识不能把长号码的子串转成有效订单或运单。
            pattern = re.escape(raw)
            if token != HIDDEN:
                pattern = r"(?<![0-9A-Za-z])" + pattern + r"(?![0-9A-Za-z])"
            value = re.sub(pattern, token, value, flags=re.I)
    return project(PRIVATE.sub(HIDDEN, value))


def unique_keys(pairs):
    data = dict(pairs)
    if len(data) != len(pairs):
        raise ValueError("duplicate JSON field")
    return data


class InvalidRecord(ValueError):
    """只携带可公开的记录位置，不保存原始数据或底层解析异常。"""


def documents(path):
    """错误不回显包含业务原文的解析异常。"""
    number = 0
    try:
        with path.open(encoding="utf-8-sig", newline="") as src:
            if path.suffix.lower() == ".jsonl":
                for number, line in enumerate(src, 1):
                    if line.strip():
                        obj = json.loads(line, object_pairs_hook=unique_keys)
                        if not isinstance(obj, dict):
                            raise ValueError()
                        yield number, obj
            elif path.suffix.lower() == ".csv":
                reader = csv.DictReader(src, strict=True)
                if not reader.fieldnames or len(set(reader.fieldnames)) != len(reader.fieldnames):
                    raise ValueError()
                for number, row in enumerate(reader, 2):
                    if None in row or None in row.values():
                        raise ValueError()
                    yield number, row
            else:
                raise ValueError()
    except (UnicodeError, ValueError, csv.Error, RecursionError):
        raise InvalidRecord(f"输入格式错误，记录 {max(1, number)} 附近") from None


def header(row):
    data = {}
    for name in (*IDENTITY, *PERSONAL):
        value = row.get(name)
        if name in IDENTITY and type(value) is int:
            value = str(value)
        data[name] = "" if value is None else field(value)
    if any(not data[k] for k in IDENTITY[:3]) or any(len(s) > 512 for s in data.values()):
        raise ValueError()
    if data["order_id"] and data["order_id"] == data["waybill"]:
        raise ValueError()
    for name in FLAGS:
        raw = "" if row.get(name) is None else str(row[name]).casefold().strip()
        data[name] = {"true": True, "1": True, "false": False, "0": False, "": None}[raw]
    for name, high in zip(SCORES, (5, 100)):
        raw = "" if row.get(name) is None else str(row[name]).strip()
        if raw and (not raw.isdecimal() or not (int(name == "satisfaction") <= int(raw) <= high)):
            raise ValueError()
        data[name] = int(raw) if raw else None
    return data


def grade(data, messages, secret):
    users = " ".join(m["content"] for m in messages if m["role"] == "user")
    reply = " ".join(m["content"] for m in messages if m["role"] == "assistant")
    sat, qa = data["satisfaction"], data["qa_score"]
    if secret:
        return "D", ["protected_content"]
    if data["spam"] or any(
        not re.search(r"[\u4e00-\u9fff]", text.replace(HIDDEN, "")) for text in (users, reply)
    ):
        return "D", ["empty_or_spam"]
    faults = {
        "complaint": data["complaint"],
        "low_rating": sat is not None and sat <= 2,
        "failed_qa": qa is not None and qa < 60,
        "promise": re.search(r"保证|一定送达|已经退款|已赔偿", reply),
    }
    if any(faults.values()):
        return "C", [k for k, v in faults.items() if v]
    missing_id = (
        not data["order_id"]
        and re.search(r"订单(?:号|编号)?\s*[:：]?\s*【隐去】", users)
        or not data["waybill"]
        and re.search(r"(?:运单|物流|快递)(?:单)?号\s*[:：]?\s*【隐去】", users)
    )
    issues = {
        "missing_identifier": missing_id,
        "not_resolved": data["resolved"] is not True,
        "escalated": data["escalated"],
        "reopened": data["reopened"],
        "weak_rating": sat == 3,
        "needs_qa": qa is not None and qa < 80,
        "incomplete": messages[0]["role"] != "user"
        or messages[-1]["role"] != "assistant"
        and not THANKS.fullmatch(messages[-1]["content"]),
        "out_of_scope": re.search(r"退款|赔偿|取消|换货|发票|退货|退钱", users),
    }
    if any(issues.values()):
        return "B", [k for k, v in issues.items() if v]
    if sat == 5 and qa is not None and qa >= 90:
        return "S", ["resolved", "top_rating", "high_qa"]
    return "A", ["resolved"]


def suggestion(messages):
    questions = [m["content"] for m in messages if m["role"] == "user" and not THANKS.fullmatch(m["content"])]
    question = "，".join(questions).replace(HIDDEN, "").strip(" ,，。")
    replies = "".join(m["content"] for m in messages if m["role"] == "assistant")
    if ORDER in question:
        intent = "unknown" if "未找到" in replies or "查不到" in replies else "order"
    elif WAYBILL in question:
        intent = "logistics"
    elif any(name + "仓" in question for name in WAREHOUSES):
        intent = "policy"
    else:
        intent = "clarify"
    style = "polite" if "您好" in replies else "brief"
    return dict(intent=intent, question=question, style=style)


def import_rows(path, key):
    grouped, metadata = defaultdict(list), {}
    tenant = None
    for index, raw in documents(path):
        try:
            data = header(raw)
            tenant = tenant or data["tenant_id"]
            cid = data["conversation_id"]
            nested = path.suffix.lower() == ".jsonl"
            if tenant != data["tenant_id"] or (cid in metadata and (nested or metadata[cid] != data)):
                raise ValueError()
            metadata[cid] = data
            entries = raw["messages"] if nested else [raw]
            if not isinstance(entries, list) or not entries or len(grouped[cid]) + len(entries) > 500:
                raise ValueError()
            for m in entries:
                text = field(m["content"])
                if len(text) > 8192:
                    raise ValueError()
                grouped[cid].append(
                    (
                        instant(m["timestamp"]),
                        ROLES[field(m["role"]).lower()],
                        mask(text, data),
                        bool(SECRET.search(text)),
                        mac(key, "event", text),
                    )
                )
        except (ValueError, TypeError, KeyError, AttributeError, OverflowError):
            raise InvalidRecord(f"记录 {index} 字段无效或会话元数据不一致") from None
    if not grouped:
        raise ValueError("empty export")
    reviews = []
    for cid, rows in grouped.items():
        data = metadata[cid]
        # 同一时刻、相同角色且内容相同的重复事件只计算一次，不按脱敏后的内容误合并。
        rows = sorted(dict.fromkeys(rows), key=lambda r: r[0])
        messages = []
        for _, role, content, _, _ in rows:
            if messages and messages[-1]["role"] == role:
                messages[-1]["content"] += "，" + content
            else:
                messages.append(dict(role=role, content=content))
        quality, reasons = grade(data, messages, any(row[3] for row in rows))
        bindings = {k: identifier(key, k, [tenant, data[k].casefold()]) for k in IDENTITY if data[k]}
        case = dict(
            id=bindings.pop("conversation_id"),
            links=bindings,
            start=rows[0][0],
            end=rows[-1][0],
            grade=quality,
            reasons=reasons,
            turns=len(rows),
            messages=[] if quality == "D" else messages,
        )
        reviews.append(
            dict(
                case=case,
                signature=mac(key, "review", case),
                decision="pending",
                label=suggestion(case["messages"]),
            )
        )
    return sorted(reviews, key=lambda item: item["case"]["id"])
