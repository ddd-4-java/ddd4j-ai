"use strict";
const $ = (id) => document.getElementById(id);
const icons = {
  check: "M20 12a8 8 0 0 1-8 8H4l1-4A8.5 8.5 0 1 1 20 12ZM9 12l2 2 4-5",
  stack: "m2 7 10-5 10 5-10 5ZM2 12l10 5 10-5M2 17l10 5 10-5",
  chart: "M3 3v18h18M8 16v-5m5 5V5m5 11V8",
  refresh: "M21 10a9 9 0 0 0-16-4L3 9m0-6v6h6M3 14a9 9 0 0 0 16 4l2-3m0 6v-6h-6",
  search: "M17 10a7 7 0 1 0-14 0 7 7 0 0 0 14 0zm-2 5 6 6",
  shield: "m12 2 8 3v6q0 7-8 11-8-4-8-11V5ZM8 11l3 3 5-6",
  user: "M16 7a4 4 0 1 0-8 0 4 4 0 0 0 8 0ZM4 21a8 7 0 0 1 16 0",
  agent: "M3 14v-3a9 9 0 0 1 18 0v6q0 4-7 4M3 12h4v5H3Zm14 0h4v5h-4Z",
  left: "m15 6-6 6 6 6",
  right: "m9 6 6 6-6 6",
  tick: "m4 12 5 5L20 6",
  book: "M12 6C8 3 5 4 2 5v14q6-2 10 1 4-3 10-1V5c-3-1-6-2-10 1v14",
  plus: "M5 12h14M12 5v14",
};
function icon(key) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg"),
    path = document.createElementNS(ns, "path");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  path.setAttribute("d", icons[key]);
  svg.append(path);
  return svg;
}
document.querySelectorAll("[data-icon]").forEach((el) => el.replaceWith(icon(el.dataset.icon)));
const intentions = {
  order: "订单进度",
  logistics: "物流跟踪",
  policy: "发货政策",
  clarify: "补充信息",
  unknown: "查无订单",
  presale: "预售订单",
};
const styles = { brief: "简明", polite: "礼貌", empathetic: "共情" };
const decisions = { pending: "待审", approve: "通过", reject: "拒绝" };
const signals = {
  resolved: "问题已解决",
  top_rating: "满意度满分",
  high_qa: "质检 ≥ 90 分",
  protected_content: "含受保护内容",
  empty_or_spam: "空白或无效会话",
  complaint: "客户投诉",
  low_rating: "低满意度",
  failed_qa: "质检未通过",
  promise: "不当承诺",
  missing_identifier: "缺少标识",
  not_resolved: "问题未解决",
  escalated: "已升级",
  reopened: "再次打开",
  weak_rating: "满意度偏低",
  needs_qa: "建议复核",
  incomplete: "会话不完整",
  out_of_scope: "超出订单服务范围",
};
const tools = { query_order: "查订单", query_logistics: "查物流", search_shipping_policy: "查发货政策" };
const outcomes = {
  pass: "通过",
  tool: "工具路径",
  arguments: "参数错误",
  facts: "事实或回填",
  error: "执行异常",
};
const formats = {
  "【事实】": "保留完整事实",
  "【时效】【物流】": "先时效，再物流",
  "【物流】【时效】": "先物流，再时效",
  "【时效】【状态】": "先时效，再状态",
  "【状态】【时效】": "先状态，再时效",
};
const num = (n) => "#" + String(n).padStart(4, "0");
const ratio = (n) => (n == null ? "—" : (100 * n).toFixed(1) + "%");
const stamp = (t) => t.slice(0, 16).replace("T", " ") + " UTC";
function node(tag, cls = "", ...children) {
  const el = document.createElement(tag);
  el.className = cls;
  el.append(...children);
  return el;
}
function button(cls, text, action) {
  const el = node("button", cls, text);
  el.onclick = action;
  return el;
}
function options(id, choices, value) {
  const el = $(id);
  el.replaceChildren(...Object.entries(choices).map(([key, text]) => new Option(text, key)));
  if (value != null) el.value = value;
}
function notice(id, text = "") {
  $(id).textContent = text;
  $(id).hidden = !text;
}
let timer;
function toast(text) {
  clearTimeout(timer);
  notice("toast", text);
  timer = setTimeout(() => notice("toast"), 3000);
}
let data,
  current,
  filter = "",
  list = [],
  changed = false,
  busy = false,
  generation = 0,
  previewTimer;
