"""在独立工作目录对 JVM 样例执行 HTTP 契约或已配置的本地 Ollama 模型。"""
import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
from http.server import HTTPServer

from verify_samples import LocalOllama, check_jar, runtime_env


def require(condition, message):
    if not condition:
        raise AssertionError(message)


class Endpoint(LocalOllama):
    def log_message(self, *args):
        pass

    def do_POST(self):
        request = self.read_body()
        self.server.requests.append((self.path, request))
        if self.path == "/api/embed":
            inputs = request["input"]
            self.send_json({"model": "all-minilm", "embeddings": [[1.0, 0.0]] *
                            (len(inputs) if isinstance(inputs, list) else 1)})
            return
        if self.path == "/v1/chat/completions":
            self.send_json({"id": "test", "object": "chat.completion", "model": request["model"],
                            "created": 1750000000, "choices": [{"index": 0, "finish_reason": "stop",
                            "message": {"role": "assistant", "content": "E-21 48 小时 SF-7001"}}]})
            return
        if self.path != "/api/chat":
            self.send_error(404)
            return
        messages = request["messages"]
        text = str(messages)
        answer = "E-21 48 小时"
        tool = None
        if "invoiceNumber" in text and messages[-1].get("images") and request.get("format") == "json":
            answer = json.dumps({"invoiceNumber": "002", "seller": "Maple", "amount": "128.50", "date": "2026-03-18"})
        elif request.get("tools"):
            names = {item["function"]["name"] for item in request["tools"]}
            self.server.tools = names
            results = [m for m in messages if m["role"] == "tool"]
            cancelling = any("取消" in m.get("content", "") for m in messages if m["role"] == "user")
            if not results:
                tool = {"name": "request" if cancelling else "order", "arguments": {"id": "E-21"}}
            elif not cancelling and len(results) == 1:
                tool = {"name": "total", "arguments": {"price": "19.95", "count": 3}}
            answer = "59.85"
        elif "提取 order 和 hours" in text:
            answer = json.dumps({"order": "E-21", "hours": 48})
        elif "原样摘录" in text:
            answer = "杭州仓的现货订单在付款后 48 小时内发货。"
        elif "请只输出 yes 或 no" in text:
            answer = "yes" if "核查主张：E-21 的发货时效为 48 小时" in text else "no"
        elif "bespoke-minicheck" in request.get("model", ""):
            answer = "No"
        message = {"role": "assistant", "content": answer if not tool else ""}
        if tool:
            message["tool_calls"] = [{"function": tool}]
        self.send_json({"model": request["model"], "done": True, "done_reason": "stop", "message": message})


def execute(work, url, name, *args, stdin="", env=None):
    jar = check_jar("ddd4j-ai-sample-" + name)
    config = runtime_env(str(work), url)
    config.update(env or {})
    proc = subprocess.run(["java", "-XX:TieredStopAtLevel=1", "-XX:ActiveProcessorCount=2", "-Xmx384m",
                           f"-Dagentscope.state.home={work}/state", "-jar", str(jar), *args],
                          input=stdin, text=True, cwd=work, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          env=config, timeout=300)
    if proc.returncode:
        # 不将完整 SDK 请求和环境变量写入验收日志。
        raise AssertionError(f"{name} {args[:1]} 退出码 {proc.returncode}，请单独运行该 JAR 核查")
    return proc.stdout


