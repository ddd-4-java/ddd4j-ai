"""在一次性工作区验证独立智能体应用。--contract 只验证 HTTP 协议，--live 使用外部模型。"""
import argparse
from contextlib import contextmanager
from datetime import datetime, timedelta
from http.server import HTTPServer
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import threading
import time
from urllib import request, error
import uuid

from verify_samples import AGENTS, LocalOllama, check_jar, runtime_env


def require(ok, reason):
    if not ok:
        raise AssertionError(reason)


@contextmanager
def app(name, home, config):
    jar = check_jar("ddd4j-ai-sample-agent-" + name)
    env = runtime_env(str(home / "runtime"), None)
    env.update(AGENT_HOME=str(home), **config)
    log = home / (name + ".log")
    client = request.build_opener(request.ProxyHandler({}))
    with log.open("w") as output:
        proc = subprocess.Popen(
            ["java", "-Xmx384m", "-XX:TieredStopAtLevel=1", f"-Dagentscope.state.home={home}/states",
             "-jar", str(jar), "--server.port=0"], cwd=home, env=env, stdout=output, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 100
            while proc.poll() is None and time.monotonic() < deadline:
                match = re.search(r"Tomcat started on port (\d+)", log.read_text(errors="replace"))
                if match:
                    break
                time.sleep(.25)
            else:
                raise AssertionError(f"{name} 未启动，检查模型、工作目录和依赖。为避免泄漏凭据，省略启动日志。")

            def call(route, body=None, origin=None):
                headers = {"Content-Type": "application/json"}
                if origin:
                    headers["Origin"] = origin
                data = None if body is None else json.dumps(body, ensure_ascii=False).encode()
                req = request.Request("http://127.0.0.1:" + match[1] + "/api/" + route, data, headers)
                with client.open(req, timeout=300) as res:
                    if route.endswith("/messages"):
                        require(res.headers.get_content_type() == "text/event-stream", "缺少 SSE")
                        events = [json.loads(line[5:]) for line in res.read().decode().splitlines()
                                  if line.startswith("data:") and line[5:].strip()]
                        require(events and events[-1]["type"] == "done" and not values(events, "error"),
                                name + " 未完成推理，检查模型配置、工具支持和迭代限制")
                        require(any(values(events, "answer")), name + " 缺少最终回答")
                        return events
                    return json.load(res)

            require(call("info")["model"] == config["LLM_MODEL_NAME"], name + " 模型配置错误")
            yield call
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=20)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


def reject(status, call, *args, **kwargs):
    try:
        call(*args, **kwargs)
    except error.HTTPError as exc:
        require(exc.code == status, f"预期 HTTP {status}，实际 {exc.code}")
    else:
        raise AssertionError(f"应被拒绝 HTTP {status}")


def values(events, kind, name=None):
    return [e["value"] for e in events if e["type"] == kind and (name is None or e["name"] == name)]


def ask(call, session, text, *tools):
    events = call(session + "/messages", {"text": text})
    for tool in tools:
        require("SUCCESS" in values(events, "tool", tool) and any(values(events, "output", tool)),
                "缺少工具结果 " + tool + "，实际调用 " + str([e["name"] for e in events if e["type"] == "tool"]))
    return events


def ask_patch(call, session, prompt):
    """只读评审未生成预览时，在同一会话补充一次明确请求。绝不重放批准或候选执行。"""
    events = ask(call, session, prompt, "read_file")
    if "SUCCESS" not in values(events, "tool", "propose_patch"):
        require(not call(session + "/pending"), "存在未识别的待审批操作")
        print("模型只返回评审，继续要求同一会话生成补丁预览", flush=True)
        events.extend(ask(call, session, "请根据刚才读取的两份文件和任务要求，立即调用 propose_patch 提交唯一原文替换预览。"
                          "只完成补丁预览，用户稍后在界面自行确认。", "propose_patch"))
    require("SUCCESS" in values(events, "tool", "propose_patch") and any(values(events, "output", "propose_patch")),
            "未实际生成候选补丁")
    return events


def check_chart(events):
    rows = json.loads(values(events, "output", "run_sql_preview")[-1])["rows"]
    require(len(rows) == 2 and rows[0]["label"] == "键盘" and rows[0]["sales"] == 480
            and rows[0]["refund_pct"] == 12.5 and rows[1]["sales"] == 260, "实际分组查询结果错误")


