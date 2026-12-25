"""工作台只使用本测试临时生成的订单会话。"""

import copy
import json
import tempfile
import unittest
from pathlib import Path

from conversations import import_rows
from corpus import load_bundle
from dataset import clean, example, read, save
from test_history import CUTOFF, KEY, record


class StudioTest(unittest.TestCase):
    def setUp(self):
        home = tempfile.TemporaryDirectory()
        self.addCleanup(home.cleanup)
        self.root = Path(home.name)
        self.home = self.root / "desk"
        self.source = self.root / "review.jsonl"
        raw = self.root / "synthetic.jsonl"
        save(
            raw,
            [
                record(),
                record(2, "请帮忙查一下配送时间和快递所在城市", "09"),
                record(3, complaint=True),
                record(4, spam=True),
            ],
        )
        self.rows = import_rows(raw, KEY)
        self.rows.sort(key=lambda x: (x["case"]["grade"] != "S", x["case"]["start"]))
        for r in self.rows[:2]:
            r["decision"] = "approve"
        save(self.source, self.rows)
        from studio import Studio

        self.desk = Studio.create(self.home, self.source, KEY, CUTOFF)

    def edit(self, no=1, decision="approve", causes=(), **kwargs):
        view = self.desk.state()
        label = dict(view["rows"][no - 1]["label"], **kwargs)
        self.desk.save(view["revision"], no, decision, label, list(causes))

    def release(self):
        return self.desk.publish(self.desk.state()["revision"])

    def test_display_only_signed_masked_evidence(self):
        view = self.desk.state()
        text = json.dumps(view, ensure_ascii=False)
        self.assertIn("【订单】", text)
        for item in self.rows:
            for value in [item["case"]["id"], item["signature"], *item["case"]["links"].values()]:
                self.assertNotIn(value, text)
        for value in ("client-1", "ORD-A", "13:20", "tenant_id", str(self.home)):
            self.assertNotIn(value, text)
        self.assertFalse(next(r for r in view["rows"] if r["grade"] == "D")["messages"])

    def test_reject_forged_evidence_unmasked_labels_and_wrong_key(self):
        from studio import Studio

        for index, field in enumerate(["case", "label"]):
            rows = copy.deepcopy(self.rows)
            rows[0][field]["question"] = "private@example.org"
            bad = self.root / f"bad{index}.jsonl"
            save(bad, rows)
            with self.assertRaises(ValueError):
                Studio.create(self.root / str(index), bad, KEY, CUTOFF)
        with self.assertRaises(ValueError):
            Studio(self.home, b"a" * 32).state()

    def test_source_is_read_only_and_decisions_survive_restart(self):
        from studio import Conflict, Studio

        original = self.source.read_bytes()
        version = self.desk.state()["revision"]
        other = Studio(self.home, KEY)
        self.edit(decision="pending", intent="presale", causes=["intent"])
        current = Studio(self.home, KEY).state()["rows"][0]
        self.assertEqual(
            ("pending", "presale", ["intent"]),
            (current["decision"], current["label"]["intent"], current["causes"]),
        )
        self.assertEqual(original, self.source.read_bytes())
        with self.assertRaises(Conflict):
            other.save(version, 1, "reject", self.rows[0]["label"], ["facts"])

    def test_untrusted_labels_and_invalid_attribution_never_persist(self):
        original = self.desk.state()
        for changes in (
            {"rewrite": "保证明天送达。【事实】"},
            {"rewrite": "【事实】【事实】"},
            {"rewrite": "【物流】"},
            {"rewrite": "13800000000【事实】"},
            {"rewrite": "【事实】\n"},
            {"rewrite": "【事实】张三"},
            {"question": "查【订单】 1234"},
            {"intent": "policy"},
            {"answer": "test"},
            {"causes": ["unknown@example.org"]},
            {"causes": ["intent", "intent"]},
            {"decision": "reject"},
            {"decision": "release"},
            {"no": 0},
        ):
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                self.edit(**changes)
        self.assertEqual(original, self.desk.state())

    def test_low_grade_can_only_be_attributed_or_rejected(self):
        for no in (3, 4):
            with self.assertRaises(ValueError):
                self.edit(no)
            self.edit(no, "reject", ["quality"])
        self.release()
        summary = self.desk.state()["versions"][0]
        self.assertEqual({"quality": 2}, summary["causes"])
        self.assertEqual(2, summary["report"]["excluded"]["reject"])

    def test_preview_and_approved_rewrite_flow_to_masked_sft(self):
        label = dict(self.rows[0]["label"], style="brief", rewrite="感谢您的耐心等待。【时效】【物流】")
        sample = self.desk.preview(1, label)
        self.assertTrue(sample["answer"].startswith("感谢您的耐心等待。"))
        self.assertLess(sample["answer"].index("小时"), sample["answer"].index("中转中心"))
        self.edit(causes=["missing"], **label)
        self.release()
        bundle = load_bundle(self.home / "versions/v0001", KEY)
        row = bundle.train[0]
        self.assertEqual(sample["answer"], row["answer"])
        trace = {
            "id": row["id"],
            "question": row["question"],
            "messages": example(row),
            "error": None,
            "tokens": 2,
            "elapsed_ms": 100,
        }
        samples, _ = clean(bundle.train, [trace], reviewed=True)
        self.assertEqual(row["answer"], samples[0]["messages"][-1]["content"])
        self.assertNotIn("missing", str(samples))

    def test_manual_rewrite_preserves_fixed_facts_and_safe_transitions(self):
        template = "您好！感谢您的耐心等待。【时效】另外，【物流】如有疑问，请随时联系我。"
        self.edit(style="brief", rewrite=template)
        self.release()
        row = load_bundle(self.home / "versions/v0001", KEY).train[0]
        self.assertIn("另外，运单", row["answer"])
        self.assertNotIn("【", row["answer"])
        for bad in (
            "【物流】另外，【物流】",
            "【时效】已退款，【物流】",
            "您好！【状态】【时效】",
            "【时效】请联系小明，【物流】",
            "【事实】请加我微信。",
            "【事实】保证送达。",
        ):
            with self.assertRaises(ValueError):
                self.edit(rewrite=bad)

    def test_versions_are_immutable_and_holdout_is_frozen(self):
        self.release()
        folder = self.home / "versions/v0001"
        original = load_bundle(folder, KEY)
        with self.assertRaises(ValueError):
            self.release()
        with self.assertRaises(ValueError):
            self.edit(2, intent="unknown")
        self.edit(intent="presale", causes=["intent"])
        self.release()
        self.assertEqual(original, load_bundle(folder, KEY))
        new = load_bundle(self.home / "versions/v0002", KEY)
        self.assertEqual(original.holdout, new.holdout)
        self.assertNotEqual(original.train, new.train)
        v2 = self.desk.state()["versions"][1]
        self.assertEqual([1], v2["changed"])
        self.assertEqual("order", v2["diff"][0]["before"]["label"]["intent"])
        self.assertEqual("presale", v2["diff"][0]["after"]["label"]["intent"])
        self.edit(style="polite", intent="unknown")
        self.assertEqual(v2, self.desk.state()["versions"][1])

    def test_reject_cross_period_collision_before_release(self):
        self.release()
        self.edit(question=self.rows[1]["label"]["question"])
        with self.assertRaises(ValueError):
            self.release()
        self.assertFalse((self.home / "versions/v0002").exists())

    def test_tampered_version_is_rejected(self):
        self.release()
        path = self.home / "versions/v0001/train.jsonl"
        path.write_text("[]\n")
        with self.assertRaises(ValueError):
            self.desk.state()

    def test_preflight_counts_match_release_without_writing(self):
        report = self.desk.plan(self.desk.state()["revision"])
        self.assertEqual(0, len(self.desk.state()["versions"]))
        self.release()
        self.assertEqual(report, self.desk.state()["versions"][0]["report"])

    def test_demo_reserves_only_synthetic_cases_for_review(self):
        from history_demo import desk_examples

        first = desk_examples(self.rows)
        self.assertEqual(self.rows[0]["decision"], "approve")
        self.assertEqual(first[0]["decision"], "approve")
        self.assertEqual(first[1]["decision"], "approve")
        self.assertEqual([r["signature"] for r in self.rows], [r["signature"] for r in first])

    def test_tampered_draft_and_review_never_load(self):
        self.release()
        for path in [self.home / "draft.json", self.home / "versions/v0001/review.json"]:
            original = path.read_bytes()
            blob = json.loads(original)
            blob["data"]["labels"][0]["label"]["style"] = "brief"
            path.write_text(json.dumps(blob))
            with self.assertRaises(ValueError):
                self.desk.state()
            path.write_bytes(original)

    def test_empty_or_untrusted_version_directory_cannot_redirect_writes(self):
        path = self.home / "versions"
        path.rmdir()
        outside = self.root / "outside"
        outside.mkdir()
        path.symlink_to(outside, target_is_directory=True)
        with self.assertRaises(ValueError):
            self.release()
        self.assertEqual([], list(outside.iterdir()))

    def test_read_only_historical_case_can_be_attributed_after_release(self):
        self.release()
        self.edit(2, causes=["intent"])
        self.release()
        self.assertEqual({"intent": 1}, self.desk.state()["versions"][1]["causes"])
        for filename in ("holdout.jsonl", "train.jsonl"):
            first, second = [
                (self.home / "versions" / v / filename).read_bytes() for v in ["v0001", "v0002"]
            ]
            self.assertEqual(first, second)

    def test_cannot_publish_empty_splits(self):
        self.edit(decision="reject", causes=["facts"])
        with self.assertRaises(ValueError):
            self.release()
        self.assertFalse(list((self.home / "versions").iterdir()))

    def test_report_bound_to_version_and_recomputed_from_raw_traces(self):
        from assessment import attach
        from dataset import score
        from run import OPTIONS, compare

        self.release()
        bundle = load_bundle(self.home / "versions/v0001", KEY)
        row = bundle.holdout[0]
        models = {"ddd4j-order:base-test": "a" * 64, "ddd4j-order:lora-test": "b" * 64}
        results = []
        for i, model in enumerate(models):
            messages = example(row)
            if not i:
                messages[-1]["content"] = "unverified response"
            trace = {
                "model": model,
                "id": row["id"],
                "question": row["question"],
                "messages": messages,
                "error": None,
                "tokens": 51,
                "elapsed_ms": 200,
            }
            save(self.root / (model.split(":")[1] + ".jsonl"), [trace])
            results.append([score(row, trace)])
        report = compare(*results)
        report.update(
            models=models,
            options=OPTIONS,
            dataset_sha256=bundle.hashes["manifest.json"],
            holdout_sha256=bundle.hashes["holdout.jsonl"],
            by_intent={"order": {k: report[k] for k in ("base", "tuned")}},
        )
        path = self.root / "comparison.json"
        for field in (
            "dataset_sha256",
            "holdout_sha256",
            "details",
            "tuned",
            "by_intent",
            "diagnostics",
        ):
            path.write_text(json.dumps(dict(report, **{field: None})))
            with self.assertRaises(ValueError):
                attach(self.desk, "v0001", path)
        # 已保存的旧报告无诊断字段，仍须通过同样的轨迹校验并重建归因。
        report.pop("diagnostics")
        path.write_text(json.dumps(report))
        with self.assertRaises(ValueError):
            attach(self.desk, "../v0001", path)
        attach(self.desk, "v0001", path)
        card = self.desk.state()["reports"][0]
        self.assertEqual(1, card["tuned"]["solved"])
        self.assertEqual("facts", card["cases"][0]["base"])
        self.assertEqual("facts", card["cases"][0]["evidence"]["base"]["reason"])
        self.assertEqual({"facts": 1}, card["diagnostics"]["base"])
        self.assertNotIn(row["id"], str(card))
        self.assertNotIn("unverified response", str(card))
        with self.assertRaises(ValueError):
            attach(self.desk, "v0001", path)
        trace_file = self.root / "lora-test.jsonl"
        wrong = read(trace_file)[0]
        wrong["model"] = "ddd4j-order:base-test"
        trace_file.write_text(json.dumps(wrong))
        with self.assertRaises(ValueError):
            attach(self.desk, "v0001", path)

    def test_loopback_host_origin_token_body_and_routes(self):
        import threading
        from http.client import HTTPConnection

        from workbench import server

        site = server(self.desk, 0)
        self.addCleanup(site.server_close)
        thread = threading.Thread(target=site.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True)
        thread.start()
        self.addCleanup(site.shutdown)
        addr = site.server_address
        self.assertEqual("127.0.0.1", addr[0])

        def request(method, url, payload=None, **headers):
            conn = HTTPConnection(*addr, timeout=4)
            try:
                conn.request(method, url, json.dumps(payload) if payload is not None else None, headers)
                response = conn.getresponse()
                self.assertEqual("no-store", response.getheader("Cache-Control"))
                return response.status, response.read()
            finally:
                conn.close()

        self.assertEqual(403, request("GET", "/api/state", Host="external.invalid")[0])
        self.assertEqual(403, request("GET", "/api/state")[0])
        token = {"X-Workbench": "local"}
        status, body = request("GET", "/api/state", **token)
        self.assertEqual(200, status)
        view = json.loads(body)
        self.assertEqual(404, request("GET", "/../source.json")[0])
        self.assertEqual(404, request("GET", "/api/state?path=x")[0])
        post = {"Origin": f"http://{addr[0]}:{addr[1]}", "Content-Type": "application/json", **token}
        url = "/api/publish"
        valid = {"revision": view["revision"]}
        self.assertEqual(403, request("POST", url, valid, **post)[0])
        post["X-Workbench"] = view["token"]
        self.assertEqual(403, request("POST", url, valid, **dict(post, Origin="null"))[0])
        self.assertEqual(
            403, request("POST", url, valid, **dict(post, **{"Content-Type": "text/plain"}))[0]
        )
        self.assertEqual(404, request("POST", "/api/train", valid, **post)[0])
        self.assertEqual(413, request("POST", url, "a" * 70000, **post)[0])
        status, error = request("POST", url, dict(valid, path="masked-secret"), **post)
        self.assertEqual(400, status)
        self.assertNotIn(b"masked-secret", error)
        self.assertEqual(200, request("POST", url, valid, **post)[0])
        self.assertEqual(409, request("POST", url, valid, **post)[0])