let versionName,
  runId,
  referenceId,
  view = "review";
async function api(route, payload) {
  const config = payload
    ? {
        method: "POST",
        body: JSON.stringify(payload),
        headers: { "Content-Type": "application/json", "X-Workbench": data.token },
      }
    : { headers: { "X-Workbench": "local" } };
  const response = await fetch("/api/" + route, config);
  const body = await response.json();
  if (!response.ok) throw Error(body.error || "本机请求失败，请检查服务。");
  return payload ? body.result : body;
}
async function perform(task, message = "warning") {
  if (busy) return;
  busy = true;
  notice("warning");
  notice(message);
  try {
    await task();
  } catch (e) {
    notice(message, e.message);
  } finally {
    busy = false;
  }
}
function confirmAction(title, text, label) {
  $("confirm-title").textContent = title;
  $("confirm-text").textContent = text;
  $("commit").textContent = label;
  return new Promise((resolve) => {
    const dialog = $("confirm");
    dialog.returnValue = "cancel";
    dialog.onclose = () => resolve(dialog.returnValue === "ok");
    $("commit").onclick = () => dialog.close("ok");
    $("cancel").onclick = () => dialog.close("cancel");
    dialog.showModal();
  });
}
async function discard() {
  if (!changed) return true;
  return confirmAction("放弃未保存的修改？", "这条会话还未保存。可以先存为待审，再继续处理。", "放弃修改");
}
function pane(which) {
  $("review").dataset.pane = which;
  document
    .querySelectorAll("button[data-pane]")
    .forEach((b) => b.classList.toggle("active", b.dataset.pane === which));
}
function show(target) {
  view = target;
  for (const page of document.querySelectorAll("main")) page.hidden = page.id !== target;
  document.querySelectorAll("[data-view]").forEach((b) => {
    b.classList.toggle("active", b.dataset.view === target);
    b.setAttribute("aria-pressed", String(b.dataset.view === target));
  });
  if (target === "versions") versions();
  if (target === "evaluation") evaluation();
}
function queue() {
  const rows = data.rows,
    key = $("search").value.trim().toLowerCase();
  const pending = rows.filter((r) => r.decision === "pending").length;
  $("count").textContent = rows.length;
  $("progress").max = rows.length;
  $("progress").value = rows.length - pending;
  $("progress-text").textContent = rows.length - pending + " / " + rows.length;
  $("filters").replaceChildren(
    ...Object.entries({ "": "全部", ...decisions }).map(([val, text]) => {
      const label = val === "pending" ? text + " " + pending : text;
      return button(val === filter ? "active" : "", label, () => {
        filter = val;
        queue();
      });
    }),
  );
  list = rows
    .filter(
      (r) =>
        (!filter || r.decision === filter) &&
        (!$("grade").value || r.grade === $("grade").value) &&
        [num(r.no), r.label.question, intentions[r.label.intent], ...r.messages.map((m) => m.content)].some(
          (s) => s.toLowerCase().includes(key),
        ),
    )
    .sort((a, b) => (b.decision === "pending") - (a.decision === "pending"));
  $("list").replaceChildren(
    ...list.map((r) => {
      const row = button("item" + (current?.no === r.no ? " selected" : ""), "", () => choose(r.no));
      row.dataset.no = r.no;
      row.setAttribute("aria-current", String(current?.no === r.no));
      row.append(
        node(
          "div",
          "row",
          node("b", "item-name", badge(r.grade), r.grade === "D" ? "隔离会话" : intentions[r.label.intent]),
          node("span", "status " + r.decision, decisions[r.decision]),
        ),
        node("p", "", r.label.question || "内容已隔离"),
        node("span", "item-note", num(r.no) + "  ·  " + r.date + "  ·  " + r.messages.length + " 条消息"),
      );
      return row;
    }),
  );
  if (!list.length) $("list").append(node("p", "empty", "没有匹配的会话"));
  const i = list.findIndex((r) => r.no === current?.no);
  $("prev").disabled = i <= 0;
  $("next").disabled = !list.length || i === list.length - 1;
}
const badge = (g) => node("span", "grade g" + g, g);
const allowed = () => ["S", "A"].includes(current.grade);
function thread() {
  const r = current;
  $("current").textContent = num(r.no);
  $("meta").textContent =
    r.date +
    "  ·  " +
    r.messages.length +
    " 条消息  ·  " +
    (r.locked ? "后期已冻结" : r.late ? "后期会话" : "早期会话");
  $("messages").replaceChildren(
    ...r.messages.map((m) => {
      const customer = m.role === "user";
      const bubble = node("div", "bubble");
      for (const part of m.content.split(/(【订单】|【运单】|【隐去】)/)) {
        bubble.append(part.startsWith("【") ? node("mark", "", part) : part);
      }
      return node(
        "div",
        "message " + (customer ? "customer" : "agent"),
        node("div", "avatar", icon(customer ? "user" : "agent")),
        node("div", "speech", node("span", "", customer ? "客户" : "客服"), bubble),
      );
    }),
  );
  if (!r.messages.length) $("messages").append(node("div", "empty", "此记录已隔离，不展示消息正文。"));
  $("thread").scrollTop = 0;
}
function structure(value = "【事实】") {
  const choices = ["【事实】", ...(data.structures[$("intent").value] || [])];
  options("structure", Object.fromEntries(choices.map((k) => [k, formats[k]])), value);
  $("structure").disabled = choices.length === 1;
}
function manual(enabled) {
  $("manual").hidden = !enabled;
  $("phrases").hidden = enabled;
  $("mode").textContent = enabled ? "使用短语" : "手动改写";
}
function phrasing(text = "") {
  const first = data.openings.find((s) => s && text.startsWith(s)) || "";
  const last = data.closings.find((s) => s && text.endsWith(s)) || "";
  const choices = (values) => Object.fromEntries(values.map((s) => [s, s || "不添加"]));
  options("opening", choices(data.openings), first);
  options("closing", choices(data.closings), last);
  structure(text.slice(first.length, text.length - last.length) || "【事实】");
  $("rewrite").value = text || "【事实】";
  manual(!$("structure").value);
}
function label() {
  if (current.locked || !allowed()) return current.label;
  const row = { intent: $("intent").value, style: $("style").value, question: $("question").value.trim() };
  const template = $("manual").hidden
    ? $("opening").value + $("structure").value + $("closing").value
    : $("rewrite").value;
  if (!template) throw Error("改写内容需保留事实占位符。");
  if (/[^一-鿿，。！？、,.?!：:；;【】 ]/.test(row.question + template))
    throw Error("请移除编号、联系方式及非业务字符，使用脱敏占位符。");
  if (template !== "【事实】") row.rewrite = template;
  return row;
}
function preview() {
  const seq = ++generation;
  clearTimeout(previewTimer);
  $("tools").replaceChildren();
  $("answer").textContent = allowed() ? "正在核对台账…" : "仅 S、A 级可以生成训练示范。本条可记录问题并拒绝。";
  if (!allowed()) return;
  previewTimer = setTimeout(async () => {
    try {
      const response = await api("preview", { no: current.no, label: label() });
      if (seq !== generation) return;
      $("tools").replaceChildren(
        ...(response.tools.length ? response.tools : ["clarify"]).map((t) =>
          node("span", "", tools[t] || "请客户补充信息"),
        ),
      );
      $("answer").textContent = response.answer;
    } catch (e) {
      if (seq === generation) $("answer").textContent = e.message;
    }
  }, 120);
}
function editor() {
  const r = current;
  notice("problem");
  $("decision").textContent = decisions[r.decision];
  $("decision").className = "status " + r.decision;
  $("level").replaceChildren(badge(r.grade));
  $("quality").textContent = { S: "优质会话", A: "可用会话", B: "需进一步核查", C: "问题会话", D: "隔离会话" }[
    r.grade
  ];
  $("reasons").textContent = r.reasons.map((s) => signals[s] || s).join(" · ");
  options("intent", intentions, r.label.intent);
  options("style", styles, r.label.style);
  $("question").value = r.label.question;
  $("labels").disabled = r.locked || !allowed();
  $("rule").textContent = r.locked
    ? "留出期已冻结，只能更新错误归因。"
    : !allowed()
      ? "本等级不可通过。拒绝需选择至少一项原因。"
      : "原建议为" + intentions[r.suggested] + "。拒绝需选择至少一项原因。";
  phrasing(r.label.rewrite);
  $("causes").replaceChildren(
    ...Object.entries(data.causes).map(([value, text]) => {
      const b = button("chip", text, () => {
        b.setAttribute("aria-pressed", String(b.getAttribute("aria-pressed") !== "true"));
        mark();
      });
      b.dataset.cause = value;
      b.setAttribute("aria-pressed", String(r.causes.includes(value)));
      return b;
    }),
  );
  for (const key of ["pending", "approve", "reject"]) $(key).hidden = r.locked;
  $("approve").disabled = !allowed();
  $("attribute").hidden = !r.locked;
  document.querySelector(".fields").scrollTop = 0;
  changed = false;
  preview();
}
function mark() {
  changed = true;
  $("decision").textContent = "未保存";
  $("decision").className = "status pending";
  notice("problem");
}
function selectRow(no) {
  current = data.rows[no - 1];
  queue();
  thread();
  editor();
  document.querySelector(".item.selected")?.scrollIntoView({ block: "nearest" });
}
async function choose(no) {
  if (busy || !no) return;
  if (current?.no !== no) {
    if (!(await discard())) return;
    selectRow(no);
  }
  pane("conversation");
}
async function load() {
  const state = await api("state");
  data = state;
  selectRow(current?.no || state.rows.find((r) => r.decision === "pending")?.no || 1);
  show(view);
}
function save(decision) {
  perform(async () => {
    const causes = Array.from(document.querySelectorAll("#causes [aria-pressed=true]"), (b) => b.dataset.cause);
    if (decision === "reject" && !causes.length) throw Error("请选择至少一项错误归因，再拒绝本条会话。");
    const no = current.no;
    await api("save", { revision: data.revision, no, decision, causes, label: label() });
    changed = false;
    await load();
    toast(num(no) + " 已保存 · " + decisions[decision]);
  }, "problem");
}
function metric(title, value, detail) {
  return node("div", "metric", node("span", "", title), node("strong", "", value), node("small", "", detail));
}
function table(headers, rows) {
  const table = node("table");
  const header = node("tr", "", ...headers.map((h) => node("th", "", h)));
  table.append(
    node("thead", "", header),
    node("tbody", "", ...rows.map((row) => node("tr", "", ...row.map((value) => node("td", "", value))))),
  );
  table.querySelectorAll("td").forEach((cell) => (cell.dataset.label = headers[cell.cellIndex]));
  return node("div", "table-wrap", table);
}
function jump(n) {
  return button("link mono", num(n), () => {
    $("grade").value = $("search").value = filter = "";
    show("review");
    selectRow(n);
    pane("conversation");
  });
}
function versions() {
  const released = data.versions;
  const count = (d) => data.rows.filter((r) => r.decision === d).length;
  $("cutoff").textContent = "时间分界 " + stamp(data.cutoff) + " · 首次发布后冻结留出集";
  $("publish").disabled = !!released.length && !data.dirty;
  $("batch").replaceChildren(
    metric("会话总数", data.rows.length, "单租户 · 已脱敏"),
    metric("审核通过", count("approve"), "发布前仍须去重及跨期隔离"),
    metric("等待复核", count("pending"), "已拒绝 " + count("reject") + " 条"),
    metric("已发布版本", released.length, released.length ? data.dirty + " 条未发布改动" : "等待首次发布"),
  );
  const block = $("releases");
  block.replaceChildren();
  $("version-info").replaceChildren();
  if (!released.length) {
    block.append(node("div", "empty panel", "还没有数据集版本。发布前可先查看切分结果。"));
    return;
  }
  const selected = released.find((v) => v.name === versionName) || released.at(-1);
  block.append(
    node(
      "div",
      "panel",
      node("h2", "", "版本记录"),
      table(
        ["版本", "发布时间", "训练", "留出", "排除", "变更会话", "评测记录"],
        [...released].reverse().map((v) => [
          button("version " + (v === selected ? "active" : ""), v.name, () => {
            versionName = v.name;
            versions();
          }),
          stamp(v.time),
          v.report.train,
          v.report.holdout,
          v.report.reviews - v.report.train - v.report.holdout,
          v === released[0] ? "首次发布" : v.changed.length,
          data.reports.filter((r) => r.version === v.name).length,
        ]),
      ),
    ),
  );
  const v = selected,
    r = v.report,
    e = r.excluded;
  const versionPath = "versions/" + v.name;
  const snippet = '--dataset "$DESK/' + versionPath + '" --key-file "$KEY"';
  const copy = button("plain", "复制训练参数", () =>
    perform(async () => {
      await navigator.clipboard.writeText(snippet);
      toast("已复制数据集与密钥文件参数");
    }),
  );
  const header = node("div", "row", node("h2", "", v.name + " 版本明细"), copy);
  const tags = node("div", "tools");
  for (const [k, n] of Object.entries(v.causes)) tags.append(node("span", "", data.causes[k] + " " + n));
  const changes = node("div", "changes", "变更会话  ");
  for (const n of v.changed) changes.append(jump(n));
  const counts = table(
    ["意图", "训练", "留出"],
    Object.entries(intentions).map(([k, title]) => [title, r.intents.train[k] || 0, r.intents.holdout[k] || 0]),
  );
  const details = node(
    "div",
    "summary",
    node("h3", "", "排除原因"),
    node(
      "p",
      "",
      "跨期隔离 " +
        (e.cross_cutoff || 0) +
        " · 重复 " +
        (e.duplicate || 0) +
        " · 拒绝 " +
        (e.reject || 0) +
        " · 待审 " +
        (e.pending || 0),
    ),
    node("h3", "", "错误归因"),
    tags.childElementCount ? tags : node("p", "", "暂无标注"),
    v.changed.length ? changes : node("p", "", "初始版本"),
    node("h3", "", "离线训练与评测"),
    node("code", "", snippet),
    node("p", "hint", "将 DESK 指向本机工作区，KEY 指向原密钥文件。为 experiment 和 evaluate 传入同一组参数。"),
    node("p", "hint", "清单 SHA-256 · " + v.hashes["manifest.json"]),
  );
  $("version-info").append(node("div", "panel", header, node("div", "split", details, counts)));
  if (v.diff.length) {
    const describe = (entry) =>
      node(
        "div",
        "snapshot",
        node(
          "b",
          "",
          decisions[entry.decision] +
            " · " +
            intentions[entry.label.intent] +
            " · " +
            styles[entry.label.style],
        ),
        node("p", "", entry.label.question),
        node("p", "", entry.label.rewrite || "默认台账回答"),
        node("p", "hint", entry.causes.map((k) => data.causes[k]).join(" · ") || "无错误归因"),
      );
    $("version-info").append(
      node(
        "div",
        "panel",
        node("h2", "", "相邻版本标注变化"),
        table(
          ["会话", "上一版", "本版"],
          v.diff.map((d) => [jump(d.no), describe(d.before), describe(d.after)]),
        ),
      ),
    );
  }
}
$("publish").onclick = () =>
  perform(async () => {
    const params = { revision: data.revision };
    const p = await api("plan", params);
    const frozen = data.rows.filter((r) => r.late && r.decision === "pending").length;
    const warning = !data.versions.length && frozen ? "其中 " + frozen + " 条后期待审会话将永久排除。" : "";
    const text =
      "将封存 " +
      p.train +
      " 条训练样本、" +
      p.holdout +
      " 条留出题，排除 " +
      (p.reviews - p.train - p.holdout) +
      " 条。" +
      warning +
      "发布后保留此版本，留出集保持冻结。仅写入本机工作区。";
    if (!(await confirmAction("确认发布数据集？", text, "确认发布"))) return;
    versionName = await api("publish", params);
    await load();
    toast(versionName + " 已发布");
  });
