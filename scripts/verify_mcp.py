"""在临时目录启动真实 JAR。契约模式只连接回环 HTTP 服务，真实模型模式需显式指定。"""
import argparse
import base64
from contextlib import contextmanager
from http.server import ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import threading
import time
from urllib import error, request
from uuid import uuid4
from zipfile import ZipFile

from verify_samples import LocalOllama, check_jar, runtime_env


BUSINESS = {"local_order", "local_inventory", "local_logistics"}


def require(condition, reason):
    if not condition:
        raise AssertionError(reason)


class ModelEndpoint(LocalOllama):
    """只模拟模型和可选的 OTLP 收件端。MCP 走真实的客户端、Servlet 和工具仓库。"""

    def log_message(self, *args):
        pass

    def do_POST(self):
        if self.path == "/api/public/otel/v1/traces":
            payload = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            self.server.spans.append((self.headers.get("Authorization"), payload))
            self.send_response(200)
            self.send_header("Content-Type", "application/x-protobuf")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        body = self.read_body()
        self.server.requests.append((self.path, body))
        if self.path == "/api/embed":
            inputs = body["input"]
            size = len(inputs) if isinstance(inputs, list) else 1
            self.send_json({"model": "embedding", "embeddings": [[1.0, 0.1]] * size})
            return
        if self.path not in ("/v1/chat/completions", "/api/chat"):
            self.send_error(404)
            return
        if self.server.reject:
            self.send_error(400)
            return
        if self.path == "/api/chat" and body.get("stream"):
            chunks = [{"model": "contract", "done": False, "message": {"role": "assistant", "content": text}}
                      for text in ("", "first-output", "second-output")]
            chunks.append({"model": "contract", "done": True, "done_reason": "stop",
                           "message": {"role": "assistant", "content": ""},
                           "prompt_eval_count": 11, "eval_count": 3})
            data = "".join(json.dumps(row) + "\n" for row in chunks).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/x-ndjson")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
            return
        names = {f["function"]["name"] for f in body.get("tools", [])}
        tool = "delivery_days" if "delivery_days" in names else "local_order"
        arguments = {"city": "杭州"} if tool == "delivery_days" else {"orderId": "ORD-1001"}
        message = {"role": "assistant", "content": "配送需要 2 天" if tool == "delivery_days" else "SKU-101"}
        if names and body["messages"][-1]["role"] == "user":
            function = {"name": tool, "arguments": arguments}
            message.update(content="", tool_calls=[{"id": "call-1", "type": "function", "function": function}])
        if self.path == "/v1/chat/completions":
            if "tool_calls" in message:
                function["arguments"] = json.dumps(arguments, ensure_ascii=False)
            reason = "tool_calls" if "tool_calls" in message else "stop"
            self.send_json({"id": "chatcmpl-1", "object": "chat.completion", "model": "contract",
                            "usage": {"prompt_tokens": 7, "completion_tokens": 5, "total_tokens": 12},
                            "choices": [{"index": 0, "finish_reason": reason, "message": message}]})
        else:
            self.send_json({"model": "contract", "done": True, "done_reason": "stop", "message": message,
                            "prompt_eval_count": 7, "eval_count": 5})


def java(home, name):
    jar = check_jar("ddd4j-ai-sample-" + name)
    with ZipFile(jar) as archive:
        libs = [Path(f).name for f in archive.namelist() if f.startswith("BOOT-INF/lib/")]
        if name == "mcp-native":
            require("jsonschema-generator-5.0.0.jar" in libs, "原生回调缺少 victools 5")
            require(not any(x.startswith("ddd4j-ai-extension-mcp-") for x in libs), "原生运行时引入 Ddd4j 端口")
        if name == "mcp-agent":
            require("jsonschema-generator-4.38.0.jar" in libs and any(x.startswith("agentscope-core-") for x in libs),
                    "AgentScope 运行时不完整")
    return ["java", "-XX:TieredStopAtLevel=1", "-XX:ActiveProcessorCount=2", "-Xmx384m", f"-Dagentscope.state.home={home}/states", "-jar", str(jar)]


