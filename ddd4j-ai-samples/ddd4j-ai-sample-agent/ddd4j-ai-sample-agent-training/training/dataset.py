"""处理固定示例或本地脱敏且复核通过的数据包，禁止直接输入聊天原文。"""
import json
import math
import re
import unicodedata
from contextvars import ContextVar
from pathlib import Path

ROOT = Path(__file__).resolve().parent
LEDGER = dict(line.split("=", 1) for line in
              (ROOT.parent / "src/main/resources/orders.properties").read_text(encoding="utf-8").splitlines()
              if line and not line.startswith("#"))
CURRENT_LEDGER = ContextVar("order_ledger", default=LEDGER)
TOOLS = {"query_order": "id", "query_logistics": "number", "search_shipping_policy": "warehouse"}
IDENTIFIER = re.compile(r"DDD\d+|SF-\d+", re.IGNORECASE)
SENSITIVE = re.compile(r"[\w.+-]+@[\w.-]+|1[3-9]\d{9}|\d{15,}|(?:bearer |sk-|api[_-]?key|<\||<think|<tool_)", re.IGNORECASE)


def read(path):
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def save(path, rows):
    with path.open("x", encoding="utf-8") as dest:
        for row in rows:
            print(json.dumps(row, ensure_ascii=False), file=dest)


def normalize(text):
    return re.sub(r"[\s，,。!?！？、]", "", unicodedata.normalize("NFKC", text)).casefold()


def partition(train=None, holdout=None):
    """按业务标识和去编号后的问题检查串集，绝不在训练后挑选留出题。"""
    train = read(ROOT / "datasets/train.jsonl") if train is None else train
    holdout = read(ROOT / "evaluation/holdout.jsonl") if holdout is None else holdout
    ids, previous = set(), set()
    for split in (train, holdout):
        seen, questions = set(), set()
        if not split:
            raise ValueError("empty split")
        for row in split:
            raw = json.dumps(row, ensure_ascii=False)
            question = normalize(row["question"])
            if not question or SENSITIVE.search(raw) or row["id"] in ids or question in questions:
                raise ValueError("empty, duplicate or sensitive case")
            ids.add(row["id"])
            questions.add(question)
            seen.add(IDENTIFIER.sub("#", question))
            seen.update(s.upper() for s in IDENTIFIER.findall(raw))
            if (not row["facts"] or not all(normalize(fact) for fact in row["facts"])
                    or not grounded(row, row["answer"])):
                raise ValueError("invalid approved answer: " + row["id"])
        if previous & seen:
            raise ValueError("train/holdout overlap")
        previous.update(seen)
    return train, holdout


def result(name, value):
    ledger = CURRENT_LEDGER.get()
    if name == "query_order":
        return ledger.get("order." + value, "未找到该订单，请核实编号")
    if name == "query_logistics":
        return ledger["logistics." + value]
    if name == "search_shipping_policy":
        return ledger["policy." + value.removesuffix("仓")]
    raise ValueError("unknown tool")


def tool_content(name, value):
    # AgentScope 将 Java String 工具结果编码成 JSON 字符串，保留和推理时相同的引号。
    return json.dumps(result(name, value), ensure_ascii=False)


def example(row):
    """审核示范从同一台账取工具结果。模型实测数据始终单独保存。"""
    messages = [{"role": "user", "content": row["question"]}]
    for i, (name, value) in enumerate(row["steps"]):
        key = f"ref-{i}"
        function = {"name": name, "arguments": {TOOLS[name]: value}}
        messages += [{"role": "assistant", "content": "", "tool_calls": [
            {"id": key, "type": "function", "function": function}]},
            {"role": "tool", "tool_call_id": key, "content": tool_content(name, value)}]
    return messages + [{"role": "assistant", "content": row["answer"]}]


