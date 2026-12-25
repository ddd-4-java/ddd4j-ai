"""对已打包的示例进行离线检查。在仓库根目录用 JDK 21 和 Python 3 运行。"""
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import threading
import time
from urllib import parse, request
import xml.etree.ElementTree as ET
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
SAMPLES = ROOT / "ddd4j-ai-samples"
MCP = ("server", "client", "agent", "native")
EXTRA = "image observation prompt tools vision".split()
AGENTS = ("chat", "coding", "data", "paw", "training")
BASIC = "asr chat document embedding flow mcp memory ocr rag router sst tts vectordb".split()


def projects(folder):
    pom = ET.parse(folder / "pom.xml")
    return {node.text for node in pom.findall("{*}subprojects/{*}subproject")}


def check_layout():
    expected = {"ddd4j-ai-sample-" + name for name in BASIC + EXTRA + ["agent", "integrated", "app"]}
    if SAMPLES.name not in projects(ROOT):
        raise AssertionError("缺少示例聚合项目")
    if "ddd4j-ai-sample-app" in projects(ROOT) or (ROOT / "ddd4j-ai-sample-app").exists():
        raise AssertionError("sample-app 应只在 samples 下聚合")
    if projects(SAMPLES) != expected:
        raise AssertionError(f"示例模块不匹配 {projects(SAMPLES) ^ expected}")
    if (SAMPLES / "src").exists():
        raise AssertionError("示例父 POM 不应包含业务源码或测试")
    parent = SAMPLES / "ddd4j-ai-sample-agent"
    children = {"ddd4j-ai-sample-agent-" + name for name in AGENTS}
    if projects(parent) != children:
        raise AssertionError("需要五个独立智能体应用")
    mcp = SAMPLES / "ddd4j-ai-sample-mcp"
    members = {"ddd4j-ai-sample-mcp-" + item for item in MCP}
    if projects(mcp) != members:
        raise AssertionError("缺少独立 MCP 应用")
    return sorted((expected - {parent.name, mcp.name}) | children | members)


def check_runtime_versions(module, libs):
    # 父 BOM 的显式版本可能覆盖 Boot 管理的部分制品。检查最终 JAR，避免只在启用某个功能时才发现缺类。
    families = {
        "Kotlin JVM": r"kotlin-(?:stdlib(?:-jdk[78])?|reflect)",
        "OpenTelemetry": r"opentelemetry-(?:api|context|common|sdk(?:-\w+)?|exporter-[a-z-]+)",
        "Micrometer": r"micrometer-(?:commons|core|observation|jakarta9|registry-prometheus)",
        "Reactor Netty": r"reactor-netty-(?:core|http)",
    }
    for family, pattern in families.items():
        artifact = re.compile(pattern + r"-(\d.+)\.jar")
        versions = {match[1] for lib in libs if (match := artifact.fullmatch(lib))}
        if len(versions) > 1:
            raise AssertionError(f"{module} 的 {family} 版本不一致 {sorted(versions)}")


def check_jar(module):
    home = SAMPLES / "ddd4j-ai-sample-agent" if module.startswith("ddd4j-ai-sample-agent-") else SAMPLES
    if module.startswith("ddd4j-ai-sample-mcp-"):
        home = SAMPLES / "ddd4j-ai-sample-mcp"
    jar = home / module / "target" / (module + ".jar")
    with ZipFile(jar) as archive:
        if b"Start-Class:" not in archive.read("META-INF/MANIFEST.MF"):
            raise AssertionError(f"{jar} 缺少启动入口")
        libs = [Path(f).name for f in archive.namelist() if f.startswith("BOOT-INF/lib/")]
        check_runtime_versions(module, libs)
        scenario = module.removeprefix("ddd4j-ai-sample-")
        component = "mcp" if scenario in ("mcp-client", "mcp-agent") else scenario
        if component in BASIC and not any(f.startswith(f"ddd4j-ai-extension-{component}-") for f in libs):
            raise AssertionError(f"{module} 未打入对应扩展")
        if any(f.startswith("ddd4j-ai-sample-") for f in libs):
            raise AssertionError(f"{module} 引入了其他示例")
        if any(f.startswith("spring-ai-ollama-") for f in libs):
            if not any(f.startswith("netty-resolver-dns-native-macos-") and "osx-aarch_64" in f for f in libs):
                raise AssertionError(f"{module} 缺少 Apple Silicon DNS 解析器")
        if scenario in ("mcp-native", "mcp-client", "mcp-server") and any(f.startswith("agentscope-") for f in libs):
            raise AssertionError("独立 MCP 示例不应拉入 AgentScope")
        if scenario.startswith("agent-"):
            if any(name.endswith("/DemoChatModel.class") for name in archive.namelist()):
                raise AssertionError("演示模型进入真实运行包")
            if not any(name.startswith("ddd4j-ai-extension-agent-") for name in libs):
                raise AssertionError("未引入 Ddd4j Agent 组件")
        if scenario.startswith("agent-") and "META-INF/LICENSE-AGENTSCOPE.txt" not in archive.namelist():
            raise AssertionError("缺少 AgentScope 许可")
    return jar


