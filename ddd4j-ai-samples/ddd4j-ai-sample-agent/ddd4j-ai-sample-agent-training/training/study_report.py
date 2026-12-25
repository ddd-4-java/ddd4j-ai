"""离线复核多种子试验的每一对轨迹。缺测、跨组和同分换题都不能算作无损节省。"""

import argparse
import os
from collections import Counter
from pathlib import Path
from statistics import mean, pstdev

from corpus import load_bundle
from dataset import clean, metrics, read, score
from history import external, key_from
from run import OPTIONS, digest
from study import checked_plan, model_for, seal, usage, verify
from study_data import ledgers, prepare_study


def paired(before, after):
    if not before or [r["id"] for r in before] != [r["id"] for r in after]:
        raise ValueError("suite mismatch")
    left, right = usage(before), usage(after)
    complete = left["total"] is not None and right["total"] is not None
    lost, gained, paths, alarms, common = [], [], [], [], []
    for i, (a, b) in enumerate(zip(before, after), 1):
        if a["solved"] and not b["solved"]:
            lost.append(i)
        if not a["solved"] and b["solved"]:
            gained.append(i)
        if any(a[field] and not b[field] for field in ("selection", "arguments")):
            paths.append(i)
        if b["error"] and not a["error"]:
            alarms.append(i)
        if a["solved"] and b["solved"] and a["rounds"] == b["rounds"]:
            common.append((a, b))
    matched = [usage(group) for group in zip(*common)] if common else []
    result = {
        "improved": gained,
        "regressed": lost,
        "tool_regressions": paths,
        "new_errors": alarms,
        "common_solved": len(common),
        "non_regression": complete and not (lost or paths or alarms),
        "all_saved": left["total"] - right["total"] if complete else None,
        "matched_saved": None,
        "matched_percent": None,
    }
    if matched and all(v["total"] is not None for v in matched) and matched[0]["total"]:
        a, b = matched
        saved = a["total"] - b["total"]
        result.update(
            matched_before=a,
            matched_after=b,
            matched_saved=saved,
            matched_percent=round(100 * saved / a["total"], 2),
            prompt_saved=a["prompt"] - b["prompt"],
            generation_saved=a["generation"] - b["generation"],
        )
    return result


def summarize(rows):
    return {
        "metrics": metrics(rows),
        "usage": usage(rows),
        "reasons": dict(Counter(row["diagnostic"]["reason"] for row in rows)),
        "failures": [
            dict(number=i, intent=row["intent"], **row["diagnostic"])
            for i, row in enumerate(rows, 1)
            if not row["solved"]
        ],
        "by_intent": {
            intent: metrics([r for r in rows if r["intent"] == intent])
            for intent in sorted({r["intent"] for r in rows})
        },
    }


def spread(values):
    return {
        "mean": round(mean(values), 3),
        "stddev": round(pstdev(values), 3),
        "low": min(values),
        "high": max(values),
    }


def stability(groups):
    if not groups or any([row["id"] for row in g] != [row["id"] for row in groups[0]] for g in groups):
        raise ValueError("inconsistent seeds")
    counts = [sum(row["solved"] for row in items) for items in zip(*groups)]
    costs = [usage(g)["total"] for g in groups]
    return {
        "solved": spread([sum(r["solved"] for r in g) for g in groups]),
        "always_pass": sum(n == len(groups) for n in counts),
        "always_fail": [i for i, n in enumerate(counts, 1) if not n],
        "unstable": [i for i, n in enumerate(counts, 1) if 0 < n < len(groups)],
        "total_tokens": spread(costs) if None not in costs else None,
    }


def verified_rows(root, key, plan, model, fmt, tag, checksum):
    out = root / "measurements" / model / fmt
    run = verify(out / "run.json", key)
    if (
        run["plan"] != digest(root / "plan.json")
        or run["options"] != OPTIONS
        or run["sources"] != plan["sources"]
        or run["tag"] != tag
        or run["model"] != checksum
        or run["format"] != fmt
    ):
        raise ValueError("incompatible deployment or trial")
    names = {suite + ".jsonl" for suite in plan["suites"]}
    if set(run["files"]) != names or any(digest(out / k) != v for k, v in run["files"].items()):
        raise ValueError("changed or incomplete run")
    result = {}
    for suite, size in plan["suites"].items():
        cases = read(root / f"{suite}.jsonl")
        traces = read(out / f"{suite}.jsonl")
        if len(cases) != size or len(traces) != size:
            raise ValueError("invalid split")
        rows = []
        for case, trace in zip(cases, traces):
            if (trace["id"], trace["model"], trace["question"]) != (case["id"], tag, case["question"]):
                raise ValueError("different item, model or question")
            rows.append(
                dict(
                    score(case, trace),
                    intent=case["intent"],
                    rounds=trace["rounds"],
                    usage=trace.get("usage", []),
                )
            )
        result[suite] = rows
    return result