def grounded(row, text):
    plain = normalize(text)
    if not text or SENSITIVE.search(text) or not all(normalize(f) in plain for f in row["facts"]):
        return False
    if row.get("intent") == "presale" and "起算" in row["facts"] and (
        not re.search(r"到货(?:日期|时间|日|后)?起算", plain) or re.search(r"付款|下单|已寄出|物流号sf", plain)
    ):
        return False
    if "bindings" in row:
        # 逐项绑定答案。仅命中两个编号与两个事实的无序集合无法证明对应关系。
        bindings = row["bindings"]
        parts = re.split(r"(?=" + "|".join(re.escape(key) for key, _ in bindings) + ")", text)
        if len(parts) != len(bindings) + 1:
            return False
        for part, (key, fact) in zip(parts[1:], bindings):
            if not part.startswith(key) or normalize(fact) not in normalize(part):
                return False
            status = "已发货" if row["intent"] == "multi_order" else "运输中"
            if status not in normalize(part) or "未发货" in part or "未找到" in part:
                return False
            if any(other in part for _, other in bindings if other != fact):
                return False
    allowed = row["question"] + "".join(result(*step) for step in row["steps"])
    if set(IDENTIFIER.findall(text)) - set(IDENTIFIER.findall(allowed)):
        return False
    if re.search(r"退款|赔偿|保证送达|一定送达|已签收", plain):
        return False
    if not row["steps"] or "未找到" in allowed:
        return not re.search(r"已发货|在途|运输中|物流号sf|小时|到达|明天|已送", plain)
    if "未发货" in allowed and ("已发货" in plain or "运输中" in plain):
        return False
    return set(re.findall(r"\d+小时", plain)) <= set(re.findall(r"\d+小时", normalize(allowed)))


def explain(expected, functions, actions, outputs, ok, well_formed, solved, error):
    """判分后才定位第一处偏差。只保留工具枚举和步骤，不回传参数与原始内容。"""

    def reason(code, index=None):
        result = {"reason": code}
        if index is not None:
            want = expected[index][0] if index < len(expected) else None
            got = functions[index]["name"] if index < len(functions) else None
            result.update(
                step=index + 1, expected=want, actual=got if got in TOOLS or got is None else "other"
            )
        return result

    if solved:
        return reason("pass")
    if error:
        return reason("protocol" if error == "protocol" else "runtime")
    if not ok:
        return reason("transcript")
    for i, (name, value) in enumerate(expected):
        if i >= len(functions):
            return reason("missing_call", i)
        fn = functions[i]
        actual, args = fn["name"], fn["arguments"]
        if name != actual:
            if actual == "query_order" and name == "query_logistics" and args == {"id": value}:
                return reason("waybill_as_order", i)
            if actual == "query_logistics" and name == "query_order" and args == {"number": value}:
                return reason("order_as_waybill", i)
            if actual == "search_shipping_policy" and name in ("query_order", "query_logistics"):
                prefix = re.split(r"\d", value, maxsplit=1)[0].rstrip("-_")
                if prefix and args in ({"warehouse": prefix}, {"warehouse": value}):
                    return reason("identifier_as_warehouse", i)
            if actual in [tool for tool, _ in expected]:
                return reason("tool_order", i)
            return reason("wrong_tool", i)
        if not accepted_arguments(name, value, args):
            return reason("wrong_argument", i)
        if (
            i >= len(outputs)
            or actions[i]["id"] != outputs[i].get("tool_call_id")
            or outputs[i]["content"].strip() != tool_content(name, value)
            or any(a["id"] == actions[i]["id"] for a in actions[:i])
        ):
            return reason("tool_result", i)
    if len(functions) > len(expected):
        return reason("extra_call", len(expected))
    return reason("facts" if well_formed else "transcript")


def accepted_arguments(name, value, args):
    return args == {TOOLS[name]: value} or (
        name == "search_shipping_policy" and args == {"warehouse": value + "仓"}
    )