const explanations = {
  waybill_as_order: "运单号误作订单号",
  order_as_waybill: "订单号误作运单号",
  identifier_as_warehouse: "编号或前缀误作仓库",
  tool_order: "调用顺序错误",
  wrong_tool: "工具选择错误",
  missing_call: "缺少工具调用",
  extra_call: "多余工具调用",
  wrong_argument: "参数不符",
  tool_result: "工具回填不符",
  facts: "答复事实不符",
  transcript: "消息序列异常",
  protocol: "模型输出协议异常",
  runtime: "执行异常",
};

function verdict(value, evidence) {
  if (!evidence || value === "pass") return node("span", value === "pass" ? "good" : "bad", outcomes[value]);
  const cell = node("div", "verdict", node("span", "bad", explanations[evidence.reason] || outcomes[value]));
  if (evidence.step) {
    const name = (k) => (k ? tools[k] || "未知工具" : "无调用");
    let step = "第 " + evidence.step + " 步";
    step +=
      evidence.expected === evidence.actual
        ? " · " + name(evidence.expected)
        : " · 应" + name(evidence.expected) + " / 实际" + name(evidence.actual);
    cell.append(node("small", "", step));
  }
  return cell;
}

// 只配对同一发布版本、相同基座及逐题序号一致的记录，不把两次运行当成更多样本。
function against(current, reference) {
  if (!reference) return current;
  const cases = current.cases.map((c, i) => {
    const previous = reference.cases[i];
    return {
      ...c,
      base: previous.tuned,
      evidence: { base: previous.evidence?.tuned, tuned: c.evidence?.tuned },
    };
  });
  return {
    ...current,
    base: reference.tuned,
    cases,
    models: [reference.models[1], current.models[1]],
    by_intent: Object.fromEntries(
      Object.entries(current.by_intent).map(([k, v]) => [
        k,
        { base: reference.by_intent[k].tuned, tuned: v.tuned },
      ]),
    ),
    improved: cases.filter((c) => c.base !== "pass" && c.tuned === "pass").length,
    regressed: cases.filter((c) => c.base === "pass" && c.tuned !== "pass").length,
  };
}

