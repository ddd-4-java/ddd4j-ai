"""实际运行订单客服 LoRA 实验。仅使用本机 Ollama 和已下载的 Qwen3-0.6B。"""
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import threading
from collections import Counter
from importlib.metadata import version
from pathlib import Path

from corpus import load_bundle
from dataset import ROOT, clean, metrics, partition, save
from history import external, key_from
from routing import coverage, prepare
from runtime import OLLAMA, OPTIONS, gateway, local, replay
from train import train

SHA256 = "f47f71177f32bcd101b7573ec9171e6a57f4f4d31148d38e382306f42996874b"


def check_tag(tag):
    if not re.fullmatch(r"ddd4j-order:[a-z0-9][a-z0-9._-]{0,62}", tag) or tag.endswith("cloud"):
        raise ValueError("use a local ddd4j-order:<tag>")


def tags():
    return {m["name"]: m["digest"] for m in local("tags")["models"]}


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def store(path, value):
    with path.open("x", encoding="utf-8") as f:
        json.dump(value, f, ensure_ascii=False, indent=2)
        f.write("\n")


def dataset_for(folder, key_file):
    if folder is None and key_file is None:
        return None
    if folder is None or key_file is None:
        raise ValueError("--dataset and --key-file must be specified together")
    return load_bundle(external(folder), key_from(key_file))


def check_reference(reference, holdout_hash, models):
    if reference.get("holdout_sha256") != holdout_hash or reference.get("models") != models:
        raise ValueError("reference uses different holdout or models")


def manifest(base, output, bundle=None):
    """只记录复核需要的版本和内容摘要，不收集本地目录或运行环境变量。"""
    weights = ("adapter/adapter_model.safetensors", "adapter/adapter_config.json",
               "merged/model.safetensors", "merged/Modelfile", "train.jsonl", "contract.json")
    if (output/"tool-examples.jsonl").exists():
        weights += ("tool-examples.jsonl", "coverage.json")
    inputs = ("datasets/train.jsonl", "evaluation/holdout.jsonl", "../src/main/resources/orders.properties")
    return {
        "base": {name: digest(base/name) for name in
                 ("model.safetensors", "config.json", "tokenizer.json", "tokenizer_config.json")},
        "inputs": bundle.hashes if bundle else {name: digest(ROOT/name) for name in inputs},
        "source": "reviewed+synthetic" if "tool-examples.jsonl" in weights else "reviewed" if bundle else "builtin",
        "outputs": {name: digest(output/name) for name in weights},
        "packages": {name: version(name) for name in ("torch", "transformers", "peft", "accelerate")},
        "ollama": local("version")["version"]
    }


def deploy(folder, tag):
    """用自己的 Modelfile 导入本地文件，不执行模型目录内附带的命令或覆盖标签。"""
    check_tag(tag)
    if tag in tags():
        raise FileExistsError(tag)
    if not (folder/"model.safetensors").is_file():
        raise FileNotFoundError("model.safetensors")
    with tempfile.TemporaryDirectory() as tmp:
        # 只向 Ollama 提供允许的权重与配置，仓库缓存经常包含其他脚本和下载元数据。
        root = Path(tmp)
        for name in ("model.safetensors", "config.json", "generation_config.json", "tokenizer.json",
                     "tokenizer_config.json", "vocab.json", "merges.txt", "chat_template.jinja"):
            src = folder / name
            if src.is_file():
                try:
                    os.link(src.resolve(), root/name)
                except OSError:
                    shutil.copyfile(src, root/name)
        shutil.copyfile(ROOT/"export/Modelfile", root/"Modelfile")
        subprocess.run(
            ["ollama", "create", tag, "-f", "Modelfile"],
            cwd=root,
            env=dict(os.environ, OLLAMA_HOST=OLLAMA),
            check=True,
            timeout=600,
        )
    return tags()[tag]