def decide(call, session, events, accept, marker):
    require("尚未执行" in values(events, "answer")[-1], "模型提前宣称操作已完成")
    item = call(session + "/pending")
    require(marker in item["preview"], "缺少预期预览 " + marker)
    body = {"token": item["token"], "decision": "approve" if accept else "cancel"}
    reject(409, call, new_session() + "/decision", body)
    reject(400, call, session + "/decision", dict(body, decision="other"))
    reject(409, call, session + "/messages", {"text": "重复提交"})
    result = call(session + "/decision", body)["result"]
    reject(409, call, session + "/decision", body)
    require(not call(session + "/pending"), "确认令牌未消费")
    return result


def new_session():
    return "sessions/" + str(uuid.uuid4())


def live(home, config):
    with app("chat", home, config) as call:
        session = new_session()
        events = ask(call, session, "查询订单 DDD20260001，告诉我最新物流状态和该仓的发货规则。",
                     "query_order", "query_logistics", "search_shipping_policy")
        require("SF-217" in str(values(events, "output")) and "48" in values(events, "answer")[-1],
                "回答没有使用发货规则")
        followup = ask(call, session, "我刚才问的订单编号是什么？")
        require("DDD20260001" in values(followup, "answer")[-1], "未保留上轮订单")
        print("通过 Chat 真实模型、多轮订单和物流规则查询", flush=True)
    with app("coding", home, config) as call:
        session = new_session()
        source = home / "coding/workspace/PriceCalculator.java"
        original = source.read_text()
        events = ask_patch(call, session, "请读取 PriceCalculator.java 和 PriceCalculatorTest.java，修复金额精度问题并提交一份替换预览，"
                     "用两次 BigDecimal.valueOf 分别转换乘数，再 multiply，最后用 doubleValue() 转回 double。必须调用 propose_patch，before 只填原表达式 unit * count，after 也只填表达式，不带 return 和分号。")
        require(source.read_text() == original and len(values(events, "output", "read_file")) >= 2, "未读取两份源码或已提前写入")
        result = decide(call, session, events, True, "独立评审")
        require("修改前失败，修改后 4/4 通过" in result and source.read_text() != original, "容器回归或补丁写入失败")
        print("通过 Coding 真实模型、独立评审、确认及 Docker 修复前失败与修复后 4/4 通过", flush=True)
    with app("data", home, config) as call:
        events = ask(call, new_session(), "请按商品统计销售额和退款率，生成对比图。请用实际查询结果回答。", "run_sql_preview")
        check_chart(events)
        require("480" in values(events, "answer")[-1], "模型回答没有引用商品销售额")
        print("通过 Data 真实模型、H2 只读聚合与图表数据", flush=True)
    with app("paw", home, config) as call:
        session = new_session()
        events = ask(call, session, "请记住这个偏好，以后我的技术日报都用中文写，按项目代号 HZ-042 汇总。", "remember_preference")
        memory = home / "paw/workspace/memory/MEMORY.md"
        require(not memory.exists(), "未确认就写入偏好")
        decide(call, session, events, True, "HZ-042")
        require("HZ-042" in memory.read_text(), "未保存记忆")
    with app("paw", home, config) as call:
        session = new_session()
        events = ask(call, session, "请调用 read_memory 查询已确认的长期偏好，告诉我日报的项目代号。", "read_memory")
        require("HZ-042" in values(events, "answer")[-1], "重启后丢失偏好")
        events = ask(call, session, "请读取工作区 project.md 和 daily-report 技能并生成日报，通过 propose_report 提交供我确认，不要直接保存。",
                     "read_file", "load_skill", "propose_report")
        output = home / "paw/workspace/outputs"
        require(not list(output.glob("*.md")), "未确认就保存了报告")
        decide(call, session, events, True, "HZ-6207")
        require(any("HZ-6207" in f.read_text() for f in output.glob("*.md")), "报告未使用项目原文")
        print("通过 Paw 真实模型、重启后长期记忆、资料读取、技能和报告确认", flush=True)


def result_json(events, tool):
    return json.loads(values(events, "output", tool)[-1])


