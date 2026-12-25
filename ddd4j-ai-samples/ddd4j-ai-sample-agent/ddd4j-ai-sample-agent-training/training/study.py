"""订单客服固定配方、多种子训练与配对回放。所有制品保存在仓库外。"""

import argparse
import hmac
import json
import os
import shutil
from pathlib import Path

from compare_runs import experiment
from conversations import mac, unique_keys
from corpus import load_bundle
from dataset import clean, read, save
from history import external, key_from
from routing import DIAGNOSTIC, TRAINING
from run import OPTIONS, SHA256, check_tag, deploy, digest, manifest, store, tags
from runtime import replay
from study_data import FILES, TABLES, ledgers, prepare_study
from train import train


def parse_seeds(values):
    seeds = [int(v) for v in values.split(",")]
    if len(set(seeds)) != len(seeds) or len(seeds) < 2 or not all(0 <= s < 2**32 for s in seeds):
        raise ValueError("provide at least two distinct uint32 seeds")
    return seeds


def usage(traces):
    prompt = generated = missing = rounds = observed = metered = 0
    for trace in traces:
        counts = trace.get("usage", [])
        if type(trace["rounds"]) is not int or len(counts) > trace["rounds"]:
            raise ValueError("invalid round count")
        rounds += trace["rounds"]
        for pair in counts:
            if len(pair) != 2 or any(v is not None and (type(v) is not int or v < 0) for v in pair):
                raise ValueError("invalid per-turn usage")
            if None not in pair:
                observed += sum(pair)
                metered += 1
        # 协议失败也可能已经产生用量。单列可观测费用，不补零、不计为完整样本。
        if trace["tokens"] is None:
            missing += 1
            continue
        if not counts or len(counts) != trace["rounds"] or any(None in pair for pair in counts):
            raise ValueError("incomplete per-turn usage")
        inputs, outputs = map(sum, zip(*counts))
        if type(trace["tokens"]) is not int or inputs + outputs != trace["tokens"]:
            raise ValueError("usage mismatch")
        prompt += inputs
        generated += outputs
    return {
        "prompt": prompt,
        "generation": generated,
        "rounds": rounds,
        "missing": missing,
        "observed": observed,
        "metered_rounds": metered,
        "total": None if missing else prompt + generated,
    }


def load(path):
    return json.loads(path.read_bytes(), object_pairs_hook=unique_keys)


def sources():
    return {p.name: digest(p) for p in (TRAINING, DIAGNOSTIC, *FILES.values(), *TABLES.values())}


def seal(path, key, value):
    store(path, dict(value, signature=mac(key, "order-study", value)))


def verify(path, key):
    data = load(path)
    if not hmac.compare_digest(data.pop("signature"), mac(key, "order-study", data)):
        raise ValueError("invalid study signature")
    return data


def base_files(base):
    return {
        f: digest(base / f)
        for f in ("model.safetensors", "tokenizer.json", "tokenizer_config.json", "config.json")
    }


def tokenizer_for(base):
    from transformers import AutoTokenizer

    return AutoTokenizer.from_pretrained(base, local_files_only=True)


def freeze(args, root, key, bundle):
    prior = external(args.prior)
    previous = experiment(prior, args.dataset, key)
    models = load(prior / "comparison.json")["models"]
    base, control = models
    installed = tags()
    if any(installed.get(name) != checksum for name, checksum in models.items()):
        raise ValueError("prior models changed")
    weights = base_files(args.base)
    if weights["model.safetensors"] != SHA256 or weights != load(prior / "manifest.json")["base"]:
        raise ValueError("different base")
    targets = {str(seed): f"ddd4j-order:{args.id}-{seed}" for seed in args.seeds}
    for target in targets.values():
        check_tag(target)
        if target in installed:
            raise FileExistsError(target)
    with ledgers():
        training, suites = prepare_study(bundle)
    root.mkdir(mode=0o700, parents=True)
    for name, rows in suites.items():
        save(root / f"{name}.jsonl", rows)
    save(root / "training.jsonl", training)
    with ledgers("practice"):
        contract, traces, _ = replay(
            base, tokenizer_for(args.base), training, root / "trajectories.jsonl", study="practice"
        )
        confirmed = {r["id"] for r in bundle.train}
        samples, counts = clean(
            training, traces, reviewed=True, synthetic={r["id"] for r in training} - confirmed
        )
    # 通用多编号说明可能影响基座调用，原监督消息及顺序必须逐条一致。
    targets_before = [(r["id"], r["messages"]) for r in previous[1]]
    targets_now = [(r["id"], r["messages"]) for r in samples[: len(previous[1])]]
    if targets_before != targets_now:
        raise ValueError("different prior supervision")
    if installed[base] != tags()[base] or contract["tools"] != load(prior / "contract.json")["tools"]:
        raise ValueError("base or tools changed")
    save(root / "train.jsonl", samples)
    store(root / "contract.json", contract)
    store(root / "cleaning.json", counts)
    recipe = {
        "base": base,
        "control": control,
        "models": models,
        "targets": targets,
        "epochs": args.epochs,
        "dataset": bundle.hashes,
        "weights": weights,
        "options": OPTIONS,
        "sources": sources(),
        "formats": ["standard", "compact"],
        "suites": {k: len(v) for k, v in suites.items()},
        "files": {p.name: digest(p) for p in sorted(root.iterdir())},
    }
    seal(root / "plan.json", key, recipe)
    print("frozen", counts, recipe["suites"], list(targets))