def compare(before, after, holdout=None):
    if not before or [r["id"] for r in before] != [r["id"] for r in after]:
        raise ValueError("different holdout")

    def detail(score):
        return {name: value for name, value in score.items() if name != "diagnostic"}

    report = {
        "base": metrics(before),
        "tuned": metrics(after),
        "improved": [a["id"] for a, b in zip(before, after) if b["solved"] and not a["solved"]],
        "regressed": [a["id"] for a, b in zip(before, after) if a["solved"] and not b["solved"]],
        "details": [{"base": detail(a), "tuned": detail(b)} for a, b in zip(before, after)],
    }
    if all("diagnostic" in r for group in (before, after) for r in group):
        report["diagnostics"] = {
            "base": dict(Counter(r["diagnostic"]["reason"] for r in before)),
            "tuned": dict(Counter(r["diagnostic"]["reason"] for r in after)),
            "cases": [
                {"base": a["diagnostic"], "tuned": b["diagnostic"]} for a, b in zip(before, after)
            ],
        }
    if holdout is not None:
        report["by_intent"] = {}
        for intent in sorted({row["intent"] for row in holdout}):
            ids = {row["id"] for row in holdout if row["intent"] == intent}
            report["by_intent"][intent] = {
                name: metrics([r for r in group if r["id"] in ids])
                for name, group in zip(("base", "tuned"), (before, after))
            }
    return report


