"""本机合成记录回归。测试不访问网络、模型、真实导出或用户密钥。"""

import copy
import csv
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import history
import run
from conversations import import_rows, mask
from corpus import build, load_bundle
from dataset import clean, example, partition, read, save, score

KEY = b"h" * 32
CUTOFF = "2026-09-01T00:00:00Z"


def record(index=1, question="我的包裹现在运到哪里了，多久发货", month="08", **changes):
    code = f"ORD-A{index:06}"
    row = {
        "tenant_id": "synthetic",
        "customer_id": f"client-{index}",
        "conversation_id": f"chat-{index}",
        "order_id": code,
        "waybill": f"TEST-X{index:06}",
        "resolved": True,
        "satisfaction": 5,
        "qa_score": 95,
        "messages": [
            {
                "timestamp": f"2026-{month}-10T13:20:00+08:00",
                "role": "customer",
                "content": question + "，订单号" + code,
            },
            {
                "timestamp": f"2026-{month}-10T13:21:02+08:00",
                "role": "agent",
                "content": "您好，查到已发货，请您查看物流进度。",
            },
        ],
    }
    row.update(changes)
    return row


def as_csv(path, rows):
    fields = [k for k in rows[0] if k != "messages"] + ["timestamp", "role", "content"]
    with path.open("w", encoding="utf-8-sig", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=fields)
        writer.writeheader()
        for row in rows:
            for m in reversed(row["messages"]):
                writer.writerow({**{k: v for k, v in row.items() if k != "messages"}, **m})


