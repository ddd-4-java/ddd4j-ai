"""核对两个已完成的历史实验，比较训练目标与同题判定。只输出计数和题序。"""

import argparse
import json
import os
from pathlib import Path

from assessment import verified_report
from conversations import unique_keys
from corpus import load_bundle
from dataset import example, read
from history import external, key_from, store
from routing import check_split
from run import OPTIONS, digest


def changes(before, after):
    def index(rows):
        items = {r["id"]: r["messages"] for r in rows}
        if len(items) != len(rows):
            raise ValueError("repeated training sample")
        return items

    left, right = index(before), index(after)
    shared = left.keys() & right.keys()
    return {
        "added": len(right.keys() - shared),
        "removed": len(left.keys() - shared),
        "shared": len(shared),
        "questions": sum(left[i][0] != right[i][0] for i in shared),
        "paths": sum(left[i][1:-1] != right[i][1:-1] for i in shared),
        "answers": sum(left[i][-1] != right[i][-1] for i in shared),
    }


def compatible(before, after):
    if before != after:
        raise ValueError("different holdout, base, contract or options")


def experiment(folder, version, key):
    folder = external(folder)
    data = load_bundle(external(version), key)
    manifest = json.loads((folder / "manifest.json").read_bytes(), object_pairs_hook=unique_keys)
    if manifest["inputs"] != data.hashes:
        raise ValueError("unbound dataset")
    extras = "tool-examples.jsonl" in manifest["outputs"]
    for name in ["train.jsonl", "contract.json"] + (["tool-examples.jsonl"] if extras else []):
        if digest(folder / name) != manifest["outputs"][name]:
            raise ValueError("changed training artifact")
    extra = read(folder / "tool-examples.jsonl") if extras else []
    training = read(folder / "train.jsonl")
    cases = data.train + extra
    if extras:
        check_split(cases, data.holdout)
    if len(training) != len(cases):
        raise ValueError("incomplete training input")
    for i, (sample, case) in enumerate(zip(training, cases)):
        source = "reviewed" if i < len(data.train) else "synthetic"
        if (
            sample["id"] != case["id"]
            or sample["messages"] != example(case)
            or sample["source"] != source
        ):
            raise ValueError("different target or sample source")
    models, report, diagnostics = verified_report(data, folder / "comparison.json")
    base, tuned = models.values()
    conditions = {
        "holdout": data.hashes["holdout.jsonl"],
        "base": base,
        "contract": manifest["outputs"]["contract.json"],
        "options": OPTIONS,
    }
    summary = {"model": tuned, "metrics": report["tuned"], "reasons": diagnostics["tuned"]}
    return conditions, training, summary, [pair["tuned"] for pair in diagnostics["cases"]]


def contrast(before, after):
    compatible(before[0], after[0])
    outcomes = []
    for number, (a, b) in enumerate(zip(before[3], after[3]), 1):
        if a["reason"] == b["reason"] == "pass":
            continue
        status = (
            "regressed" if a["reason"] == "pass" else "improved" if b["reason"] == "pass" else "failed"
        )
        outcomes.append({"number": number, "before": a, "after": b, "change": status})
    return {
        "conditions": before[0],
        "training": changes(before[1], after[1]),
        "before": before[2],
        "after": after[2],
        "cases": outcomes,
    }


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for flag in ("before", "after", "before-dataset", "after-dataset", "key-file", "output"):
        cli.add_argument("--" + flag, type=Path, required=True)
    args = cli.parse_args()
    key = key_from(args.key_file)
    result = contrast(
        experiment(args.before, args.before_dataset, key),
        experiment(args.after, args.after_dataset, key),
    )
    store(external(args.output), result)
    print(
        "同题核验通过，完整任务通过数",
        result["before"]["metrics"]["solved"],
        "→",
        result["after"]["metrics"]["solved"],
    )


if __name__ == "__main__":
    os.umask(0o077)
    try:
        main()
    except (ValueError, OSError, TypeError, KeyError, AttributeError, IndexError, RecursionError):
        raise SystemExit(
            "对比失败，请核对签名、训练材料、轨迹与实验条件。输出需使用仓库外新文件。"
        ) from None
