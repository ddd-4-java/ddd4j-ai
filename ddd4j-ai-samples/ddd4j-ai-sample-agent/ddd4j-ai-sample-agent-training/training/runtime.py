"""仅在本机为 AgentScope 提供非流式接口，用 Qwen3 原始模板请求 Ollama。"""
import json
import re
import sys
import tempfile
import threading
import time
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib import request
from uuid import uuid4

from dataset import ROOT, SENSITIVE, TOOLS, metrics, save, score

# 与仓库的契约测试共用进程隔离、启动、SSE 解析与关闭逻辑。
sys.path.insert(0, str(ROOT.parents[3] / "scripts"))
from verify_agents import app, new_session, values

OLLAMA = "http://127.0.0.1:11434"
OPTIONS = {"temperature": 0, "num_predict": 192, "seed": 42, "num_ctx": 4096}


def local(route, data=None):
    body = json.dumps(data).encode() if data is not None else None
    req = request.Request(OLLAMA + "/api/" + route, data=body, headers={"Content-Type": "application/json"})
    with request.build_opener(request.ProxyHandler({})).open(req, timeout=90) as response:
        return json.load(response)


def messages_for(raw):
    """还原 OpenAI 的 JSON 参数串。避免把 SDK 的 name 等元数据注入训练模板。"""
    messages = []
    for value in raw:
        msg = {"role": value["role"], "content": value.get("content") or ""}
        if "tool_call_id" in value:
            msg["tool_call_id"] = value["tool_call_id"]
        for item in value.get("tool_calls") or []:
            fn = item["function"]
            args = fn["arguments"]
            msg.setdefault("tool_calls", []).append({
                "id": item["id"], "type": "function",
                "function": {"name": fn["name"], "arguments": json.loads(args) if isinstance(args, str) else args}})
        messages.append(msg)
    return messages


def decode(text):
    """仅接受一个有完整边界且符合声明的调用。工具由 Java 的受限 Toolkit 执行。"""
    text = re.sub(r"^\s*<think>.*?</think>", "", text, count=1, flags=re.DOTALL).strip()
    if "</think>" in text:
        raise ValueError("unexpected reasoning boundary")
    match = re.fullmatch(r"<tool_call>\s*(\{.*\})\s*</tool_call>", text, re.DOTALL)
    if match:
        fn = json.loads(match[1])
        if not isinstance(fn, dict) or set(fn) != {"name", "arguments"}:
            raise ValueError("invalid tool format")
        name, args = fn["name"], fn["arguments"]
        if (not isinstance(name, str) or name not in TOOLS or not isinstance(args, dict) or set(args) != {TOOLS[name]}
                or not isinstance(args[TOOLS[name]], str) or not args[TOOLS[name]].strip()
                or len(args[TOOLS[name]]) > 40 or SENSITIVE.search(match[1])):
            raise ValueError("invalid tool call")
        return {"role": "assistant", "content": "", "tool_calls": [
            {"id": "call_" + uuid4().hex, "type": "function",
             "function": {"name": name, "arguments": json.dumps(args, ensure_ascii=False)}}]}
    if not text or SENSITIVE.search(text) or "</tool_call>" in text:
        raise ValueError("invalid output")
    return {"role": "assistant", "content": text}


def render(tokenizer, tools, messages, generate=True):
    return tokenizer.apply_chat_template(messages, tools=tools, tokenize=False, enable_thinking=False,
                                         add_generation_prompt=generate)


def compact_tools(prompt, tools):
    """仅序列化模板中已核对的工具定义。其他字节（含用户内容和工具回填）保持原样。"""
    prefix, start, rest = prompt.partition("<tools>\n")
    schema, end, suffix = rest.partition("\n</tools>")
    if not start or not end or [json.loads(line) for line in schema.splitlines()] != tools:
        raise ValueError("tool definition or template mismatch")
    packed = "\n".join(json.dumps(t, ensure_ascii=False, separators=(",", ":")) for t in tools)
    return prefix + start + packed + end + suffix


