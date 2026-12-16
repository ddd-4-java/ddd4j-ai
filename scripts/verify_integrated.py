"""跨进程验收。契约模式由回环端点生成工具请求，真实模式只发送仓内教学数据。"""
import argparse
from contextlib import contextmanager
from http.server import ThreadingHTTPServer
import os
from pathlib import Path
import tempfile
import threading

from verify_agents import ContractModel
from verify_foundation import Endpoint, execute, require
from verify_mcp import boot
from verify_media import pixel
from verify_samples import runtime_env


class AgentEndpoint(ContractModel):
    cases = {
        "请调用 search_hotels 查北京有游泳池的酒店。": ContractModel.cases["找泳池"],
        "请在上一轮条件上再加每晚不高于500元，调用 search_hotels 查询。": ContractModel.cases["限预算"],
        "请调用 run_query_plan 查询 orders，dimensions 为 product 和 month，metrics 为 sales_amount 和 refund_rate，"
        "chart 为 line，limit 为 10。": ("run_query_plan", {"plan": {"dataset": "orders", "dimensions": ["product", "month"],
                "metrics": ["sales_amount", "refund_rate"], "chart": "line", "limit": 10}}, "line"),
        "请调用 read_file 读取 ImportReader.java。仅复述带行号的源码，暂不评审。":
            ("read_file", {"name": "ImportReader.java"}, "trim"),
        "只读审查刚才的 ImportReader.java。定位资源泄漏和空文件空指针，按竖线左侧的实际行号分别调用 add_finding，"
        "记录文件名、原因和修复建议。资源泄漏标在创建资源的行，空指针标在调用 trim 的行。不要把方法声明行当作缺陷位置。":
            ("add_finding", {"file": "ImportReader.java", "start_line": 9, "severity": "high",
                             "description": "资源未关闭", "suggestion": "使用 try 自动关闭"}, "ImportReader.java:9"),
        "调用 list_findings 核对两项问题及评分。": ("list_findings", {}, "ImportReader.java:9"),
        "请读取长期偏好 read_memory 和项目资料 project.md，按偏好总结当前待办。": ("read_memory", {}, "偏好"),
    }


@contextmanager
def model(handler):
    with ThreadingHTTPServer(("127.0.0.1", 0), handler) as server:
        server.requests = []
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield server, f"http://127.0.0.1:{server.server_port}"
        finally:
            server.shutdown()
            thread.join()


def clients(home, url, config, live=False):
    env = runtime_env(str(home / "runtime"), None)
    env.update(AGENT_HOME=str(home), **config)
    for scenario, name, options, markers in (
            ("hotel", "chat", {"CHAT_SCENE": "hotel"}, ["search_hotels", "白桦庭酒店"]),
            ("analytics", "data", {}, ["run_query_plan", "refund_rate", "line"]),
            ("assistant", "paw", {}, ["read_memory"]),
            ("review", "coding", {"CODING_TASK": "review"}, ["add_finding", "list_findings", "ImportReader.java:9"])):
        with boot(home, "agent-" + name, {**env, **options}) as origin:
            out = execute(home, url, "integrated", scenario, env=dict(AGENT_PORT=origin.rsplit(":", 1)[1]))
            require(all(s in out for s in markers), "缺少真实工具输出 " + scenario)
            if scenario == "hotel":
                require(out.count("search_hotels ") >= 2 and '"total":3' in out, "未保持首轮筛选条件")
            if scenario == "review" and live:
                require("2/2" in out, "评审未找到两个准确位置")
            print("通过综合示例与独立进程 " + name, flush=True)


def business(home, url, service=None):
    config = {"OLLAMA_CHAT_MODEL": os.environ.get("OLLAMA_CHAT_MODEL", "qwen3:4b-instruct") if not service else "test",
              "OLLAMA_EMBED_MODEL": os.environ.get("OLLAMA_EMBED_MODEL", "all-minilm") if not service else "embedding"}

    def run(*args, **extra):
        return execute(home, url, "integrated", *args, env={**config, **extra})

    policy = home / "policy.txt"
    policy.write_text("杭州仓的现货订单在付款后 48 小时内发货。", encoding="utf-8")
    require('"supported":true' in run("enterprise", str(policy)), "缺少知识库依据")
    require('"supported":true' in run("learn", str(policy), "杭州仓现货发货时效是多少？", "48 小时"), "未进入追问")
    if service:
        last = str(service.requests[-1][1]["messages"])
        require("我的答案" in last and "出一道简答题" in last, "学习助手未复用上下文")
    notes = home / "daily.txt"
    notes.write_text("E-21 已按时交付。", encoding="utf-8")
    require("E-21" in run("daily", str(notes)), "日报遗漏原始编号")
    if service:
        require("E-21 48 小时" in str(service.requests[-1]), "Flow 节点未传递结果")
        invoice = home / "test.png"
        invoice.write_bytes(pixel(85))
        require("合计 128.50" in run("invoice", str(invoice)), "票据金额解析失败")
    print("通过知识库、学习追问、日报" + ("和票据" if service else ""), flush=True)
    with boot(home, "mcp-server", runtime_env(str(home), None)) as origin:
        answer = run("orders", MCP_PORT=origin.rsplit(":", 1)[1])
        require('"supported":true' in answer and answer.count("SF-7001") >= 2, "订单客服缺少检索或物流信息")
        if service:
            request = str(service.requests[-1][1]["messages"])
            require(all(x in request for x in ("ORD-1001", "SF-7001", "刚才订单", "48 小时")), "多轮物流上下文不完整")
    print("通过订单 MCP、检索与多轮会话", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--contract", action="store_true")
    mode.add_argument("--live", action="store_true")
    parser.add_argument("--confirm-fixtures", action="store_true")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        if args.contract:
            with model(Endpoint) as (endpoint, base):
                business(folder, base, endpoint)
            with model(AgentEndpoint) as (_, base):
                clients(folder, base, dict(LLM_MODEL_NAME="contract", LLM_STREAM="false", LLM_BASE_URL=base))
        else:
            if not args.confirm_fixtures or not os.getenv("LLM_MODEL_NAME") or not os.getenv("OLLAMA_BASE_URL"):
                parser.error("需设置 LLM_MODEL_NAME 和 OLLAMA_BASE_URL，并指定 --confirm-fixtures")
            base = os.environ["OLLAMA_BASE_URL"]
            business(folder, base)
            clients(folder, base, {k: os.environ[k] for k in ("LLM_MODEL_NAME", "LLM_BASE_URL", "LLM_API_KEY",
                                                             "LLM_STREAM") if k in os.environ}, True)