def score(row, trace):
    """整条路径评分，附加调用、错序、无结果和伪造回填分别可见。"""
    messages = trace["messages"]
    actions = [item for m in messages for item in m.get("tool_calls", [])]
    outputs = [m for m in messages if m["role"] == "tool"]
    functions = [a["function"] for a in actions]
    expected = row["steps"]
    actual = [f["name"] for f in functions]
    selection = actual == [name for name, _ in expected]
    if len(expected) == 3 and actual == [expected[i][0] for i in (0, 2, 1)]:
        expected = [expected[i] for i in (0, 2, 1)]
        selection = True
    arguments = selection
    for fn, (name, value) in zip(functions, expected):
        arguments = arguments and accepted_arguments(name, value, fn["arguments"])
    returned = (
        len(actions) == len(outputs)
        and len({a["id"] for a in actions}) == len(actions)
        and all(
            a["id"] == o["tool_call_id"] and o["content"].strip() == tool_content(*step)
            for a, o, step in zip(actions, outputs, expected)
        )
    )
    # 每轮一条工具调用及其对应结果。中途插入用户消息或未授权字段时不采纳。
    roles = ["user"] + ["assistant", "tool"] * len(actions) + ["assistant"]
    well_formed = (
        [m["role"] for m in messages] == roles
        and all(len(m.get("tool_calls", [])) == 1 for m in messages[1:-1:2])
        and not messages[-1].get("tool_calls")
    )
    answer = messages[-1].get("content", "") if messages and messages[-1]["role"] == "assistant" else ""
    ok = (
        not trace["error"]
        and bool(messages)
        and messages[0] == {"role": "user", "content": row["question"]}
    )
    solved = ok and well_formed and arguments and returned and grounded(row, answer)
    return {
        "id": row["id"],
        "required": bool(expected),
        "selection": ok and selection,
        "arguments": ok and arguments,
        "solved": solved,
        "error": trace["error"],
        "tokens": trace["tokens"],
        "elapsed_ms": trace["elapsed_ms"],
        "diagnostic": explain(
            expected, functions, actions, outputs, ok, well_formed, solved, trace["error"]
        ),
    }


def clean(rows, traces, reviewed=False, synthetic=frozenset()):
    """原始预测未通过校验时仅取独立审核的示范，不把预测当标签。"""
    cases = {r["id"]: r for r in rows}
    if synthetic and (not reviewed or not synthetic <= cases.keys()):
        raise ValueError("unexpected demonstration ids")
    samples, seen = [], set()
    duplicates = 0
    for trace in traces:
        case = cases.get(trace["id"])
        if not case or trace["question"] != case["question"]:
            raise ValueError("unknown case or holdout")
        if trace["id"] in seen:
            duplicates += 1
            continue
        seen.add(trace["id"])
        verified = (
            not SENSITIVE.search(json.dumps(trace["messages"], ensure_ascii=False))
            and score(case, trace)["solved"]
        )
        if reviewed:
            # 历史数据的监督目标固定为复核过的业务标签及台账示范，基座回答只作对照。
            samples.append(
                {
                    "id": case["id"],
                    "source": "synthetic" if case["id"] in synthetic else "reviewed",
                    "intent": case["intent"],
                    "baseline_pass": bool(verified),
                    "messages": example(case),
                }
            )
        else:
            samples.append(
                {
                    "id": case["id"],
                    "source": "verified" if verified else "reference",
                    "messages": trace["messages"] if verified else example(case),
                }
            )
    if seen != cases.keys():
        raise ValueError("missing training runs")
    if reviewed:
        counts = {
            "reviewed": len(samples) - len(synthetic),
            "baseline_pass": sum(x["baseline_pass"] for x in samples),
            "duplicates": duplicates,
        }
        if synthetic:
            counts["synthetic"] = len(synthetic)
        return samples, counts
    n = sum(x["source"] == "verified" for x in samples)
    return samples, {"verified": n, "reference": len(samples) - n, "duplicates": duplicates}


def metrics(results):
    calls = [r for r in results if r["required"]]
    delays = sorted(r["elapsed_ms"] for r in results)
    tokens = [r["tokens"] for r in results if r["tokens"] is not None]

    def rate(group, key):
        return round(sum(r[key] for r in group) / len(group), 4) if group else None

    return {
        "n": len(results),
        "tool_cases": len(calls),
        "tool_selection": rate(calls, "selection"),
        "tool_arguments": rate(calls, "arguments"),
        "completion": rate(results, "solved"),
        "solved": sum(r["solved"] for r in results),
        "errors": sum(bool(r["error"]) for r in results),
        "total_tokens": sum(tokens),
        "missing_usage": len(results) - len(tokens),
        "mean_ms": round(sum(delays) / len(results)),
        "p95_ms": delays[math.ceil(0.95 * len(delays)) - 1],
    }