def hotel_journey(call, contract_mode=False):
    """同一会话验证条件累积和家庭设施依据，供综合验收复用。"""
    session = new_session()
    require(set(call("info")["tools"]) == {"search_hotels", "search_by_facilities", "get_hotel_detail",
                                         "find_near_subway", "compare_hotels"}, "酒店模式不应获得订单工具")
    steps = [("找泳池", "帮我找北京有游泳池的酒店。请调用 search_hotels 检索，城市为北京，设施数组只填游泳池。", 5),
             ("限预算", "在刚才的结果上把价格控制在 500 元以内。请调用 search_hotels，只补充 maxPrice。", 3),
             ("高评分", "再筛选评分 4.5 以上的，调用 search_hotels，只补充 minRating，保留先前条件。", 2)]
    for case, prompt, total in steps:
        events = ask(call, session, case if contract_mode else prompt, "search_hotels")
        result = result_json(events, "search_hotels")
        require(result["total"] == total, f"酒店逐轮筛选 {case} 预期 {total}，实际 {result['total']}")
    require({h["id"] for h in result["hotels"]} == {101, 102}, "价格或评分边界错误")
    events = ask(call, session, "亲子对比" if contract_mode else
                 "请用 compare_hotels 对比筛选出的两家酒店，哪家更适合带孩子入住？请引用具体设施。", "compare_hotels")
    require("儿童乐园" in str(values(events, "output", "compare_hotels")), "缺少亲子设施依据")
    if not contract_mode:
        require("玉泉小院" in values(events, "answer")[-1], "推荐没有依据家庭设施")
    if contract_mode:
        for prompt in ("酒店详情", "地铁", "健身"):
            tool, _, marker = ContractModel.cases[prompt]
            events = ask(call, session, prompt, tool)
            require(marker in str(values(events, "output", tool)), "酒店工具缺少 " + marker)
        fresh = ask(call, new_session(), "找泳池", "search_hotels")
        require(result_json(fresh, "search_hotels")["total"] == 5, "酒店条件跨会话污染")
    print("通过 Chat 酒店多轮筛选、价格与评分闭区间和家庭设施比较", flush=True)


def analysis_journey(call, contract_mode=False):
    session = new_session()
    prompt = ("计划查询" if contract_mode else
              "调用 run_query_plan 查询 orders，dimensions 为 product 和 month，metrics 为 sales_amount 和 refund_rate。"
              "仅保留月份 2026-10（field 为 month、operator 为 EQ、value 为 2026-10），"
              "按 refund_rate DESC 排序，limit 为 10，chart 为 bar。请解释第一行。")
    events = ask(call, session, prompt, "run_query_plan")
    result = result_json(events, "run_query_plan")
    require(len(result["rows"]) == 2 and result["rows"][0]["product"] == "键盘"
            and result["rows"][0]["refund_rate"] == 25 and result["rows"][0]["sales_amount"] == 160
            and "2026-10" not in result["sql"] and "2026-10" in result["parameters"], "查询计划或参数化结果不符")
    events = ask(call, session, "改折线" if contract_mode else "请只调用 redraw_chart 将刚才的结果换成折线图 line。",
                 "redraw_chart")
    again = result_json(events, "redraw_chart")
    require(again["chart"] == "line" and again["rows"] == result["rows"], "换图篡改了原始结果")
    print("通过 Data 多维受限查询、参数绑定与结果重绘", flush=True)


def paw_journey(home, config, contract_mode=False):
    schedule = home / "paw/workspace/schedules/tasks.json"
    with app("paw", home, config) as call:
        session = new_session()
        events = ask(call, session, "创建周报" if contract_mode else
                     "请调用 schedule_weekly 创建每周五下午五点生成项目周报的任务，星期用 FRIDAY。", "schedule_weekly")
        require(not schedule.exists(), "未确认即保存任务")
        decide(call, session, events, True, "FRIDAY 17:00")
        require(json.loads(schedule.read_text())[0]["day"] == "FRIDAY", "周报任务未保存")
    with app("paw", home, config) as call:
        session = new_session()
        events = ask(call, session, "列任务" if contract_mode else "调用 list_tasks 列出现有定时任务的编号和时间。", "list_tasks")
        require("FRIDAY 17:00" in str(values(events, "output", "list_tasks")), "重启丢失周报任务")
        events = ask(call, session, "更新周报" if contract_mode else
                     "将上述编号 1 的周报改成每周四 17:00。请使用 update_task，day 为 THURSDAY，保留原描述。", "update_task")
        decide(call, session, events, True, "THURSDAY 17:00")
        require(json.loads(schedule.read_text())[0]["day"] == "THURSDAY", "周报任务未修改")
        events = ask(call, session, "取消周报" if contract_mode else
                     "请使用 cancel_task 取消刚才编号 1 的周报任务。", "cancel_task")
        decide(call, session, events, True, "取消后续执行")
        require(json.loads(schedule.read_text())[0]["cancelled"], "任务未取消")
        if contract_mode:
            events = ask(call, session, "查历史", "task_history")
            require("暂无执行记录" in str(values(events, "output", "task_history")), "历史结果不符")
    print("通过 Paw 任务审批、重启恢复、按编号修改及取消", flush=True)


