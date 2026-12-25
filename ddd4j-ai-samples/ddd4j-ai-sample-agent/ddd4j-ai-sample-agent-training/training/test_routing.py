"""订单工具选择回归。错误样例用独立的合成编号，不取历史留出题。"""

import copy
import unittest
from collections import Counter
from unittest.mock import patch

from dataset import LEDGER, score
from test_pipeline import trace


def sample(intent, question, steps):
    return {
        "id": "local-" + intent,
        "intent": intent,
        "question": question,
        "steps": steps,
        "facts": ["订单号"],
        "answer": "请提供订单号。",
    }


def predicted(row, name, args):
    run = trace(row)
    run["messages"][1]["tool_calls"][0]["function"] = {"name": name, "arguments": args}
    return run


class RoutingTest(unittest.TestCase):
    def test_waybill_sent_as_order_and_order_prefix_sent_as_warehouse(self):
        def diagnose(row, run):
            return score(row, run)["diagnostic"]

        for digits in ("501", "8725", "76318"):
            code = "SF-" + digits
            with patch.dict(LEDGER, {"logistics." + code: "运输中"}):
                row = sample("logistics", "帮我看看" + code, [["query_logistics", code]])
                run = predicted(row, "query_order", {"id": code})
                self.assertFalse(score(row, run)["solved"])
                self.assertEqual("waybill_as_order", diagnose(row, run)["reason"])
            row = sample("order", "这笔 DDD" + digits + " 帮忙核查", [["query_order", "DDD" + digits]])
            run = predicted(row, "search_shipping_policy", {"warehouse": "DDD"})
            self.assertFalse(score(row, run)["solved"])
            result = diagnose(row, run)
            self.assertEqual("identifier_as_warehouse", result["reason"])
            self.assertEqual(1, result["step"])
            self.assertNotIn(digits, str(result))
            self.assertNotIn("DDD", str(result))

    def test_failure_attribution_is_independent_of_the_gate_and_does_not_leak(self):
        from routing import demonstrations
        from run import compare

        row = next(x for x in demonstrations() if x["intent"] == "order")
        good = trace(row)
        good["messages"][3:7] = good["messages"][5:7] + good["messages"][3:5]
        success = score(row, good)
        self.assertTrue(success["solved"])
        self.assertEqual("pass", success["diagnostic"]["reason"])
        cases = {}
        for name in (
            "tool_order",
            "missing_call",
            "extra_call",
            "wrong_argument",
            "tool_result",
            "facts",
            "runtime",
            "transcript",
        ):
            cases[name] = trace(row)
        calls = cases["tool_order"]["messages"]
        calls[1:5] = calls[3:5] + calls[1:3]
        del cases["missing_call"]["messages"][5:7]
        cases["extra_call"]["messages"][-1:-1] = copy.deepcopy(good["messages"][1:3])
        cases["wrong_argument"]["messages"][3]["tool_calls"][0]["function"]["arguments"]["number"] = (
            "private"
        )
        cases["tool_result"]["messages"][4]["content"] = "private"
        cases["facts"]["messages"][-1]["content"] = "private"
        cases["runtime"]["error"] = "private"
        cases["transcript"]["messages"].insert(3, {"role": "user", "content": "private"})
        for reason, run in cases.items():
            scored = score(row, run)
            self.assertFalse(scored["solved"])
            self.assertEqual(reason, scored["diagnostic"]["reason"])
            self.assertNotIn("private", str(scored["diagnostic"]))
            report = compare([success], [scored])
            self.assertEqual({reason: 1}, report["diagnostics"]["tuned"])
            self.assertNotIn("diagnostic", report["details"][0]["base"])
        self.assertEqual(2, score(row, cases["wrong_argument"])["diagnostic"]["step"])

    def test_supervision_distinguishes_fixed_demonstrations_from_human_reviews(self):
        from dataset import clean
        from routing import demonstrations

        rows = demonstrations()[:3]
        runs = [trace(row) for row in rows]
        runs[1]["messages"][-1]["content"] = "untrusted text"
        samples, stats = clean(rows, runs, reviewed=True, synthetic={r["id"] for r in rows[1:]})
        self.assertEqual(["reviewed", "synthetic", "synthetic"], [s["source"] for s in samples])
        self.assertNotIn("untrusted", str(samples))
        self.assertEqual((1, 2), (stats["reviewed"], stats["synthetic"]))
        with self.assertRaises(ValueError):
            clean(rows, runs, reviewed=True, synthetic={"other"})

    def test_training_additions_are_grounded_and_distinguish_inputs(self):
        from routing import demonstrations

        additions = demonstrations()
        self.assertEqual(additions, demonstrations())
        self.assertGreaterEqual(len(additions), 30)
        self.assertEqual(
            {r["intent"] for r in additions},
            {"clarify", "order", "logistics", "policy", "presale", "unknown"},
        )
        for row in additions:
            self.assertTrue(score(row, trace(row))["solved"])
        for intent, path in (("order", "query_order"), ("logistics", "query_logistics")):
            subset = [r for r in additions if r["intent"] == intent]
            self.assertTrue(all(r["steps"][0][0] == path for r in subset))
            positions = set()
            for row in subset:
                q, ref = row["question"], row["steps"][0][1]
                positions.add("first" if q.startswith(ref) else "last" if q.endswith(ref) else "middle")
            self.assertEqual({"first", "last", "middle"}, positions)
            counts = Counter(r["steps"][0][1] for r in subset)
            self.assertGreaterEqual(len(counts), 4)
            self.assertLessEqual(max(counts.values()) - min(counts.values()), 1)

    def test_independent_checks_and_training_are_separated_before_model_load(self):
        from routing import check_split, demonstrations, probes

        additions = demonstrations()
        tests = probes()
        check_split(additions, tests)
        self.assertGreaterEqual(len(tests), 10)
        for row in tests:
            self.assertTrue(score(row, trace(row))["solved"])
        other = next(x for x in additions if x["intent"] == "order")
        for case in (
            dict(other, id="changed", question="物流和时限"),
            dict(tests[0], question="请帮忙确认一下物流单号的到货时间"),
        ):
            changed = copy.deepcopy(additions)
            if case["id"] == tests[0]["id"]:
                changed[0]["question"] = "请帮忙确认一下物流单号的到货时间啊"
            with self.assertRaises(ValueError):
                check_split(changed, [case])

    def test_empty_recipe_and_overlapping_probe_never_fall_back(self):
        from corpus import Bundle
        from routing import demonstrations, materialize, prepare, probes

        with self.assertRaises(ValueError):
            materialize([], False)
        with self.assertRaises(ValueError):
            prepare(None)
        # 模拟新批次已占用补充诊断的订单。拒绝该次诊断，绝不动态抽掉冲突题。
        checks = probes()
        sample = next(row for row in checks if row["intent"] == "order")
        later = next(row for row in checks if row["intent"] == "unknown")
        with self.assertRaises(ValueError):
            prepare(Bundle([sample], [later], {}, {}), True)
        with self.assertRaises(ValueError):
            prepare(Bundle([demonstrations()[0]], checks, {}, {}))

    def test_demo_can_reserve_probe_slots_without_changing_frozen_cases(self):
        import io
        import tempfile
        from contextlib import redirect_stdout
        from pathlib import Path

        from corpus import load_bundle
        from history_demo import demo
        from routing import prepare

        key = b"t" * 32
        with (
            tempfile.TemporaryDirectory() as home,
            patch("history_demo.secrets.token_bytes", return_value=key),
            redirect_stdout(io.StringIO()),
        ):
            root = Path(home)
            demo(root / "original")
            original = load_bundle(root / "original/dataset", key)
            with self.assertRaisesRegex(ValueError, "overlap"):
                prepare(original, True)
            demo(root / "reserved", reserve_probes=True)
            reserved = load_bundle(root / "reserved/dataset", key)
            self.assertEqual(original.holdout, reserved.holdout)
            self.assertEqual([r["id"] for r in original.train], [r["id"] for r in reserved.train])
            self.assertEqual(12, len(prepare(reserved, True)))

    def test_changed_supervision_and_frozen_run_compatibility(self):
        from compare_runs import changes, compatible
        from routing import demonstrations

        original = [{"id": r["id"], "messages": trace(r)["messages"]} for r in demonstrations()[:3]]
        after = copy.deepcopy(original)
        after[0]["messages"][-1]["content"] = "修改措辞"
        after[1]["messages"][1]["tool_calls"][0]["function"]["name"] = "unexpected"
        after.append({"id": "other", "messages": []})
        result = changes(original, after)
        self.assertEqual(
            (1, 1, 1, 0), (result["added"], result["answers"], result["paths"], result["questions"])
        )
        self.assertNotIn("修改措辞", str(result))
        context = {"holdout": "h", "base": "b", "contract": "c", "options": "o"}
        compatible(context, context)
        for key in context:
            with self.assertRaises(ValueError):
                compatible(context, {**context, key: "different"})

    def test_supplemental_suite_has_own_digest_and_reference_boundary(self):
        import tempfile
        from pathlib import Path

        import run
        from corpus import Bundle
        from routing import demonstrations, probes

        with tempfile.TemporaryDirectory() as home:
            root = Path(home)
            tests = probes()

            def replay(tag, tokenizer, items, dest):
                self.assertEqual(tests, items)
                return {}, [], [score(r, trace(r)) for r in items]

            a, b = "ddd4j-order:first", "ddd4j-order:second"
            data = Bundle([], demonstrations(), {"holdout.jsonl": "old", "manifest.json": "source"}, {})
            with (
                patch("run.tags", return_value={a: "x", b: "y"}),
                patch("run.local") as local,
                patch("run.replay", side_effect=replay),
            ):
                report = run.evaluate(None, a, b, root, bundle=data, probes=tests)
                self.assertEqual("tool-probes", report["suite"])
                self.assertEqual(run.digest(root / "tool-probes.jsonl"), report["holdout_sha256"])
                self.assertNotEqual("old", report["holdout_sha256"])
                local.reset_mock()
                with self.assertRaises(ValueError):
                    run.evaluate(None, a, b, root, bundle=data, reference=report)
                for field in ("suite", "options"):
                    dest = root / field
                    dest.mkdir()
                    with self.assertRaises(ValueError):
                        run.evaluate(
                            None,
                            a,
                            b,
                            dest,
                            bundle=data,
                            reference={**report, field: "changed"},
                            probes=tests,
                        )
                local.assert_not_called()

    def test_untrusted_input_and_forged_route_definition_fail_closed(self):
        from routing import materialize

        for bad in (
            {"intent": "order", "question": "查询【运单】"},
            {"intent": "logistics", "question": "查询【运单】", "steps": []},
            {"intent": "order", "question": "13800000000 查一下【订单】"},
            {"intent": "unknown", "question": "查查【订单】【订单】"},
        ):
            with self.assertRaises(ValueError):
                materialize([bad], False)
