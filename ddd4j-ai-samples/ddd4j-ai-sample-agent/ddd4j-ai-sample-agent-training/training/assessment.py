"""离线导入同一次回放的报告与轨迹。浏览器只接收重新计算的数值、分类和编号。"""

import json
import re
from pathlib import Path
from tempfile import TemporaryDirectory

from conversations import canonical, documents, unique_keys
from corpus import fingerprint, load_bundle
from dataset import score
from history import external, store
from run import OPTIONS, check_tag, compare
from studio import envelope, timestamp


def outcome(item):
    if item["error"]:
        return "error"
    if not item["selection"]:
        return "tool"
    if not item["arguments"]:
        return "arguments"
    return "pass" if item["solved"] else "facts"


def rescore(folder, model, rows):
    check_tag(model)
    path = folder / (model.split(":")[1] + ".jsonl")
    if path.is_symlink():
        raise ValueError("unexpected link")
    traces = [r for _, r in documents(path)]
    if len(traces) != len(rows):
        raise ValueError("incomplete replay")
    scores = []
    for row, trace in zip(rows, traces):
        if (trace["model"], trace["id"], trace["question"]) != (model, row["id"], row["question"]):
            raise ValueError("unexpected trace")
        for n in (trace["elapsed_ms"], trace["tokens"] if trace["tokens"] is not None else 0):
            if type(n) is not int or n < 0:
                raise ValueError("invalid usage")
        scores.append(score(row, trace))
    return scores


def verified_report(bundle, path):
    path = external(path)
    report = json.loads(path.read_bytes(), object_pairs_hook=unique_keys)
    if "suite" in report:
        raise ValueError("diagnostic probes cannot be imported as frozen scores")
    models = report["models"]
    if (
        report["holdout_sha256"] != bundle.hashes["holdout.jsonl"]
        or report["dataset_sha256"] != bundle.hashes["manifest.json"]
        or report["options"] != OPTIONS
        or len(models) != 2
        or len(set(models.values())) != 2
        or any(not re.fullmatch(r"[a-f0-9]{64}", digest) for digest in models.values())
    ):
        raise ValueError("incompatible report")
    before, after = [rescore(path.parent, tag, bundle.holdout) for tag in models]
    checked = compare(before, after, bundle.holdout)
    # 旧格式没有 diagnostics，必须重算。若有则逐项核验，保留原格式的报告去重标识。
    diagnostics = checked.pop("diagnostics")
    if "diagnostics" in report and canonical(diagnostics) != canonical(report["diagnostics"]):
        raise ValueError("inconsistent diagnoses")
    if any(canonical(expected) != canonical(report.get(name)) for name, expected in checked.items()):
        raise ValueError("inconsistent scores")
    return models, checked, diagnostics


def attach(desk, version, path):
    if not re.fullmatch(r"v[0-9]{4}", version):
        raise ValueError("invalid version")
    bundle = load_bundle(desk.home / "versions" / version, desk.key)
    models, checked, diagnostics = verified_report(bundle, path)
    numbers = {item["case"]["id"]: i for i, item in enumerate(desk.rows, 1)}
    cases = [
        {
            "no": numbers[r["id"]],
            "intent": r["intent"],
            "base": outcome(pair["base"]),
            "tuned": outcome(pair["tuned"]),
            "evidence": evidence,
        }
        for r, pair, evidence in zip(bundle.holdout, checked["details"], diagnostics["cases"])
    ]
    # 不转发轨迹、模型自由文本、标签名、错误原文或关联码。
    rid = fingerprint(canonical([version, models, checked]))
    card = {
        "version": version,
        "time": timestamp(),
        "id": rid,
        "dataset": bundle.hashes["manifest.json"],
        "diagnostics": {name: diagnostics[name] for name in ("base", "tuned")},
        "models": list(models.values()),
        "base": checked["base"],
        "tuned": checked["tuned"],
        "by_intent": checked["by_intent"],
        "cases": cases,
        "improved": len(checked["improved"]),
        "regressed": len(checked["regressed"]),
    }
    with desk._snapshot() as (_, versions, _):
        if not any(v["name"] == version and v["hashes"] == bundle.hashes for v in versions):
            raise ValueError("stale version")
        dest = desk.home / "reports" / (rid + ".json")
        if dest.exists():
            raise ValueError("duplicate report")
        with TemporaryDirectory(dir=desk.home) as tmp:
            temp = Path(tmp) / "report"
            store(temp, envelope(desk.key, desk.batch + ":" + rid, card))
            temp.rename(dest)
    return rid