function bar(metric, cls, label) {
  const meter = node("progress", cls);
  meter.max = 1;
  meter.value = metric.completion;
  meter.setAttribute("aria-label", label + "通过率");
  return node("div", "bar", meter, node("b", "", metric.solved + "/" + metric.n));
}
function evaluation() {
  const panel = $("comparison"),
    reports = data.reports;
  panel.replaceChildren();
  $("pick-runs").hidden = !reports.length;
  if (!reports.length) {
    panel.append(
      node(
        "div",
        "empty panel",
        node("h2", "", "等待评测结果"),
        node(
          "p",
          "",
          "请用已发布版本在本机完成 experiment 或 evaluate，再通过 workbench.py attach 导入报告，刷新查看。",
        ),
      ),
    );
    return;
  }
  const run = reports.find((x) => x.id === runId) || reports.at(-1);
  const label = (x) =>
    x.version + " · " + stamp(x.time) + " · " + x.models[1].slice(0, 6) + " / " + x.id.slice(0, 5);
  options("run", Object.fromEntries([...reports].reverse().map((x) => [x.id, label(x)])), run.id);
  const compatible = reports.filter(
    (x) =>
      x.id !== run.id &&
      x.dataset === run.dataset &&
      x.version === run.version &&
      x.models[0] === run.models[0] &&
      x.cases.length === run.cases.length &&
      x.cases.every((c, i) => c.no === run.cases[i].no && c.intent === run.cases[i].intent),
  );
  const ref = compatible.find((x) => x.id === referenceId);
  options(
    "reference",
    { "": "原始基座", ...Object.fromEntries(compatible.map((x) => [x.id, label(x)])) },
    ref?.id || "",
  );
  const r = against(run, ref);
  const left = ref ? "对照模型" : "基座",
    right = ref ? "本次模型" : "微调";
  const a = r.base,
    b = r.tuned,
    delta = ((100 * (b.solved - a.solved)) / a.n).toFixed(1);
  panel.append(
    node(
      "div",
      "metrics",
      metric(
        "完整任务通过",
        a.solved + " → " + b.solved,
        "共 " + a.n + " 题 · " + (delta > 0 ? "+" : "") + delta + " 个百分点",
      ),
      metric(
        "工具路径正确率",
        ratio(a.tool_selection) + " → " + ratio(b.tool_selection),
        "仅统计 " + a.tool_cases + " 道工具题",
      ),
      metric(
        "路径及参数正确率",
        ratio(a.tool_arguments) + " → " + ratio(b.tool_arguments),
        "工具名称、顺序和实参",
      ),
      metric("改善 / 退步", r.improved + " / " + r.regressed, "微调后仍未通过 " + (b.n - b.solved) + " 题"),
    ),
  );
  const results = table(
    ["意图", left, right],
    Object.entries(r.by_intent).map(([k, g]) => [
      intentions[k],
      bar(g.base, "base", left),
      bar(g.tuned, "tuned", right),
    ]),
  );
  const cost = table(
    ["指标", left, right],
    [
      ["完整通过率", ratio(a.completion), ratio(b.completion)],
      ["平均耗时", a.mean_ms + " ms", b.mean_ms + " ms"],
      ["P95 耗时", a.p95_ms + " ms", b.p95_ms + " ms"],
      ["已记录 token", a.total_tokens.toLocaleString(), b.total_tokens.toLocaleString()],
      ["用量缺失 / 异常", a.missing_usage + " / " + a.errors, b.missing_usage + " / " + b.errors],
    ],
  );
  panel.append(
    node(
      "div",
      "split",
      node("div", "panel", node("h2", "", "各意图通过数"), results),
      node("div", "panel", node("h2", "", "质量与开销"), cost),
    ),
  );
  const pick = node("select");
  pick.setAttribute("aria-label", "筛选逐题结果");
  for (const [key, text] of Object.entries({ all: "全部题目", fail: "仍未通过", up: "改善", down: "退步" }))
    pick.add(new Option(text, key));
  const cases = node("div");
  function draw() {
    const items = r.cases.filter(
      (c) =>
        ({
          all: true,
          fail: c.tuned !== "pass",
          up: c.base !== "pass" && c.tuned === "pass",
          down: c.base === "pass" && c.tuned !== "pass",
        })[pick.value],
    );

    cases.replaceChildren(
      items.length
        ? table(
            ["会话", "意图", left, right, "变化"],
            items.map((c) => [
              jump(c.no),
              intentions[c.intent],
              verdict(c.base, c.evidence?.base),
              verdict(c.tuned, c.evidence?.tuned),
              (c.base === "pass") === (c.tuned === "pass") ? "—" : c.tuned === "pass" ? "改善" : "退步",
            ]),
          )
        : node("div", "empty", "没有匹配的题目"),
    );
  }
  pick.onchange = draw;
  draw();
  panel.append(
    node(
      "div",
      "panel",
      node("div", "row", node("h2", "", "逐题诊断"), pick),
      cases,
      node(
        "p",
        "hint",
        "模型摘要（" +
          left +
          " / " +
          right +
          "） " +
          r.models.map((m) => m.slice(0, 12)).join(" / ") +
          " · 数据集 " +
          r.dataset.slice(0, 12),
      ),
    ),
  );
}
$("reference").onchange = () => {
  referenceId = $("reference").value;
  evaluation();
};
$("run").onchange = () => {
  referenceId = null;
  runId = $("run").value;
  evaluation();
};
$("refresh").onclick = () =>
  perform(async () => {
    if (await discard()) {
      runId = referenceId = null;
      await load();
      toast("工作区已刷新");
    }
  });