@contextmanager
def boot(home, name, env, *args):
    log = home / (name + ".log")
    with log.open("w") as output:
        proc = subprocess.Popen([*java(home, name), "--server.address=127.0.0.1", "--server.port=0", *args],
                                cwd=home, env=env, stdout=output, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 150
            while proc.poll() is None and time.monotonic() < deadline:
                text = log.read_text(errors="replace")
                match = re.search(r"Tomcat started on port (\d+)", text)
                if match and re.search(r"Started \w+Application in", text):
                    yield "http://127.0.0.1:" + match[1]
                    return
                time.sleep(0.2)
            raise AssertionError(name + " 启动失败，检查依赖和配置")
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


def exercise(home, env, model):
    def run(name, *args, failure=False):
        result = subprocess.run([*java(home, "mcp-" + name), *args], cwd=home, env=env, text=True,
                                timeout=240, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        require((result.returncode != 0) == failure, name + " 执行结果不符合预期")
        return result.stdout

    require("hello-ddd4j" in run("client", "hello-ddd4j"), "原有 local_echo 回显丢失")
    require("orderId" in run("client", "schema", "local_order"), "未取得业务参数定义")
    listing = run("client", "list")
    require(all(x in listing for x in BUSINESS | {"local_echo"}), "工具发现不完整")
    for name, args, marker in (("local_order", {"orderId": "ORD-1001"}, "SKU-101"),
                               ("local_inventory", {"sku": "SKU-101"}, "24 件"),
                               ("local_logistics", {"orderId": "ORD-1001"}, "SF-7001")):
        require(marker in run("client", "call", name, json.dumps(args)), name + " 跨进程查询失败")
    rejected = run("client", "call", "local_order", '{"orderId":1}', failure=True)
    require("参数不符合工具定义" in rejected, "客户端没有先校验参数")
    require("未知 MCP 工具" in run("client", "schema", "local_remove", failure=True), "未知工具未拒绝")
    print("通过 MCP 跨进程工具发现、Schema、参数约束、回显和三种业务查询", flush=True)
    for name, path in (("agent", "/v1/chat/completions"), ("native", "/api/chat")):
        model.requests.clear()
        answer = run(name)
        require("local_order" in answer and "SKU-101" in answer, name + " 未使用订单查询结果")
        if model.contract:
            calls = [body for route, body in model.requests if route == path]
            require(len(calls) == 2, name + " 未完成工具调用后的二次推理")
            for body in calls:
                tools = {tool["function"]["name"] for tool in body.get("tools", [])}
                require(tools == BUSINESS, name + " 发往模型的授权清单异常 " + str(tools))
            require(any(m["role"] == "tool" and "SKU-101" in str(m["content"]) for m in calls[-1]["messages"]),
                    name + " 模型未收到远程结果")
        print("通过 " + name + " 模型调用和 MCP 结果回填", flush=True)


def observe(home, env, model):
    client = request.build_opener(request.ProxyHandler({}))

    def fetch(path, status=200):
        method = "POST" if path.startswith("/observe/") else "GET"
        try:
            with client.open(request.Request(url + path, method=method), timeout=240) as response:
                code, payload = response.status, response.read().decode()
        except error.HTTPError as exc:
            code, payload = exc.code, exc.read().decode()
        require(code == status, f"{path} 预期 {status}，实际 {code}")
        return payload

    def metric(name, statistic, tag=""):
        data = json.loads(fetch("/actuator/metrics/demo." + name + ("?tag=" + tag if tag else "")))
        return next(row["value"] for row in data["measurements"] if row["statistic"] == statistic)

    model.requests.clear()
    if model.contract:
        with boot(home, "observation", env) as url:
            fetch("/actuator/metrics")
            fetch("/actuator/prometheus", 404)
            fetch("/observe/unknown", 400)
            require(not model.requests and not model.spans, "服务启动时不应调用模型或上报")
            fetch("/observe/mcp")
            require(metric("mcp", "COUNT", "operation:invoke") == 1, "默认 Micrometer 未收到调用")
        require(not model.spans, "默认不应向 OTLP 发送数据")
    # OTLP 测试只发往临时的回环接收器，永远不继承外部观测平台密钥。
    profiles = "prometheus"
    if model.contract:
        profiles += ",langfuse"
        user, secret = uuid4().hex, uuid4().hex
        env = dict(env, LANGFUSE_PUBLIC_KEY=user, LANGFUSE_SECRET_KEY=secret,
                   LANGFUSE_OTLP_ENDPOINT=f"http://127.0.0.1:{model.server_port}/api/public/otel/v1/traces")
    with boot(home, "observation", env, "--spring.profiles.active=" + profiles) as url:
        for scenario in ("chat", "stream", "rag", "agent", "mcp"):
            require(json.loads(fetch("/observe/" + scenario)) == {"status": "success"}, "调用未完成 " + scenario)
        fetch("/observe/mcp-missing", 502)
        require(metric("stream.first", "COUNT") == 1 and metric("stream.total", "COUNT") == 1, "首字或总计时异常")
        require(0 < metric("stream.first", "TOTAL_TIME") <= metric("stream.total", "TOTAL_TIME"), "流计时错误")
        candidates = metric("rag.candidates", "TOTAL")
        require(candidates == 2 if model.contract else 0 < candidates <= 2, "候选数量错误")
        for action in ("retrieve", "rerank"):
            require(metric("rag", "TOTAL_TIME", "operation:" + action) > 0, "检索或重排耗时缺失")
        for step in ("round", "model", "tool"):
            require(metric("agent.steps", "COUNT", "kind:" + step) >= 1, "缺失智能体指标 " + step)
        require(metric("tool", "COUNT", "operation:delivery_days") >= 1, "未观测到真实工具调用")
        require(metric("tool", "COUNT", "outcome:failure") >= 1, "未观测到工具异常")
        require(metric("mcp", "COUNT", "reason:tool_error") == 1, "缺少 MCP 失败类别")
        require(metric("mcp", "TOTAL_TIME", "operation:discover") > 0, "未实际采集发现耗时")
        require(metric("mcp", "TOTAL_TIME", "operation:invoke") > 0, "未实际采集调用耗时")
        for kind in ("input", "output", "total"):
            require(metric("tokens", "COUNT", "kind:" + kind) > 0, "缺失 Token 指标 " + kind)
        if model.contract:
            model.reject = True
            fetch("/observe/chat", 502)
            model.reject = False
            require(metric("model", "COUNT", "outcome:success") == 5, "模型调用计数不匹配")
            require(metric("model", "COUNT", "outcome:failure") == 1, "失败计数不匹配")
            require(abs(metric("model.success.ratio", "VALUE") - 5/6) < 0.0001, "成功率错误")
            require(abs(metric("model.failure.ratio", "VALUE") - 1/6) < 0.0001, "失败率错误")
            require(metric("tokens", "COUNT", "operation:stream&tag=kind:total") == 14, "流式用量重复或缺失")
            require(metric("tokens", "COUNT", "operation:agent&tag=kind:total") == 24, "智能体用量重复或缺失")
            require(any("杭州仓在付款后 48" in str(body.get("messages")) for _, body in model.requests),
                    "重排首条没有送入模型")
            require(any("配送需要 2 天" in str(body.get("messages")) for _, body in model.requests),
                    "智能体未收到工具结果")
        scrape = fetch("/actuator/prometheus")
        require("demo_model_seconds_count" in scrape and "demo_mcp_seconds_count" in scrape, "Prometheus 缺少调用指标")
        require(not any(x in scrape for x in ("SKU-101", "ORD-1001", "first-output", "杭州")), "指标含原文")
    if model.contract:
        expected = "Basic " + base64.b64encode((user + ":" + secret).encode()).decode()
        require(model.spans and all(auth == expected for auth, _ in model.spans), "OTLP 请求或认证头错误")
        payload = b"".join(data for _, data in model.spans)
        require(all(field in payload for field in (b"demo.model", b"demo.rag", b"demo.agent", b"demo.mcp")),
                "OTLP 缺少业务调用")
        require(not any(x.encode() in payload for x in (secret, user, "ORD-1001", "SKU-101", "first-output", "杭州")),
                "OTLP span 泄露原文")
    print("通过可观测性模型、流式、工具、RAG、Agent、MCP 和 Prometheus 校验"
          + ("，本地 OTLP 接收通过" if model.contract else ""), flush=True)


def main():
    parser = argparse.ArgumentParser()
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--contract", action="store_true")
    modes.add_argument("--live", action="store_true")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="ddd4j-mcp-") as temp, ThreadingHTTPServer(("127.0.0.1", 0), ModelEndpoint) as model:
        home = Path(temp)
        env = runtime_env(temp, None)
        model.requests = []
        model.reject = False
        model.spans = []
        model.contract = args.contract
        if args.contract:
            url = f"http://127.0.0.1:{model.server_port}"
            env.update(LLM_BASE_URL=url, LLM_MODEL_NAME="contract", OLLAMA_BASE_URL=url,
                       OLLAMA_EMBED_MODEL="embedding")
        else:
            require(os.environ.get("LLM_MODEL_NAME"), "真实模型模式需要 LLM_MODEL_NAME")
            env.update({key: os.environ[key] for key in ("LLM_BASE_URL", "LLM_MODEL_NAME", "LLM_API_KEY",
                        "OLLAMA_BASE_URL", "OLLAMA_CHAT_MODEL", "OLLAMA_EMBED_MODEL") if key in os.environ})
        threading.Thread(target=model.serve_forever, daemon=True).start()
        try:
            with boot(home, "mcp-server", env) as server:
                env.update(MCP_BASE_URL=server)
                exercise(home, env, model)
                observe(home, env, model)
        finally:
            model.shutdown()


if __name__ == "__main__":
    main()