def coding_journey(home, config):
    prompts = {
        "feature": ("OrderDiscount", "实现注释中的满减。使用整数运算，金额单位为分，要处理非正金额和封顶。只替换 return subtotal; 这一条语句，不要替换方法签名和大括号。"),
        "test": ("BoundaryCases", "补充免运费边界测试。只替换方法内一行 // 注释，不要替换方法签名和大括号。加入对 freeShipping.test(99)、"
                  "freeShipping.test(100)、freeShipping.test(101) 的断言，期望依次为 false、true、true，"
                  "请用 Java assert 断言这三个边界，执行时启用 -ea。"),
        "refactor": ("ShippingPolicy", "重构 free，偏远地区永远不免运费。free 保留 !remote && 判断，"
                     "仅将后面的金额条件原样提取到接收 member 和 amount 的独立 private static boolean 方法，"
                     "不要在辅助方法里判断 remote。before 需要包含完整的原 free 方法和方法结束的大括号。"
                     "after 是两个完整方法，不要包含类的最外层大括号。"),
        "diagnose": ("QuantityParser", "先读取 stacktrace.txt，分析异常位置。修复输入为空、非数字、负数、"
                     "溢出和前后空格问题。使用 java.util.Objects.isNull、trim、Math.max 和 try/catch NumberFormatException，禁止正则表达式。只替换 return Integer.parseInt(raw); 这一行，保留方法签名和首尾括号。"),
    }
    for task, (name, goal) in prompts.items():
        with app("coding", home, dict(config, CODING_TASK=task)) as call:
            session = new_session()
            source = home / "coding" / task / "workspace" / (name + ".java")
            original = source.read_text()
            if task == "refactor":
                goal += "请核对原文件，before 精确使用下面三行。\n" + "\n".join(original.splitlines()[2:5]) + "\n"
            print(f"开始 Coding {task} 真实模型验收", flush=True)
            events = ask_patch(call, session, f"请实际读取 {name}.java 和 {name}Test.java。{goal}"
                         "使用 propose_patch 提交一次最小替换预览，before 必须是源文件中的唯一原文，保持原有空格。")
            require(source.read_text() == original and len(values(events, "output", "read_file")) >= 2,
                    f"{task} 未读取必要源码或已提前修改")
            if task == "diagnose":
                require("NumberFormatException" in str(values(events, "output", "read_file")), "未核对异常堆栈")
            result = decide(call, session, events, True, "独立评审")
            expected = "修改前通过" if task == "refactor" else "修改前失败"
            require(expected in result and "修改后 4/4 通过" in result and source.read_text() != original,
                    f"{task} 修改前后容器验收未通过")
            print(f"通过 Coding {task} 真实补丁、独立评审与容器验收", flush=True)
    with app("coding", home, dict(config, CODING_TASK="review")) as call:
        session = new_session()
        require("propose_patch" not in call("info")["tools"], "只读审查暴露了修改工具")
        events = ask(call, session, "读取 ImportReader.java，逐行定位资源泄漏和空文件空指针两类问题。"
                     "请分别用 add_finding 记录准确的文件名、行号（第一行从 1 开始）、原因和修复建议。"
                     "以 read_file 输出竖线左侧的实际行号为准。资源泄漏标在创建资源的行，空指针标在调用 trim 的行。", "read_file", "add_finding")
        events = ask(call, session, "调用 list_findings 核对两项问题及评分。", "list_findings")
        require("2/2" in str(values(events, "output", "list_findings")), "审查没有覆盖两个实际位置及建议")
        print("通过 Coding 只读评审及不可修改的两处定位验收", flush=True)