class LocalOllama(BaseHTTPRequestHandler):
    """只提供测试响应，保留客户端的真实 HTTP 请求供检查。"""

    def read_body(self):
        # Reactor Netty 分块发送请求，BaseHTTPRequestHandler 不代为解码请求体。
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            data = bytearray()
            while True:
                size = int(self.rfile.readline().split(b";", 1)[0], 16)
                if not size:
                    self.rfile.readline()
                    break
                data.extend(self.rfile.read(size))
                self.rfile.readline()
        else:
            data = self.rfile.read(int(self.headers["Content-Length"]))
        return json.loads(data)

    def send_json(self, response):
        data = json.dumps(response).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        request = self.read_body()
        self.server.requests.append((self.path, request))
        if self.path == "/api/embed":
            inputs = request["input"]
            count = len(inputs) if isinstance(inputs, list) else 1
            response = {"model": "all-minilm", "embeddings": [[1.0, 0.0]] * count}
        elif self.path == "/v1/chat/completions":
            response = {"id": "run-1", "object": "chat.completion", "model": "qwen2.5:0.5b",
                        "choices": [{"index": 0, "finish_reason": "stop",
                                     "message": {"role": "assistant", "content": "agent-answer"}}]}
        elif self.path == "/api/chat":
            response = {"model": "qwen2.5:0.5b", "done": True, "done_reason": "stop",
                        "message": {"role": "assistant", "content": "fixture-answer"}}
        else:
            self.send_error(404)
            return
        self.send_json(response)


def runtime_env(workspace, url):
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "HOME", "LANG", "TMPDIR", "SystemRoot")
           if k in os.environ}
    env["AGENTSCOPE_WORKSPACE"] = workspace
    if url:
        env.update(OLLAMA_BASE_URL=url, SPRING_AI_OLLAMA_BASE_URL=url)
    return env


def run(jar, workspace, *args, url=None):
    result = subprocess.run(
        ["java", "-XX:TieredStopAtLevel=1", "-XX:ActiveProcessorCount=2", "-Xmx384m",
         f"-Dagentscope.state.home={workspace}/states", "-jar", str(jar), *args], cwd=workspace, timeout=120,
        env=runtime_env(workspace, url),
        stdout=subprocess.PIPE, text=True)
    if result.returncode:
        raise AssertionError(f"{jar.name} 退出码 {result.returncode}\n{result.stdout[-2500:]}")
    if list((Path(workspace) / "states").rglob("agent_state.json")):
        raise AssertionError(f"{jar.name} 将临时对话写入了共享状态目录")
    return result.stdout


def verify_web(jar, workspace, server, url):
    """只监听本机，由 Tomcat 分配端口，避免抢占使用者的 8080。"""
    log = Path(workspace) / "web.log"
    with log.open("w") as output:
        proc = subprocess.Popen(
            ["java", "-jar", str(jar), "--server.address=127.0.0.1", "--server.port=0"],
            cwd=workspace, env=runtime_env(workspace, url), stdout=output, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 120
            while proc.poll() is None and time.monotonic() < deadline:
                match = re.search(r"Tomcat started on port (\d+)", log.read_text(errors="replace"))
                if match:
                    break
                time.sleep(0.4)
            else:
                raise AssertionError("Web 应用启动失败\n" + log.read_text(errors="replace")[-2500:])
            base = "http://127.0.0.1:" + match[1]
            client = request.build_opener(request.ProxyHandler({}))

            def call(path, method="GET", **params):
                server.requests = []
                req = request.Request(base + path + "?" + parse.urlencode(params), method=method)
                with client.open(req, timeout=40) as response:
                    body = response.read().decode()
                    if path == "/chat/stream":
                        event = re.search(r"(?m)^data: ?fixture-answer\r?$", body)
                        if response.headers.get_content_type() != "text/event-stream" or not event:
                            raise AssertionError("未收到预期的 SSE 事件")
                        return
                    expected = {"status": "ingested"} if path == "/rag/ingest" else {"answer": "fixture-answer"}
                    if "conversationId" in params:
                        expected["conversationId"] = params["conversationId"]
                    if json.loads(body) != expected:
                        raise AssertionError(f"{path} 返回内容不符 {body}")
                return [r["messages"] for endpoint, r in server.requests if endpoint == "/api/chat"]

            call("/chat", q="订单")
            call("/chat/session", "POST", conversationId="a", q="warehouse-217")
            same = call("/chat/session", "POST", conversationId="a", q="上一轮说了什么")
            other = call("/chat/session", "POST", conversationId="b", q="上一轮说了什么")
            if "warehouse-217" not in str(same) or not other or "warehouse-217" in str(other):
                raise AssertionError("Web 会话历史未正确保留或隔离")
            call("/rag/ingest", "POST", content="shipping-mark-217")
            if "shipping-mark-217" not in str(call("/rag/ask", q="发货规则")):
                raise AssertionError("Web RAG 未将入库资料发送至模型")
            call("/chat/stream", q="发货")
            print("通过 app 对话、会话隔离、RAG 和 SSE (本地 HTTP 契约)", flush=True)
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=20)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