class Completion(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        state = self.server
        try:
            size = int(self.headers["Content-Length"])
            if (self.path != "/v1/chat/completions" or not 0 < size <= 131072 or self.headers.get("Origin")
                    or self.headers["Host"] != f"127.0.0.1:{state.server_port}"):
                raise ValueError("invalid request")
            req = json.loads(self.rfile.read(size))
            if req["model"] != state.model or req.get("stream"):
                raise ValueError("model or stream")
            tools = sorted(req["tools"], key=lambda x: x["function"]["name"])
            if [t["function"]["name"] for t in tools] != sorted(TOOLS):
                raise ValueError("invalid toolkit")
            messages = messages_for(req["messages"])
            if messages[0]["role"] != "system":
                raise ValueError("missing system")
            contract = {"system": messages[0], "tools": tools}
            if state.contract is not None and state.contract != contract:
                raise ValueError("prompt or tools changed")
            state.contract = contract
            turn = state.turn
            if turn is not None:
                if messages[1] != {"role": "user", "content": turn["question"]}:
                    raise ValueError("foreign session")
                turn["messages"] = messages[1:]
            prompt = render(state.tokenizer, tools, messages)
            if state.compact:
                prompt = compact_tools(prompt, tools)
            raw = local("generate", {"model": state.model, "raw": True, "prompt": prompt, "stream": False, "options": OPTIONS})
            used = raw.get("prompt_eval_count")
            generated = raw.get("eval_count")
            count = used + generated if used is not None and generated is not None else None
            if turn is not None:
                turn["rounds"] += 1
                turn.setdefault("usage", []).append([used, generated])
                turn["tokens"] = count + turn["tokens"] if count is not None and turn["tokens"] is not None else None
            if raw.get("done_reason") == "length":
                raise ValueError("truncated")
            reply = decode(raw["response"])
            if turn is not None:
                turn["messages"].extend(messages_for([reply]))
            payload = {"id": "chatcmpl-" + uuid4().hex, "object": "chat.completion", "model": state.model,
                       "created": int(time.time()), "choices": [{"index": 0, "message": reply,
                       "finish_reason": "tool_calls" if reply.get("tool_calls") else "stop"}]}
            if count is not None:
                payload["usage"] = {"prompt_tokens": used, "completion_tokens": generated, "total_tokens": count}
            content = json.dumps(payload, ensure_ascii=False).encode()
        except (ValueError, KeyError, IndexError, TypeError, AttributeError, OSError) as exc:
            if state.turn is not None:
                state.turn["error"] = "protocol" if isinstance(exc, ValueError) else type(exc).__name__
            self.send_error(422, "local completion rejected")
            return
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(content)))
        self.end_headers()
        self.wfile.write(content)


@contextmanager
def gateway(model, tokenizer, port=0, compact=False):
    with HTTPServer(("127.0.0.1", port), Completion) as server:
        server.model, server.tokenizer = model, tokenizer
        server.compact = compact
        server.turn, server.contract = None, None
        task = threading.Thread(target=server.serve_forever, daemon=True)
        task.start()
        try:
            yield server
        finally:
            server.shutdown()
            task.join()


def replay(model, tokenizer, rows, dest, *, study="off", compact=False):
    runs, results = [], []
    with gateway(model, tokenizer, compact=compact) as server, tempfile.TemporaryDirectory() as home:
        config = {"LLM_MODEL_NAME": model, "LLM_BASE_URL": f"http://127.0.0.1:{server.server_port}", "LLM_STREAM": "false"}
        if study != "off":
            config["SAMPLE_STUDY"] = study
        with app("training", Path(home), config) as call:
            for row in rows:
                turn = {"id": row["id"], "question": row["question"], "model": model, "messages": [],
                            "tokens": 0, "rounds": 0, "error": None}
                server.turn = turn
                started = time.monotonic()
                try:
                    events = call(new_session() + "/messages", {"text": row["question"]})
                    outputs = [m["content"] for m in turn["messages"] if m["role"] == "tool"]
                    if (not turn["messages"] or values(events, "answer")[-1].strip() != turn["messages"][-1]["content"].strip()
                            or any(status != "SUCCESS" for status in values(events, "tool"))
                            or len(values(events, "tool")) != len(outputs)):
                        turn["error"] = "event_mismatch"
                except (AssertionError, OSError, ValueError) as exc:
                    turn["error"] = turn["error"] or type(exc).__name__
                finally:
                    turn["elapsed_ms"] = round((time.monotonic()-started)*1000)
                    if not turn["rounds"] or turn["error"]:
                        turn["tokens"] = None
                    server.turn = None
                runs.append(turn)
                result = score(row, turn)
                results.append(result)
                print(model, row["id"], turn["rounds"], result["solved"], turn["error"], flush=True)
    save(dest, runs)
    if not server.contract or not any(r["rounds"] and not r["error"] for r in runs):
        raise RuntimeError("no completed inference")
    print(metrics(results), flush=True)
    return server.contract, runs, results