def scheduled_journey(home, config):
    """按本机时钟安排一次真实提醒，等待后台模型调用完成并检查历史。"""
    with app("paw", home, config) as call:
        due = datetime.now() + timedelta(seconds=120)
        at = due.strftime("%H:%M")
        target = (due.date() + timedelta(days=2)).isoformat()
        session = new_session()
        text = (f"请使用 schedule_reminder 为 {target} 这个里程碑提前 2 天的 {at} 创建一次提醒。"
                "请在提醒正文保留 project.md 的验收单号和阻塞事项。")
        events = ask(call, session, text, "schedule_reminder")
        decide(call, session, events, True, due.strftime("%Y-%m-%d %H:%M"))
        print("已批准临时提醒，等待本机时间 " + at, flush=True)
        workspace = home / "paw/workspace"
        deadline = time.monotonic() + 300
        while time.monotonic() < deadline:
            rows = [file.read_text() for file in (workspace / "schedules/history").glob("*.txt")]
            require(not any("FAILED" in row for row in rows), "定时提醒执行失败")
            if any("SUCCESS" in row for row in rows):
                require(len(rows) == 1, "定时任务重复执行")
                break
            time.sleep(2)
        else:
            raise AssertionError("约定分钟未生成提醒或未在规定时间内完成")
        files = list((workspace / "outputs").glob("*.md"))
        require(len(files) == 1 and "HZ-6207" in files[0].read_text(), "提醒草稿缺失或缺少验收单号")
        events = ask(call, new_session(), "请用 task_history 查最近一次提醒的执行记录。", "task_history")
        require("SUCCESS" in str(values(events, "output", "task_history")), "没有查到执行历史")
        print("通过 Paw 定时提醒、真实模型生成草稿、任务历史和单号核对", flush=True)


def extended_live(home, config):
    with app("chat", home, dict(config, CHAT_SCENE="hotel")) as call:
        hotel_journey(call)
    with app("data", home, config) as call:
        analysis_journey(call)
    paw_journey(home, config)
    coding_journey(home, config)


class ContractModel(LocalOllama):
    """只在 --contract 中返回工具请求。工具由实际打包的 Java 应用执行。"""
    cases = {
        "找泳池": ("search_hotels", {"criteria": {"city": "北京", "facilities": ["游泳池"]}}, "玉泉小院"),
        "限预算": ("search_hotels", {"criteria": {"maxPrice": 500}}, "白桦庭酒店"),
        "高评分": ("search_hotels", {"criteria": {"minRating": 4.5}}, "白桦庭酒店"),
        "亲子对比": ("compare_hotels", {"ids": [101, 102]}, "儿童乐园"),
        "酒店详情": ("get_hotel_detail", {"id": 104}, "未知"),
        "地铁": ("find_near_subway", {"station": "玉泉站"}, "玉泉小院"),
        "健身": ("search_by_facilities", {"facilities": ["健身房"]}, "玉泉小院"),
        "计划查询": ("run_query_plan", {"plan": {"dataset": "orders", "dimensions": ["product", "month"],
                        "metrics": ["sales_amount", "refund_rate"], "limit": 10, "chart": "bar",
                        "filters": [{"field": "month", "operator": "EQ", "value": "2026-10"}],
                        "sort": [{"field": "refund_rate", "direction": "DESC"}]}}, "160"),
        "改折线": ("redraw_chart", {"chart": "line"}, "line"),
        "创建周报": ("schedule_weekly", {"day": "FRIDAY", "time": "17:00", "task": "项目周报"}, "尚未执行"),
        "更新周报": ("update_task", {"id": 1, "day": "THURSDAY"}, "尚未执行"),
        "取消周报": ("cancel_task", {"id": 1}, "尚未执行"),
        "列任务": ("list_tasks", {}, "周报"),
        "查历史": ("task_history", {}, "暂无执行记录"),
        "订单检查": ("query_order", {"id": "DDD20260001"}, "SF-217"),
        "读取测试": ("read_file", {"name": "PriceCalculatorTest.java"}, "PriceCalculator.total"),
        "商品汇总": ("run_sql_preview", {"dimension": "product"}, "480"),
        "记住中文": ("remember_preference", {"text": "偏好中文"}, "尚未执行"),
    }

    def do_POST(self):
        payload = self.read_body()
        self.server.requests.append((self.path, payload))
        last = payload["messages"][-1]
        case = self.cases.get(last.get("content")) if isinstance(last.get("content"), str) else None
        message = {"role": "assistant", "content": "contract-answer"}
        if last["role"] == "user" and case:
            name, args, _ = case
            function = {"name": name, "arguments": json.dumps(args, ensure_ascii=False)}
            message.update(content="", tool_calls=[{"id": "call-" + uuid.uuid4().hex,
                                                      "type": "function", "function": function}])
        reason = "tool_calls" if "tool_calls" in message else "stop"
        self.send_json({"id": "test", "object": "chat.completion", "model": "contract",
                        "choices": [{"index": 0, "finish_reason": reason, "message": message}]})

    def log_message(self, *args):
        pass