def evaluate(tokenizer, base, tuned, output, contract=None, bundle=None, reference=None, probes=None):
    check_tag(base)
    check_tag(tuned)
    installed = tags()
    if base not in installed or tuned not in installed:
        raise ValueError("local model not found")
    if installed[base] == installed[tuned]:
        raise ValueError("models must differ")
    holdout = bundle.holdout if bundle else partition()[1]
    holdout_hash = (
        bundle.hashes["holdout.jsonl"] if bundle else digest(ROOT / "evaluation/holdout.jsonl")
    )
    if probes is not None:
        holdout = probes
        save(output / "tool-probes.jsonl", probes)
        holdout_hash = digest(output / "tool-probes.jsonl")
    models = {t: installed[t] for t in (base, tuned)}
    if reference is not None:
        check_reference(reference, holdout_hash, models)
        suite = "tool-probes" if probes is not None else None
        if reference.get("suite") != suite or reference.get("options") != OPTIONS:
            raise ValueError("different evaluation suite or generation options")
        if reference.get("dataset_sha256") != (bundle.hashes["manifest.json"] if bundle else None):
            raise ValueError("different dataset manifest")
    scores = []
    for tag in [base, tuned]:
        # 加载和预热时间不计入样本延迟。两组都走同一个 Java 进程启动器和同一套模型参数。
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
        actual, _, results = replay(tag, tokenizer, holdout, output / (tag.split(":")[1] + ".jsonl"))
        if contract and contract != actual:
            raise ValueError("prompt or tools differ")
        contract = actual
        scores.append(results)
    if any(installed[tag] != tags().get(tag) for tag in [base, tuned]):
        raise ValueError("deployed model changed during replay")
    report = compare(*scores, holdout=holdout if bundle else None)
    report.update(models=models, options=OPTIONS, holdout_sha256=holdout_hash)
    if bundle:
        report["dataset_sha256"] = bundle.hashes["manifest.json"]
    if probes is not None:
        report["suite"] = "tool-probes"
    store(output / "comparison.json", report)
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="action", required=True)
    experiment = sub.add_parser("experiment", help="采集、清洗、训练、导出、部署和同题对比")
    experiment.add_argument("--base", type=Path, required=True)
    experiment.add_argument("--id", required=True, help="新实验编号，生成 base-编号 和 lora-编号 标签")
    experiment.add_argument(
        "--tool-examples", action="store_true", help="追加预先标注的沙箱工具选择示范，仅适用于签名历史包"
    )
    experiment.add_argument("--seed", type=int, default=42, help="LoRA 初始化及每轮采样的种子")
    experiment.add_argument("--epochs", type=int, default=2)
    experiment.add_argument("--device", choices=("auto", "cpu", "cuda", "mps"), default="auto")
    evaluate_cmd = sub.add_parser("evaluate", help="对本机已部署的两个模型重新评测")
    evaluate_cmd.add_argument(
        "--tool-probes", action="store_true", help="单独评测补充诊断题，禁止与原留出集混合"
    )
    evaluate_cmd.add_argument("--base-tag", required=True)
    evaluate_cmd.add_argument("--tuned-tag", required=True)
    evaluate_cmd.add_argument(
        "--reference", type=Path, help="要求与上次 comparison.json 的模型和题集一致"
    )
    serving = sub.add_parser("serve", help="为本机 Training 应用提供一致的非流式推理模板")
    serving.add_argument("--model", required=True)
    serving.add_argument("--port", type=int, default=18185)
    serving.add_argument("--compact-tools", action="store_true", help="实验性压缩工具声明的 JSON 结构空白")
    for command in (serving, evaluate_cmd):
        command.add_argument("--tokenizer", type=Path, required=True)
    for command in (experiment, evaluate_cmd):
        command.add_argument("--output", type=Path, required=True)
        command.add_argument("--dataset", type=Path, help="history.py build 产生的审核数据包")
        command.add_argument("--key-file", type=Path, help="用于验证数据包的本机密钥文件")
    args = parser.parse_args()
    bundle = None
    reference = None
    extra = []
    probes = None
    if args.action != "serve":
        try:
            bundle = dataset_for(args.dataset, args.key_file)
            if args.action == "experiment" and args.tool_examples:
                extra = prepare(bundle)
            if args.action == "evaluate" and args.tool_probes:
                probes = prepare(bundle, diagnostic=True)
            if args.action == "evaluate" and args.reference:
                reference = json.loads(external(args.reference).read_bytes())
                if not isinstance(reference, dict):
                    raise ValueError()
        except (OSError, ValueError, RecursionError):
            parser.error("数据包、密钥或对比报告无效。请检查路径、文件权限和完整性。")
    from transformers import AutoTokenizer

    path = args.base if args.action == "experiment" else args.tokenizer
    tokenizer = AutoTokenizer.from_pretrained(path.resolve(), local_files_only=True)
    if args.action == "serve":
        check_tag(args.model)
        if args.model not in tags():
            raise ValueError("local model not found")
        with gateway(args.model, tokenizer, args.port, compact=args.compact_tools) as server:
            print(
                f"LLM_BASE_URL=http://127.0.0.1:{server.server_port} LLM_MODEL_NAME={args.model} LLM_STREAM=false",
                flush=True,
            )
            threading.Event().wait()
        return
    output = args.output.resolve()
    if output.is_relative_to(ROOT.parents[3]):
        raise ValueError("choose a fresh output directory outside the repository")
    if args.action == "evaluate":
        output.mkdir(parents=True)
        evaluate(
            tokenizer,
            args.base_tag,
            args.tuned_tag,
            output,
            bundle=bundle,
            reference=reference,
            probes=probes,
        )
        return
    base, tuned = "ddd4j-order:base-" + args.id, "ddd4j-order:lora-" + args.id
    check_tag(base)
    check_tag(tuned)
    if args.epochs < 1 or not 0 <= args.seed < 2**32 or not args.id or {base, tuned} & tags().keys():
        raise ValueError("invalid epochs or tag already in use")
    if digest(args.base / "model.safetensors") != SHA256:
        raise ValueError("unexpected base model")
    rows = bundle.train if bundle else partition()[0]
    output.mkdir(parents=True)
    if extra:
        rows = [*rows, *extra]
        save(output / "tool-examples.jsonl", extra)
        store(
            output / "coverage.json",
            {
                "reviewed": coverage(bundle.train),
                "synthetic": coverage(extra),
                "combined": coverage(rows),
            },
        )
    base_digest = deploy(args.base, base)
    contract, traces, _ = replay(base, tokenizer, rows, output/"trajectories.jsonl")
    samples, counts = clean(rows, traces, reviewed=bundle is not None, synthetic={r["id"] for r in extra})
    if bundle:
        store(output/"dataset-report.json", bundle.report)
    save(output/"train.jsonl", samples)
    store(output/"contract.json", contract)
    store(output/"cleaning.json", counts)
    print("dataset", counts, flush=True)
    train(args.base, tokenizer, contract, samples, output, args.epochs, args.device, args.seed)
    if tags().get(base) != base_digest:
        raise ValueError("base changed during training")
    store(output/"manifest.json", manifest(args.base, output, bundle))
    deploy(output/"merged", tuned)
    evaluate(tokenizer, base, tuned, output, contract, bundle)


if __name__ == "__main__":
    os.umask(0o077)
    main()