if __name__ == "__main__":
    training = SAMPLES / "ddd4j-ai-sample-agent" / "ddd4j-ai-sample-agent-training" / "training"
    subprocess.run([sys.executable, "-B", "-m", "unittest", "discover", "-s", str(training)], check=True)
    jars = {name.removeprefix("ddd4j-ai-sample-"): check_jar(name) for name in check_layout()}
    print(f"已检查 {len(jars)} 个独立可执行 JAR", flush=True)
    with tempfile.TemporaryDirectory() as workspace:
        for name, args, expected in [
            ("asr", [], ["16000"]),
            ("ocr", [], ["Order 217"]),
            ("tts", [], ["订单已确认", "送达"]),
            ("sst", [], ["AZURE_SPEECH_KEY"]),
            ("memory", ["杭州"], ["杭州", "trip 消息数 = 0", "work 消息数 = 2"]),
            ("document", [], ["48 小时", "发货"]),
        ]:
            output = run(jars[name], workspace, *args)
            for fragment in expected:
                if fragment not in output:
                    raise AssertionError(f"{name} {args} 未输出 {fragment}")
            print(f"通过 {name} {' '.join(args)}", flush=True)

        with HTTPServer(("127.0.0.1", 0), LocalOllama) as server:
            url = f"http://127.0.0.1:{server.server_port}"
            threading.Thread(target=server.serve_forever, daemon=True).start()
            try:
                for name, args, expected in [
                    ("chat", ["订单-51"], "fixture-answer"),
                    ("embedding", [], "南京仓 维度 = 2"),
                    ("flow", ["订单-51"], "fixture-answer"),
                    ("rag", [], "fixture-answer"),
                    ("router", [], "fixture-answer"),
                    ("vectordb", [], "杭州仓"),
                    ("integrated", ["chat"], "fixture-answer"),
                    ("integrated", ["knowledge"], "48 小时"),
                    ("integrated", ["rag"], "fixture-answer"),
                    ("integrated", ["document"], "fixture-answer"),
                    ("integrated", ["agent"], "agent-answer"),
                    ("integrated", ["router"], "fixture-answer"),
                    ("integrated", ["flow"], "fixture-answer"),
                ]:
                    server.requests = []
                    output = run(jars[name], workspace, *args, url=url)
                    prompts = [r["messages"] for path, r in server.requests if path == "/api/chat"]
                    if not server.requests or expected not in output:
                        raise AssertionError(f"{name} 未完成模型调用")
                    scenario = args[0] if name == "integrated" else name
                    if scenario in ("rag", "agent", "document") and "48 小时" not in str(prompts):
                        raise AssertionError("RAG 资料没有进入模型请求")
                    if scenario == "router" and (len(prompts) != 2 or prompts[0][0] == prompts[1][0]):
                        raise AssertionError("轮询未切换客户端")
                    if scenario == "flow" and (len(prompts) != 2 or "fixture-answer" not in str(prompts[1])):
                        raise AssertionError("后继节点没有收到分类结果")
                    if name == "vectordb" and ("北京仓" in output or "删除后 east 命中数 = 0" not in output):
                        raise AssertionError("向量检索越过租户过滤条件")
                    if args == ["chat"] and (len(prompts) != 2 or "fixture-answer" not in str(prompts[1])):
                        raise AssertionError("第二轮请求缺少第一轮回答")
                    if scenario == "agent":
                        reviews = [r for path, r in server.requests if path == "/v1/chat/completions"]
                        if len(reviews) != 1 or "fixture-answer" not in str(reviews[0]["messages"]):
                            raise AssertionError("智能体没有收到检索增强回答")
                    print(f"通过 {name} {' '.join(args)} (本地 HTTP 契约)", flush=True)
                verify_web(jars["app"], workspace, server, url)
            finally:
                server.shutdown()

    subprocess.run([sys.executable, str(ROOT / "scripts/verify_agents.py"), "--contract"], check=True)

    for verifier in ("verify_mcp.py", "verify_media.py", "verify_foundation.py", "verify_integrated.py"):
        subprocess.run([sys.executable, str(ROOT / "scripts" / verifier), "--contract"], check=True)