def verify_training(root, plan, bundle):
    """从签名审核行和固定模板重建监督目标，独立复查原始基座调用和分区。"""
    with ledgers():
        training, suites = prepare_study(bundle)
    if training != read(root / "training.jsonl") or any(
        cases != read(root / (name + ".jsonl")) for name, cases in suites.items()
    ):
        raise ValueError("changed training targets or evaluation membership")
    traces = read(root / "trajectories.jsonl")
    if any(t["model"] != plan["base"] for t in traces):
        raise ValueError("different baseline model")
    with ledgers("practice"):
        confirmed = {row["id"] for row in bundle.train}
        samples, _ = clean(
            training, traces, reviewed=True, synthetic={r["id"] for r in training} - confirmed
        )
    if samples != read(root / "train.jsonl"):
        raise ValueError("changed supervised messages")
    return {
        "requests": len(traces),
        "avoided_requests": len(traces) * (len(plan["targets"]) - 1),
        "usage": usage(traces),
    }


def analyze(root, key, plan):
    data = {}
    models = {}
    for model in ["base", "control", *plan["targets"]]:
        tag, checksum = model_for(root, plan, key, model)
        if checksum in models.values():
            raise ValueError("different seeds must produce distinct deployed weights")
        models[model] = checksum
        data[model] = {
            fmt: verified_rows(root, key, plan, model, fmt, tag, checksum) for fmt in plan["formats"]
        }
    report = {"plan": digest(root / "plan.json"), "models": models, "suites": {}}
    for suite, n in plan["suites"].items():
        scores = {k: {fmt: groups[suite] for fmt, groups in runs.items()} for k, runs in data.items()}
        report["suites"][suite] = {
            "n": n,
            "scores": {
                k: {fmt: summarize(v) for fmt, v in by_format.items()}
                for k, by_format in scores.items()
            },
            "format_pairs": {k: paired(v["standard"], v["compact"]) for k, v in scores.items()},
            "vs_previous": {
                k: paired(scores["control"]["standard"], scores[k]["standard"]) for k in plan["targets"]
            },
            "stability": {
                fmt: stability([scores[k][fmt] for k in plan["targets"]]) for fmt in plan["formats"]
            },
        }
    report["compact_accepted"] = all(
        pair["non_regression"] and (pair["all_saved"] or 0) > 0 and (pair["matched_saved"] or 0) > 0
        for group in report["suites"].values()
        for key_id, pair in group["format_pairs"].items()
        if key_id in plan["targets"]
    )
    return report


