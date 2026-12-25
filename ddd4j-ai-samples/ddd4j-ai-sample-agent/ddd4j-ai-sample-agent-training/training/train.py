"""参考 spring-ai-ollama-fine-tuning 的 PEFT 路线。每轮只监督助手的工具调用或最终答复。"""
import json
import math
import random
import shutil

from dataset import ROOT
from runtime import render


def supervised(tokenizer, tools, messages):
    """每个助手回合用真实推理前缀单独编码，工具返回和提示全部掩码。"""
    if messages[-1]["role"] != "assistant":
        raise ValueError("assistant target required")
    prompt = render(tokenizer, tools, messages[:-1])
    whole = render(tokenizer, tools, messages, False).rstrip("\n")
    if not whole.startswith(prompt):
        raise ValueError("chat template changed the generation prefix")
    prefix = tokenizer.encode(prompt, add_special_tokens=False)
    target = tokenizer.encode(whole[len(prompt):], add_special_tokens=False)
    if not prefix or not target or len(prefix)+len(target) > 2048:
        raise ValueError("empty or oversize turn")
    return prefix + target, [-100] * len(prefix) + target


def train(base, tokenizer, contract, samples, output, epochs=2, device="auto", seed=42):
    import torch
    from peft import LoraConfig, get_peft_model
    from transformers import AutoModelForCausalLM

    if epochs < 1 or not samples:
        raise ValueError("empty training")
    if device == "auto":
        device = "mps" if torch.backends.mps.is_available() else "cuda" if torch.cuda.is_available() else "cpu"
    if (output/"adapter").exists() or (output/"merged").exists():
        raise FileExistsError("model output already exists")
    if type(seed) is not int or not 0 <= seed < 2**32:
        raise ValueError("invalid training seed")
    torch.manual_seed(seed)
    rng = random.Random(seed)
    turns = []
    for sample in samples:
        messages = [contract["system"], *sample["messages"]]
        for index, message in enumerate(messages):
            if message["role"] == "assistant":
                turns.append(supervised(tokenizer, contract["tools"], messages[:index+1]))
    if not turns:
        raise ValueError("no supervised tokens")
    dtype = torch.float32 if device == "cpu" else torch.bfloat16
    base_model = AutoModelForCausalLM.from_pretrained(base, local_files_only=True, dtype=dtype,
                                                     attn_implementation="sdpa").to(device)
    config = LoraConfig(task_type="CAUSAL_LM", r=8, lora_alpha=16, target_modules=["q_proj", "v_proj"])
    model = get_peft_model(base_model, config)
    params = [p for p in model.parameters() if p.requires_grad]
    if not params or any("lora_" not in n for n, p in model.named_parameters() if p.requires_grad):
        raise RuntimeError("unexpected trainable weights")
    optimizer = torch.optim.AdamW(params, lr=0.00015)
    info = {
        "device": device,
        "seed": seed,
        "trainable": sum(p.numel() for p in params),
        "examples": len(samples),
        "turns": len(turns),
        "epochs": epochs,
        "learning_rate": 0.00015,
        "loss": [],
    }
    print(info, flush=True)

    def loss(turn):
        ids, labels = turn
        # Qwen3 的大词表只需为监督区间计算 logits，避免为整段工具描述分配显存。
        start = next(i for i, label in enumerate(labels) if label != -100)
        target = torch.tensor(labels[start:], dtype=torch.long, device=device)
        logits = model(input_ids=torch.tensor([ids[:-1]], device=device), use_cache=False,
                       logits_to_keep=len(target)).logits
        return torch.nn.functional.cross_entropy(logits[0].float(), target)

    @torch.no_grad()
    def evaluate():
        model.eval()
        mean = sum(loss(item).item() for item in turns) / len(turns)
        if not math.isfinite(mean):
            raise ValueError("nonfinite training loss")
        info["loss"].append(mean)
        print("training-set mean response loss", round(mean, 5), flush=True)

    evaluate()
    for epoch in range(epochs):
        model.train()
        for index, item in enumerate(rng.sample(turns, len(turns)), start=1):
            optimizer.zero_grad(set_to_none=True)
            value = loss(item)
            value.backward()
            torch.nn.utils.clip_grad_norm_(params, 1.0, error_if_nonfinite=True)
            optimizer.step()
            if index % 10 == 0:
                print(f"epoch {epoch+1} step {index}/{len(turns)}", flush=True)
        evaluate()
    # 使用可移植的上游标识。PEFT 默认会把本机下载目录写入适配器。
    adapter = model.peft_config["default"]
    adapter.base_model_name_or_path = "Qwen/Qwen3-0.6B"
    adapter.revision = "c1899de289a04d12100db370d81485cdf75e47ca"
    model.save_pretrained(output/"adapter", save_embedding_layers=False)
    source = "经复核的脱敏订单问题" if samples[0]["source"] == "reviewed" else "合成订单场景"
    if any(s["source"]=="synthetic" for s in samples):
        source = "经复核的脱敏订单问题与合成工具示范"
    (output/"adapter/README.md").write_text(
        f"---\nbase_model: {adapter.base_model_name_or_path}\nlibrary_name: peft\n---\n\n"
        f"# Ddd4j 订单客服 LoRA\n\n基座版本 `{adapter.revision}`。"
        f"使用 {len(samples)} 条{source}训练 {epochs} 轮，仅供本地教学。"
        "数据来源见同级实验目录中的 train.jsonl 和 cleaning.json，指标见 comparison.json。"
        "使用时需要配套的工具定义与推理模板。\n",
        encoding="utf-8")
    # 模型目录保留原始分词器和模板，避免保存时升级格式导致推理分词变化。
    merged = model.merge_and_unload(safe_merge=True).to(device="cpu", dtype=torch.bfloat16)
    dest = output/"merged"
    merged.save_pretrained(dest, safe_serialization=True)
    for name in ("tokenizer.json", "tokenizer_config.json", "vocab.json", "merges.txt", "chat_template.jinja", "LICENSE"):
        if (base/name).is_file():
            shutil.copyfile(base/name, dest/name)
    shutil.copyfile(ROOT/"export/Modelfile", dest/"Modelfile")
    (output/"loss.json").write_text(json.dumps(info, indent=2), encoding="utf-8")
    if device == "mps":
        torch.mps.empty_cache()
    return info