def contract(home):
    prompts = {"chat": "订单检查", "training": "订单检查", "coding": "读取测试", "data": "商品汇总", "paw": "记住中文"}
    with HTTPServer(("127.0.0.1", 0), ContractModel) as server:
        config = dict(LLM_MODEL_NAME="contract", LLM_STREAM="false",
                      LLM_BASE_URL=f"http://127.0.0.1:{server.server_port}")
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            for name in AGENTS:
                with app(name, home, config) as call:
                    server.requests = []
                    session = new_session()
                    prompt = prompts[name]
                    tool, _, marker = ContractModel.cases[prompt]
                    reject(403, call, "info", origin="https://example.invalid")
                    reject(400, call, session + "/messages", {"text": " "})
                    events = ask(call, session, prompt, tool)
                    require(len(server.requests) == 2 and all(p == "/v1/chat/completions" for p, _ in server.requests),
                            "应有请求和工具回填两次模型调用")
                    actual = {x["function"]["name"] for x in server.requests[0][1]["tools"]}
                    declared = set(call("info")["tools"])
                    require(actual == declared and tool in actual, f"{name} 工具清单不一致 {actual ^ declared}")
                    last = server.requests[-1][1]["messages"][-1]
                    require(last["role"] == "tool" and marker in last["content"], name + " 缺少实际工具回填")
                    if name in ("chat", "training"):
                        require(actual == {"query_order", "query_logistics", "search_shipping_policy"},
                                "订单工具越界或缺失")
                        ask(call, session, "追问")
                        require(prompt in str(server.requests[-1][1]["messages"]), "会话历史缺失")
                        ask(call, new_session(), "追问")
                        require(prompt not in str(server.requests[-1][1]["messages"]), "新会话复用了旧历史")
                    if name == "data":
                        check_chart(events)
                        analysis_journey(call, True)
                    if name == "paw":
                        result = decide(call, session, events, False, "偏好中文")
                        require("已取消" in result and not (home / "paw/workspace/memory/MEMORY.md").exists(),
                                "取消后不允许写入")
                    print(f"通过 agent-{name} HTTP 契约、SSE 和实际工具回填", flush=True)
            with app("chat", home, dict(config, CHAT_SCENE="hotel")) as call:
                hotel_journey(call, True)
            paw_journey(home, config, True)
        finally:
            server.shutdown()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--contract", action="store_true", help="仅用本机 HTTP 测试端点")
    mode.add_argument("--live", action="store_true", help="向所配置模型发送示例数据，可能计费")
    parser.add_argument("--confirm-fixtures", action="store_true", help="允许在一次性工作区确认示例补丁、记忆与报告")
    scenarios = parser.add_mutually_exclusive_group()
    scenarios.add_argument("--scheduled-only", action="store_true", help="仅验收 Paw 真实定时提醒，约需 2 至 5 分钟")
    scenarios.add_argument("--extended", action="store_true", help="真实模型追加酒店、查询计划、任务管理与其余五类编码场景")
    args = parser.parse_args()
    if args.contract and (args.extended or args.scheduled_only):
        parser.error("扩展推理和定时提醒需要 --live")
    with tempfile.TemporaryDirectory(prefix="ddd4j-agent-test-") as temp:
        home = Path(temp)
        if args.contract:
            contract(home)
            return
        if not args.confirm_fixtures or not os.getenv("LLM_MODEL_NAME", "").strip():
            parser.error("--live 要求配置 LLM_MODEL_NAME 并指定 --confirm-fixtures")
        config = {k: os.environ[k] for k in ("LLM_MODEL_NAME", "LLM_BASE_URL", "LLM_API_KEY", "LLM_STREAM")
                  if k in os.environ}
        if args.scheduled_only:
            scheduled_journey(home, config)
            return
        live(home, config)
        if args.extended:
            extended_live(home, config)


if __name__ == "__main__":
    main()