def markdown(report):
    """静态阅读版只显示题序、统计和错因，不包含轨迹内容与客户资料。"""
    suites = {"regression": "原回归组", "probes": "补充诊断组", "independent": "独立评测组"}
    labels = {"base": "基座", "control": "上轮微调"}
    formats = {"standard": "标准", "compact": "紧凑"}
    verdict = (
        "所有新种子均通过配对检查" if report["compact_accepted"] else "未通过全部配对检查，保留标准格式"
    )
    lines = [
        "# 订单客服多种子评测",
        "",
        "**" + verdict + "。**",
        "",
        "按题组独立计分。工具列要求路径和实参同时正确。用量缺失的运行不计算全组节省。",
        "配对只统计两边都通过且调用轮数相同的题，序号从 1 开始。标准差按本次全部种子计算。",
    ]
    if "collection" in report:
        cost = report["collection"]
        stats = cost["usage"]
        lines += [
            "",
            (
                f"基座采集 {cost['requests']} 次，所有种子复用。相对逐种子重复采集，少请求 "
                f"{cost['avoided_requests']} 次。{stats['metered_rounds']} 轮实测共 "
                f"{stats['observed']:,} token，含已经计量的失败轮次。"
                f"有 {stats['missing']} 道题缺少完整用量，不按零计费。"
            ),
        ]
    for suite, group in report["suites"].items():
        lines += [
            "",
            f"## {suites[suite]}（{group['n']} 题）",
            "",
            "| 模型或种子 | 格式 | 通过 | 工具 | 异常 / 缺量 | 输入 | 生成 | 总 token | 轮数 |",
            "| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
        ]
        failures = []
        for label, scores in group["scores"].items():
            title = labels.get(label, label)
            for fmt, sample in scores.items():
                m, cost = sample["metrics"], sample["usage"]
                tokens = (
                    "— | — | 用量不完整"
                    if cost["missing"]
                    else (f"{cost['prompt']:,} | {cost['generation']:,} | {cost['total']:,}")
                )
                calls = m["tool_cases"]
                tools = round(m["tool_arguments"] * calls) if calls else 0
                lines.append(
                    f"| {title} | {formats[fmt]} | {m['solved']}/{m['n']} | {tools}/{calls} | "
                    f"{m['errors']} / {cost['missing']} | {tokens} | {cost['rounds']} |"
                )
                if sample["failures"]:
                    details = "、".join(f"{r['number']} {r['reason']}" for r in sample["failures"])
                    failures.append(f"- {title} {formats[fmt]}　{details}")
        lines += [
            "",
            "| 模型或种子 | 配对题数 | 配对节省 token | 节省比例 | 改善题号 | 退步题号 | 工具退步题号 |",
            "| --- | ---: | ---: | ---: | --- | --- | --- |",
        ]
        for label, pair in group["format_pairs"].items():
            pct = "—" if pair["matched_percent"] is None else f"{pair['matched_percent']:.2f}%"
            columns = [
                "、".join(map(str, pair[k])) or "无"
                for k in ("improved", "regressed", "tool_regressions")
            ]
            saved = pair["matched_saved"] if pair["matched_saved"] is not None else "—"
            lines.append(
                f"| {labels.get(label, label)} | {pair['common_solved']} | {saved} | {pct} | "
                + " | ".join(columns)
                + " |"
            )
        lines += [""]
        for fmt, summary in group["stability"].items():
            s = summary["solved"]
            lines.append(
                f"- {formats[fmt]}格式平均通过 {s['mean']:.2f} 题，标准差 {s['stddev']:.2f}，"
                f"范围 {s['low']} 至 {s['high']} 题。所有种子都通过 {summary['always_pass']} 题，"
                f"有 {len(summary['unstable'])} 题随种子变化。"
            )
        if failures:
            lines.extend(["", "### 未通过的题目与首个偏差", "", *failures])
    lines += [
        "",
        "原始协议与逐题调用见同目录受控轨迹。对照详情及按意图指标见 [report.json](report.json)。",
    ]
    return "\n".join(lines) + "\n"


def require_compact(report):
    if report["compact_accepted"] is not True:
        raise SystemExit("紧凑格式未通过全部种子与题组的质量和用量检查，请保留标准格式。")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ("dataset", "key-file", "output"):
        cli.add_argument("--" + name, type=Path, required=True)
    cli.add_argument("--verify", action="store_true", help="只读复核已有报告")
    cli.add_argument(
        "--require-compact", action="store_true", help="紧凑格式未满足质量与节省条件时非零退出"
    )
    args = cli.parse_args()
    key = key_from(args.key_file)
    root = external(args.output)
    bundle = load_bundle(external(args.dataset), key)
    plan = checked_plan(root, key, bundle)
    with ledgers("evaluation"):
        report = analyze(root, key, plan)
    report["collection"] = verify_training(root, plan, bundle)
    if args.verify:
        if verify(root / "report.json", key) != report or (root / "report.md").read_text(
            encoding="utf-8"
        ) != markdown(report):
            raise ValueError("report differs from signed sources")
        print("已核验全部模型、训练目标、轨迹、计量及报告。")
    else:
        seal(root / "report.json", key, report)
        with (root / "report.md").open("x", encoding="utf-8") as handle:
            handle.write(markdown(report))
        for suite, data in report["suites"].items():
            print(suite, data["n"], data["stability"])
    print("compact accepted for this cohort:", report["compact_accepted"])
    if args.require_compact:
        require_compact(report)


if __name__ == "__main__":
    os.umask(0o077)
    main()