def verify(home, url, server):
    config = {"OLLAMA_CHAT_MODEL": os.getenv("OLLAMA_CHAT_MODEL", "qwen3:4b-instruct"),
              "OLLAMA_EMBED_MODEL": os.getenv("OLLAMA_EMBED_MODEL", "all-minilm")}
    if server:
        server.requests = []

    def run(name, *args, stdin="", **overrides):
        return execute(home, url, name, *args, stdin=stdin, env={**config, **overrides})

    def passed(name):
        print("通过 " + name, flush=True)

    file = home / "rules.md"
    file.write_text("# 发货\n杭州仓 48 小时内发货。\n\n# 退货\n七天可退。", encoding="utf-8")
    require("发货" in run("document", str(file)), "文档未提取")
    run("memory", "disk", str(home), "session1", "单号", "E-21")
    require("E-21" in run("memory", "disk", str(home), "session1"), "重启后记忆丢失")
    require("E-21" not in run("memory", "disk", str(home), "session2"), "跨会话泄漏")
    passed("文档解析与 JDBC 跨进程会话")
    for method in ("chapter", "fixed", "token"):
        result = run("embedding", "file", str(file), method)
        require("来源=rules.md" in result and "维度=" in result, "未计算文件向量")
        if method == "chapter":
            require("id=2" in result, "章节未分离")
    passed("三种分段及批量向量化")
    match = run("embedding", "file", str(file), "chapter", "杭州仓多久发货？", "发货")
    require("查询维度=" in match and "相似度=" in match and "48 小时" in match and "七天可退" not in match,
            "标题范围外的片段进入结果")
    for option in ("template", "role", "few-shot", "advisor", "evaluate", "structured"):
        result = run("prompt", option)
        require("E-21" in result or "48" in result.splitlines()[-1], "模板结果异常 " + option)
        if option == "structured":
            require("E-21 48 小时" in result, "订单结构化校验失败")
    if server:
        require("依据核查=false" in run("prompt", "fact", OLLAMA_CHAT_MODEL="bespoke-minicheck"), "事实核查未生效")
        evidence = str(server.requests[-1][1]["messages"])
        require("48 小时" in evidence and "24 小时" in evidence, "评估模型未同时收到原文与主张")
        require(any("资料不足" in str(x.get("messages", [])) for _, x in server.requests), "Advisor 未运行")
    require("依据核查=true" in run("prompt", "judge", "E-21 的发货时效为 48 小时"), "应支持原文中的主张")
    require("依据核查=false" in run("prompt", "judge", "E-21 的发货时效为 24 小时"), "未拒绝与原文冲突的主张")
    passed("角色、模板、示例、Advisor、对比、结构化输出与事实核查")
    if server:
        server.requests = []
    output = run("tools")
    require("执行工具 order" in output and "执行工具 total" in output and "59.85" in output, "缺少工具往返")
    if server:
        require(server.tools == {"order", "now", "weather", "total", "request"}, "工具权限集合错误")
        require("59.85" in str([m for m in server.requests[-1][1]["messages"] if m["role"] == "tool"]),
                "工具结果未回填")
    for choice, expected in (("yes", "E-21 单价 19.95，数量 3，状态 已取消"), ("no", "未修改订单")):
        output = run("tools", "请调用 request 申请取消订单 E-21", stdin=choice + "\n")
        require(expected in output, "审批分支错误")
    passed("工具执行、回填和人工确认")
    if server:
        server.requests = []
    answer = run("rag", "sources")
    require('"supported":true' in answer and "仓库手册" in answer and "北京仓" not in answer, "引用无效")
    if server:
        chats = [x for p, x in server.requests if p == "/api/chat"]
        require(len(chats) == 1 and "北京仓" not in str(chats), "来源范围或调用次数错误")
        require("48" in run("chat", "stream", "发货？"), "流式回答失败")
        run("chat", "session", "trip", "E-21", "单号？")
        require("E-21" in str(server.requests[-1]), "会话未传递")
        run("router", "发货", SECONDARY_MODEL="second-provider")
        require(server.requests[-1][1]["model"] == "second-provider", "第二模型未使用")
        run("router", "发货", SECONDARY_MODEL="compatible", SECONDARY_PROVIDER="openai",
            SECONDARY_BASE_URL=url + "/v1", SECONDARY_API_KEY="local-test")
        require(server.requests[-1][0] == "/v1/chat/completions" and
                server.requests[-1][1]["model"] == "compatible", "OpenAI 兼容模型未使用")
    evaluation = run("rag", "evaluate")
    require("查询数=3" in evaluation and "RerankTop1=" in evaluation, "缺少检索对照")
    passed("检索过滤、引用、命中率与重排")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--contract", action="store_true")
    modes.add_argument("--live", action="store_true")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as work:
        if args.live:
            verify(Path(work), os.environ["OLLAMA_BASE_URL"], None)
        else:
            with HTTPServer(("127.0.0.1", 0), Endpoint) as service:
                threading.Thread(target=service.serve_forever, daemon=True).start()
                try:
                    verify(Path(work), f"http://127.0.0.1:{service.server_port}", service)
                finally:
                    service.shutdown()