$("search").oninput = $("grade").onchange = queue;
for (const [id, step] of [
  ["prev", -1],
  ["next", 1],
])
  $(id).onclick = () => choose(list[list.findIndex((r) => r.no === current.no) + step]?.no);
$("labels").oninput = (event) => {
  if (event.target.id === "intent") structure();
  mark();
  preview();
};
$("mode").onclick = () => {
  if ($("manual").hidden) {
    $("rewrite").value = $("opening").value + $("structure").value + $("closing").value;
    manual(true);
    $("rewrite").focus();
  } else {
    phrasing();
    mark();
    preview();
  }
};
$("reset").onclick = () => {
  phrasing();
  mark();
  preview();
};
for (const key of Object.keys(decisions)) $(key).onclick = () => save(key);
$("attribute").onclick = () => save(current.decision);
document.querySelectorAll("button[data-pane]").forEach((b) => (b.onclick = () => pane(b.dataset.pane)));
document.querySelectorAll("[data-view]").forEach(
  (b) =>
    (b.onclick = () =>
      perform(async () => {
        if (b.dataset.view === view || !(await discard())) return;
        if (changed) editor();
        show(b.dataset.view);
      })),
);
window.addEventListener("beforeunload", (e) => {
  if (changed) {
    e.preventDefault();
    e.returnValue = true;
  }
});
pane("conversation");
perform(load);