class HistoryTest(unittest.TestCase):
    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.home = Path(workspace.name)
        self.rows = [record(), record(2, "请同时核实快递当前位置与仓库交寄时限", "09")]

    def reviews(self, rows=None):
        path = self.home / "export.jsonl"
        if path.exists():
            path.unlink()
        save(path, rows if rows is not None else self.rows)
        result = import_rows(path, KEY)
        for row in result:
            row["decision"] = "approve"
        return result

    def test_csv_reorders_and_matches_jsonl_without_plaintext(self):
        path = self.home / "export.csv"
        as_csv(path, self.rows)
        csv_rows = import_rows(path, KEY)
        self.assertTrue(all(item["decision"] == "pending" for item in csv_rows))
        for item in csv_rows:
            item["decision"] = "approve"
        self.assertEqual(self.reviews(), csv_rows)
        self.assertNotIn("client-1", str(csv_rows))
        self.assertNotIn("ORD-A", str(csv_rows))
        self.assertIn("【订单】", str(csv_rows))
        self.assertNotEqual(csv_rows[0]["case"]["id"], import_rows(path, b"y" * 32)[0]["case"]["id"])

    def test_mask_and_secrets(self):
        text = (
            "收件人：仿真甲，电话 +86 138-0000-0000，联系 ０５７１－１２３４５６７８，"
            "邮箱 demo@example.invalid，住址：虚构市绿水路八号，微信：wx_fake99，"
            "证件 11010119900101001X，卡号 6222 8888 9999 0000，网址 https://example.invalid/k"
        )
        masked = mask(text, {})
        for fragment in ("仿真甲", "138", "0571", "example", "绿水路", "wx_fake", "110101", "8888"):
            self.assertNotIn(fragment, masked)
        entry = record()
        entry["messages"][0]["content"] += "，Bearer example_secret"
        review = self.reviews([entry])[0]
        self.assertEqual("D", review["case"]["grade"])
        self.assertNotIn("example_secret", str(review))

    def test_integer_identifiers_and_unknown_outcomes(self):
        row = record(
            tenant_id=42,
            customer_id=123,
            conversation_id=4321,
            waybill=None,
            resolved=None,
            satisfaction=None,
            qa_score=None,
        )
        item = self.reviews([row])[0]
        self.assertEqual("B", item["case"]["grade"])
        self.assertIn("not_resolved", item["case"]["reasons"])
        self.assertNotIn("4321", str(item["case"]["links"]))
        with self.assertRaises(ValueError):
            self.reviews([record(customer_id=True)])

    def test_invalid_data_fails_closed(self):
        for row in (
            record(customer_id=""),
            record(resolved="maybe"),
            record(qa_score=101),
            record(satisfaction=0),
            record(messages=[{"role": "system", "content": "SECRET", "timestamp": CUTOFF}]),
        ):
            with self.assertRaises(ValueError) as err:
                self.reviews([row])
            self.assertNotIn("SECRET", str(err.exception))
        for rows in ([record(), record()], [record(), record(2, tenant_id="another")]):
            with self.assertRaises(ValueError):
                self.reviews(rows)
        with self.assertRaises(ValueError):
            self.reviews(
                [record(messages=[{"role": "customer", "content": "SECRET", "timestamp": "2026-09-01"}])]
            )

    def test_policy_review_cannot_invent_a_warehouse(self):
        row = record()
        row["messages"][0]["content"] = "上海仓多久发货"
        reviews = self.reviews([row, self.rows[1]])
        for item in reviews:
            if item["label"]["intent"] == "policy":
                item["label"]["question"] = "杭州仓多久发货"
        with self.assertRaisesRegex(ValueError, "记录"):
            build(reviews, CUTOFF, KEY)

    def test_multi_turn_context_and_quality(self):
        row = record()
        row["messages"][:0] = [
            {"role": "user", "content": "快递到哪了？", "timestamp": "2026-08-10T00:00:00Z"},
            {"role": "assistant", "content": "麻烦提供订单号", "timestamp": "2026-08-10T00:01:00Z"},
        ]
        row["messages"].append({"role": "user", "content": "谢谢", "timestamp": "2026-08-11T01:00:00Z"})
        item = self.reviews([row])[0]
        self.assertIn("快递到哪", item["label"]["question"])
        self.assertNotIn("麻烦提供", item["label"]["question"])
        self.assertNotIn("谢谢", item["label"]["question"])
        self.assertEqual("S", item["case"]["grade"])
        for expected, changes in (
            ("A", {"satisfaction": 4}),
            ("B", {"reopened": True}),
            ("B", {"resolved": False}),
            ("C", {"complaint": True}),
            ("D", {"spam": True}),
        ):
            self.assertEqual(expected, self.reviews([record(**changes)])[0]["case"]["grade"])

    def test_pending_wrong_key_and_invalid_approvals_rejected(self):
        reviews = self.reviews()
        reviews[0]["decision"] = "pending"
        with self.assertRaises(ValueError):
            build(reviews, CUTOFF, KEY)
        for change in ("grade", "tool", "unsafe", "actor", "invented", "wrong-key"):
            rows = self.reviews()
            if change == "grade":
                rows[0]["case"]["grade"] = "D"
            if change == "tool":
                rows[0]["label"]["steps"] = [["refund", "x"]]
            if change == "unsafe":
                rows[0]["label"]["question"] += "，请打13800000000"
            if change == "actor":
                rows[0]["label"]["question"] += "，联系张三"
            if change == "invented":
                rows[0]["label"]["question"] += "，DDD20260008"
            with self.assertRaises(ValueError, msg=change):
                build(rows, CUTOFF, b"x" * 32 if change == "wrong-key" else KEY)
        for change in ({"escalated": True}, {"complaint": True}, {"spam": True}):
            with self.assertRaises(ValueError):
                build(self.reviews([record(**change), self.rows[1]]), CUTOFF, KEY)

    def test_cutoff_and_linked_entities_cannot_cross(self):
        for field in ("customer_id", "order_id", "waybill"):
            pair = copy.deepcopy(self.rows)
            original = pair[1][field]
            pair[1][field] = pair[0][field]
            pair[1]["messages"][0]["content"] = pair[1]["messages"][0]["content"].replace(
                original, pair[0][field]
            )
            with self.assertRaises(ValueError, msg=field):
                build(self.reviews(pair), CUTOFF, KEY)
        for query in ("我的包裹现在运到哪里了，多久发货", "我的包裹现在运到哪里了，多久发货呀"):
            with self.assertRaises(ValueError):
                build(self.reviews([record(), record(2, query, "09")]), CUTOFF, KEY)
        self.rows[0]["messages"][-1]["timestamp"] = CUTOFF
        with self.assertRaises(ValueError):
            build(self.reviews(), CUTOFF, KEY)

    def test_duplicate_and_group_isolation_is_deterministic(self):
        rows = self.rows + [
            record(3),
            record(4, "这笔订单还有多久才到", customer_id="both"),
            record(5, "帮我看看这个单子到哪个城市了", "09", customer_id="both"),
        ]
        reviews = self.reviews(rows)
        train, holdout, report = build(reviews, CUTOFF, KEY)
        self.assertEqual((train, holdout, report), build(reviews[::-1], CUTOFF, KEY))
        self.assertEqual((1, 1), (len(train), len(holdout)))
        self.assertEqual(1, report["excluded"]["duplicate"])
        self.assertEqual(2, report["excluded"]["cross_cutoff"])
        for row in train + holdout:
            self.assertNotIn("ORD-A", str(row))
            self.assertNotIn("请您查看物流", str(row))
            self.assertTrue(
                score(row, {"messages": example(row), "tokens": 1, "elapsed_ms": 1, "error": None})[
                    "solved"
                ]
            )
        partition(train, holdout)

    def test_cli_bundle_integrity_and_default_partition(self):
        data = self.home / "export.jsonl"
        save(data, self.rows)
        key = self.home / "key"
        key.write_bytes(KEY)
        key.chmod(0o600)
        review = self.home / "review"
        bundle = self.home / "dataset"
        history.main(["import", "--input", str(data), "--output", str(review), "--key-file", str(key)])
        decisions = read(review / "review.jsonl")
        for row in decisions:
            row["decision"] = "approve"
        path = self.home / "approved.jsonl"
        save(path, decisions)
        history.main(
            [
                "build",
                "--review",
                str(path),
                "--output",
                str(bundle),
                "--key-file",
                str(key),
                "--cutoff",
                CUTOFF,
            ]
        )
        self.assertEqual((23, 11), tuple(map(len, partition())))
        result = load_bundle(bundle, KEY)
        self.assertEqual((1, 1), (len(result.train), len(result.holdout)))
        with self.assertRaises(ValueError):
            load_bundle(bundle, b"z" * 32)
        with (bundle / "holdout.jsonl").open("a") as out:
            out.write(" \n")
        with self.assertRaises(ValueError):
            load_bundle(bundle, KEY)

        # 两个实际命令在加载分词器和接触 Ollama 之前拒绝被篡改的数据包。
        import io
        import sys
        from contextlib import redirect_stderr

        for args in (
            ["experiment", "--base", "absent", "--id", "reject"],
            [
                "evaluate",
                "--tokenizer",
                "absent",
                "--base-tag",
                "ddd4j-order:a",
                "--tuned-tag",
                "ddd4j-order:b",
            ],
        ):
            output = self.home / "never-created"
            argv = [
                "run.py",
                *args,
                "--dataset",
                str(bundle),
                "--key-file",
                str(key),
                "--output",
                str(output),
            ]
            with (
                patch.object(sys, "argv", argv),
                redirect_stderr(io.StringIO()),
                patch("run.tags") as tags,
            ):
                with self.assertRaises(SystemExit) as rejected:
                    run.main()
                self.assertEqual(2, rejected.exception.code)
                tags.assert_not_called()
                self.assertFalse(output.exists())

    def test_imported_train_uses_approved_labels_and_real_replay_metrics(self):
        from corpus import Bundle

        train, holdout, report = build(self.reviews(), CUTOFF, KEY)
        bundle = Bundle(
            train, holdout, {"holdout.jsonl": "external-digest", "manifest.json": "release"}, report
        )

        def successful(row):
            return {
                "id": row["id"],
                "question": row["question"],
                "messages": example(row),
                "tokens": 100,
                "elapsed_ms": 55,
                "error": None,
            }

        prediction = successful(train[0])
        prediction["messages"][-1]["content"] += "测试文案"
        samples, counts = clean(train, [prediction], reviewed=True)
        self.assertNotIn("测试文案", str(samples))
        self.assertEqual(1, counts["reviewed"])
        self.assertEqual("reviewed", samples[0]["source"])

        def replay(tag, tokenizer, rows, dest):
            self.assertEqual(holdout, rows)
            return {}, [], [score(row, successful(row)) for row in rows]

        a, b = "ddd4j-order:a", "ddd4j-order:b"
        with (
            patch("run.tags", return_value={a: "one", b: "two"}),
            patch("run.local"),
            patch("run.replay", side_effect=replay),
        ):
            comparison = run.evaluate(None, a, b, self.home, bundle=bundle)
        self.assertEqual("external-digest", comparison["holdout_sha256"])
        self.assertEqual(1, comparison["by_intent"]["order"]["tuned"]["solved"])
        self.assertEqual("release", comparison["dataset_sha256"])

    def test_incomplete_pair_and_mismatched_replay_rejected(self):
        with self.assertRaises(ValueError):
            run.dataset_for(self.home, None)
        self.assertIsNone(run.dataset_for(None, None))
        with self.assertRaises(ValueError):
            run.check_reference(
                {"holdout_sha256": "other", "models": {"base": "a", "tuned": "b"}},
                "current",
                {"base": "a", "tuned": "b"},
            )

    def test_bad_csv_rows_and_duplicate_events(self):
        row = record()
        row["messages"].append(copy.deepcopy(row["messages"][-1]))
        csv_path = self.home / "source.csv"
        as_csv(csv_path, [row])
        self.assertEqual(2, import_rows(csv_path, KEY)[0]["case"]["turns"])
        other = record(customer_id="other")
        as_csv(csv_path, [row, other])
        with self.assertRaises(ValueError):
            import_rows(csv_path, KEY)
        csv_path.write_text("tenant_id,tenant_id\nexample,example\n", encoding="utf-8")
        with self.assertRaises(ValueError):
            import_rows(csv_path, KEY)

    def test_hidden_spam_and_invalid_order_disposition(self):
        row = record()
        row["messages"][-1]["content"] = "%%%%!!!"
        self.assertEqual("D", self.reviews([row])[0]["case"]["grade"])
        row["messages"][-1]["content"] = "我保证明天送到。"
        self.assertEqual("C", self.reviews([row])[0]["case"]["grade"])
        row = record(order_id="")
        self.assertEqual("B", self.reviews([row])[0]["case"]["grade"])

    def test_linkage_is_transitive_and_rewrite_does_not_break_isolation(self):
        rows = [
            record(1, "我的物流什么时候送到", customer_id="customer-x"),
            record(2, "核实这个快递的位置", customer_id="customer-x", waybill="track-x"),
            record(3, "我想知道具体发货政策", "09", waybill="track-x"),
        ]
        with self.assertRaises(ValueError):
            build(self.reviews(rows), CUTOFF, KEY)
        pair = self.reviews([record(), record(6, month="09")])
        pair[0]["label"]["question"] = "查【订单】的配送进度"
        with self.assertRaises(ValueError):
            build(pair, CUTOFF, KEY)

    def test_only_expected_business_fields_reach_replay(self):
        first = self.rows[0]
        first["agent_name"] = "测试联系人"
        first["phone"] = "13900000000"
        first["messages"][0]["content"] += "，测试联系人，13900000000"
        reviews = self.reviews()
        self.assertNotIn("13900000000", str(reviews))
        train, test, report = build(reviews, CUTOFF, KEY)
        for row in train + test:
            self.assertEqual(
                {"id", "question", "answer", "facts", "steps", "intent", "style", "grade"}, set(row)
            )
        self.assertNotIn("测试联系人", str((train, test, report)))
        self.assertNotIn("【隐去】", str((train, test)))

    def test_full_synthetic_export_all_intents_and_signed_review(self):
        import io
        from contextlib import redirect_stdout

        from history_demo import demo

        folder = self.home / "lab"
        with redirect_stdout(io.StringIO()):
            demo(folder)
        secret = history.key_from(folder / "demo.key")
        data = load_bundle(folder / "dataset", secret)
        queued = read(folder / "workbench.jsonl")
        self.assertEqual(3, sum(r["decision"] == "pending" for r in queued))
        self.assertEqual(22, build(queued, CUTOFF, secret)[2]["train"])
        self.assertEqual((24, 11), (len(data.train), len(data.holdout)))
        self.assertEqual(
            {"order", "policy", "logistics", "clarify", "unknown", "presale"},
            {r["intent"] for r in data.train},
        )
        self.assertEqual({"S": 26, "A": 12, "B": 3, "C": 2, "D": 1}, data.report["grades"])
        self.assertEqual({"cross_cutoff": 2, "duplicate": 1, "reject": 6}, data.report["excluded"])
        for f in [
            folder / "ingest/review.jsonl",
            folder / "decisions.jsonl",
            folder / "workbench.jsonl",
            *(folder / "dataset").glob("*"),
        ]:
            for private in (
                "TEST-ORDER-",
                "TEST-TRACK-",
                "buyer-",
                "13800000000",
                "example.invalid",
                "虚拟甲",
            ):
                self.assertNotIn(private, f.read_text())
        with self.assertRaises(FileExistsError):
            demo(folder)

    def test_bad_files_are_rejected_without_echo_or_outputs(self):
        import subprocess
        import sys

        key = self.home / "key"
        key.write_bytes(KEY)
        key.chmod(0o600)
        raw = self.home / "input.jsonl"
        raw.write_text('{"tenant_id":"demo","content":"DONT_ECHO_THIS"\\n')
        target = self.home / "out"
        proc = subprocess.run(
            [
                sys.executable,
                "-B",
                str(Path(history.__file__)),
                "import",
                "--input",
                str(raw),
                "--output",
                str(target),
                "--key-file",
                str(key),
            ],
            capture_output=True,
            text=True,
            check=False,  # 下方断言必须以非零状态拒绝坏数据。
        )
        self.assertNotEqual(0, proc.returncode)
        self.assertNotIn("DONT_ECHO_THIS", proc.stderr + proc.stdout)
        self.assertNotIn("Traceback", proc.stderr)
        self.assertIn("1", proc.stderr)
        self.assertFalse(target.exists())
        with self.assertRaises(ValueError):
            history.external(Path(history.__file__))
        with self.assertRaises(ValueError):
            history.key_from(raw)