def checked_plan(root, key, bundle):
    plan = verify(root / "plan.json", key)
    if plan["dataset"] != bundle.hashes or plan["sources"] != sources() or plan["options"] != OPTIONS:
        raise ValueError("inputs changed after freeze")
    if any(digest(root / name) != value for name, value in plan["files"].items()):
        raise ValueError("changed study file")
    return plan


def fit(args, root, key, bundle, plan):
    seed = str(args.seed)
    target = plan["targets"][seed]
    if base_files(args.base) != plan["weights"] or target in tags():
        raise ValueError("different base or occupied target")
    folder = root / f"seed-{seed}"
    folder.mkdir()
    for name in ("train.jsonl", "cleaning.json", "contract.json"):
        shutil.copyfile(root / name, folder / name)
    samples = read(folder / "train.jsonl")
    train(
        args.base,
        tokenizer_for(args.base),
        load(folder / "contract.json"),
        samples,
        folder,
        epochs=plan["epochs"],
        device=args.device,
        seed=args.seed,
    )
    info = manifest(args.base, folder, bundle)
    info.update(source="study", plan=digest(root / "plan.json"), seed=args.seed, tag=target)
    info["outputs"]["loss.json"] = digest(folder / "loss.json")
    info["model"] = deploy(folder / "merged", target)
    seal(folder / "manifest.json", key, info)
    print("trained", target, info["model"])


def model_for(root, plan, key, label):
    if label in ("base", "control"):
        tag = plan[label]
        return tag, plan["models"][tag]
    if label not in plan["targets"]:
        raise ValueError("unknown seed")
    folder = root / f"seed-{label}"
    data = verify(folder / "manifest.json", key)
    loss = load(folder / "loss.json")
    if (
        data["plan"] != digest(root / "plan.json")
        or data["base"] != plan["weights"]
        or data["inputs"] != plan["dataset"]
        or data["tag"] != plan["targets"][label]
        or data["seed"] != loss["seed"]
        or str(loss["seed"]) != label
        or loss["epochs"] != plan["epochs"]
        or any(
            data["outputs"][name] != plan["files"][name] for name in ("contract.json", "train.jsonl")
        )
    ):
        raise ValueError("unbound model, data or training seed")
    for name, signature in data["outputs"].items():
        if digest(folder / name) != signature:
            raise ValueError("changed model artifact")
    return data["tag"], data["model"]


def measure(args, root, key, plan):
    from runtime import local

    if base_files(args.base) != plan["weights"]:
        raise ValueError("different tokenizer or base")
    tag, checksum = model_for(root, plan, key, args.model)
    if tags().get(tag) != checksum:
        raise ValueError("model drift")
    tokenizer = tokenizer_for(args.base)
    contract = load(root / "contract.json")
    groups = {k: read(root / (k + ".jsonl")) for k in plan["suites"]}
    if {k: len(v) for k, v in groups.items()} != plan["suites"]:
        raise ValueError("different suite sizes")
    for fmt in plan["formats"]:
        out = root / "measurements" / args.model / fmt
        out.mkdir(parents=True)
        for suite, cases in groups.items():
            print("evaluating", args.model, fmt, suite, flush=True)
            local(
                "generate",
                {
                    "model": tag,
                    "raw": True,
                    "stream": False,
                    "prompt": "你好",
                    "options": dict(OPTIONS, num_predict=1),
                },
            )
            with ledgers("evaluation"):
                actual, traces, _ = replay(
                    tag,
                    tokenizer,
                    cases,
                    out / (suite + ".jsonl"),
                    study="evaluation",
                    compact=fmt == "compact",
                )
            if actual != contract or tags().get(tag) != checksum:
                raise ValueError("different prompt, tools or model")
            if [t["id"] for t in traces] != [r["id"] for r in cases]:
                raise ValueError("incomplete evaluation")
        seal(
            out / "run.json",
            key,
            {
                "tag": tag,
                "model": checksum,
                "format": fmt,
                "plan": digest(root / "plan.json"),
                "options": OPTIONS,
                "sources": sources(),
                "files": {p.name: digest(p) for p in out.glob("*.jsonl")},
            },
        )


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cmd = cli.add_subparsers(dest="action", required=True)
    freeze_cmd = cmd.add_parser("freeze")
    freeze_cmd.add_argument("--prior", type=Path, required=True)
    freeze_cmd.add_argument("--id", required=True)
    freeze_cmd.add_argument("--seeds", type=parse_seeds, default="42,137,2026")
    freeze_cmd.add_argument("--epochs", type=int, default=2)
    fit_cmd = cmd.add_parser("train")
    fit_cmd.add_argument("--seed", type=int, required=True)
    fit_cmd.add_argument("--device", choices=("auto", "cpu", "cuda", "mps"), default="auto")
    measure_cmd = cmd.add_parser("evaluate")
    measure_cmd.add_argument("--model", required=True, help="base、control 或冻结的训练种子")
    for sub in (freeze_cmd, fit_cmd, measure_cmd):
        sub.add_argument("--base", type=Path, required=True)
        sub.add_argument("--dataset", type=Path, required=True)
        sub.add_argument("--key-file", type=Path, required=True)
        sub.add_argument("--output", type=Path, required=True)
    args = cli.parse_args()
    key = key_from(args.key_file)
    bundle = load_bundle(external(args.dataset), key)
    root = external(args.output)
    if args.action == "freeze":
        if args.epochs < 1:
            cli.error("invalid epoch count")
        freeze(args, root, key, bundle)
        return
    plan = checked_plan(root, key, bundle)
    if args.action == "train":
        fit(args, root, key, bundle, plan)
    else:
        measure(args, root, key, plan)


if __name__ == "__main__":
    os.umask(0o077)
    main()
