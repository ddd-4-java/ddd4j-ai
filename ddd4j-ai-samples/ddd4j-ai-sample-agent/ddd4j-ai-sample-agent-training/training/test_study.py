"""多种子对照、独立订单评测和格式压缩的隔离测试。"""

import copy
import json
import unittest
from collections import Counter

from dataset import IDENTIFIER, score
from test_pipeline import trace


class StudyTest(unittest.TestCase):
    def setUp(self):
        from study_data import ledgers

        context = ledgers()
        context.__enter__()
        self.addCleanup(context.__exit__, None, None, None)

    def test_independent_cases_bind_identifiers_and_reject_cross_split(self):
        from study_data import build_rows, disjoint

        train = build_rows("practice")
        held = build_rows("evaluation")
        self.assertEqual(20, len(train))
        self.assertEqual(
            Counter(order=10, logistics=10, presale=10, multi_order=5, multi_logistics=5),
            Counter(r["intent"] for r in held),
        )
        disjoint(train, held)
        ids = [v for row in held for v in IDENTIFIER.findall(row["question"])]
        self.assertEqual(len(ids), len(set(ids)))
        self.assertEqual(50, len(ids))
        for row in train + held:
            self.assertTrue(score(row, trace(row))["solved"])
        order = next(r for r in held if r["intent"] == "order")
        linked = next(r for r in held if r["intent"] == "logistics")
        with self.assertRaises(ValueError):
            disjoint([order], [dict(linked, question=order["steps"][1][1] + "的进度")])
        with self.assertRaises(ValueError):
            disjoint(train, [dict(train[0], id="clone")])

    def test_paired_answers_reject_reversed_entities_missing_steps_and_wrong_results(self):
        from study_data import build_rows

        for row in build_rows("evaluation"):
            if not row["intent"].startswith("multi_"):
                continue
            self.assertEqual(2, len(row["steps"]))
            first, last = row["bindings"]
            for key in (0, 1):
                run = trace(row)
                answer = row["answer"].replace(first[key], "@").replace(last[key], first[key])
                run["messages"][-1]["content"] = answer.replace("@", last[key])
                self.assertFalse(score(row, run)["solved"])
            for mode in ("missing", "return", "wrong"):
                run = trace(row)
                if mode == "missing":
                    del run["messages"][3:5]
                if mode == "return":
                    run["messages"][4]["content"] = run["messages"][2]["content"]
                if mode == "wrong":
                    run["messages"][3]["tool_calls"] = copy.deepcopy(run["messages"][1]["tool_calls"])
                self.assertFalse(score(row, run)["solved"])

    def test_presale_requires_correct_window_and_start_condition(self):
        from study_data import build_rows

        presales = [r for r in build_rows("evaluation") if r["intent"] == "presale"]
        self.assertGreaterEqual(len({r["steps"][1][1] for r in presales}), 3)
        for row in presales:
            for answer in (
                "预售未发货。",
                row["answer"].replace("到货", "付款"),
                row["answer"] + "已发货。",
            ):
                run = trace(row)
                run["messages"][-1]["content"] = answer
                self.assertFalse(score(row, run)["solved"])

    def test_compact_only_changes_structural_whitespace(self):
        from runtime import compact_tools

        tools = [{"function": {"name": "lookup", "description": "a : b, c", "required": ["订单 号"]}}]
        block = json.dumps(tools[0], ensure_ascii=False)
        message = "system\n<tools>\n" + block + "\n</tools>\nuser\n<tools>\n" + block + "\n</tools>"
        result = compact_tools(message, tools)
        self.assertLess(len(result), len(message))
        self.assertEqual(message.split("\nuser")[1], result.split("\nuser")[1])
        self.assertEqual(tools[0], json.loads(result.splitlines()[2]))
        with self.assertRaises(ValueError):
            compact_tools(message, [{"unexpected": True}])

    def test_seed_and_cost_are_not_estimated(self):
        from study import parse_seeds, usage

        self.assertEqual([42, 137, 2026], parse_seeds("42,137,2026"))
        for invalid in ("42", "42,42", "-3,137", "43,4294967296", "1,2,"):
            with self.assertRaises(ValueError):
                parse_seeds(invalid)
        item = {"tokens": 17, "rounds": 2, "usage": [[6, 1], [7, 3]]}
        self.assertEqual(13, usage([item])["prompt"])
        self.assertEqual(4, usage([item])["generation"])
        self.assertIsNone(usage([item, dict(item, tokens=None)])["total"])
        with self.assertRaises(ValueError):
            usage([dict(item, tokens=19)])

    def test_only_equal_quality_and_complete_usage_may_claim_savings(self):
        from study_report import paired

        def group(tokens, verdicts, extra_round=False):
            return [
                {
                    "id": str(i),
                    "solved": ok,
                    "selection": ok,
                    "arguments": ok,
                    "required": True,
                    "error": None,
                    "diagnostic": {"reason": "pass" if ok else "facts"},
                    "tokens": tokens,
                    "rounds": 1 + int(extra_round),
                    "usage": [[tokens, 0]] if tokens is not None else [],
                }
                for i, ok in enumerate(verdicts)
            ]

        full = group(20, [True, False, True])
        cheaper = group(15, [True, False, True])
        pair = paired(full, cheaper)
        self.assertEqual(
            (2, 10, 25.0), (pair["common_solved"], pair["matched_saved"], pair["matched_percent"])
        )
        self.assertTrue(pair["non_regression"])
        # 同样的通过数可能掩盖不同的退步和改善。
        change = paired(full, group(13, [False, True, True]))
        self.assertFalse(change["non_regression"])
        self.assertEqual([1], change["regressed"])
        self.assertEqual([2], change["improved"])
        missing = paired(full, group(None, [True, False, True]))
        self.assertFalse(missing["non_regression"])
        self.assertIsNone(missing["all_saved"])
        with self.assertRaises(ValueError):
            paired(full, cheaper[::-1])

    def test_reject_tampered_plan_and_fake_usage(self):
        import tempfile
        from pathlib import Path

        from study import seal, usage, verify

        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "spec.json"
            key = b"s" * 32
            seal(path, key, {"epochs": 2})
            self.assertEqual(verify(path, key), {"epochs": 2})
            path.write_text(path.read_text().replace('"epochs": 2', '"epochs": 3'))
            with self.assertRaises(ValueError):
                verify(path, key)
        for data in ([[False, 2]], [[3, -1]], [[1, 1], [0, 0]]):
            with self.assertRaises(ValueError):
                usage([{"usage": data, "rounds": 1, "tokens": 2}])

    def test_display_refuses_to_turn_failures_into_zero_cost(self):
        from study_report import markdown, paired, stability, summarize

        ok = {
            "id": "a",
            "intent": "multi_order",
            "required": True,
            "solved": True,
            "selection": True,
            "arguments": True,
            "error": None,
            "rounds": 1,
            "tokens": 22,
            "usage": [[20, 2]],
            "elapsed_ms": 100,
            "diagnostic": {"reason": "pass"},
        }
        failed = dict(
            ok, solved=False, tokens=None, error="protocol", diagnostic={"reason": "protocol"}, usage=[]
        )
        group = {"standard": summarize([ok]), "compact": summarize([failed])}
        data = {
            "n": 1,
            "scores": {"42": group},
            "format_pairs": {"42": paired([ok], [failed])},
            "stability": {"standard": stability([[ok], [ok]]), "compact": stability([[failed], [ok]])},
            "vs_previous": {"42": paired([ok], [ok])},
        }
        view = markdown({"suites": {"independent": data}, "compact_accepted": False})
        self.assertIn("用量不完整", view)
        self.assertIn("保留标准格式", view)
        self.assertIn("protocol", view)
        self.assertNotIn("0.0%", view)
        self.assertEqual([1], data["stability"]["compact"]["unstable"])

    def test_signed_runs_require_both_model_and_question_sequence(self):
        import tempfile
        from pathlib import Path

        from dataset import save
        from run import OPTIONS, digest
        from study import seal
        from study_data import build_rows
        from study_report import verified_rows

        key = b"d" * 32
        tag = "ddd4j-order:test"
        cases = build_rows("evaluation")[:2]
        plan = {"suites": {"independent": 2}, "sources": {}}
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "plan.json").write_text("{}")
            save(root / "independent.jsonl", cases)
            for name, items, forged in (
                ("42", cases, False),
                ("137", list(reversed(cases)), True),
            ):
                out = root / "measurements" / name / "standard"
                out.mkdir(parents=True)
                path = out / "independent.jsonl"
                save(path, [dict(trace(c), model=tag, rounds=1, usage=[[30, 5]]) for c in items])
                seal(
                    out / "run.json",
                    key,
                    {
                        "tag": tag,
                        "model": "abc",
                        "format": "standard",
                        "sources": {},
                        "plan": digest(root / "plan.json"),
                        "options": OPTIONS,
                        "files": {path.name: digest(path)},
                    },
                )

                def check(digest_value, label=name):
                    return verified_rows(root, key, plan, label, "standard", tag, digest_value)

                if not forged:
                    self.assertTrue(check("abc")["independent"][0]["solved"])
                else:
                    with self.assertRaises(ValueError):
                        check("abc")
                with self.assertRaises(ValueError):
                    check("def")
                path.write_text(path.read_text() + "\n")
                with self.assertRaises(ValueError):
                    check("abc")

    def test_serve_format_is_explicit(self):
        import sys
        from unittest.mock import MagicMock, patch

        import run

        tag = "ddd4j-order:example"
        for flags, expected in (([], False), (["--compact-tools"], True)):
            args = ["run.py", "serve", "--model", tag, "--tokenizer", ".", *flags]
            with (
                patch.dict(sys.modules, {"transformers": MagicMock()}),
                patch.object(sys, "argv", args),
                patch.object(run, "tags", return_value={tag: "hash"}),
                patch.object(run, "gateway") as gateway,
                patch.object(run.threading, "Event"),
                patch("builtins.print"),
            ):
                run.main()
                self.assertIs(gateway.call_args.kwargs["compact"], expected)

    def test_measured_failed_rounds_are_not_free_or_eligible_for_the_gate(self):
        from study import usage

        traces = [
            {"rounds": 2, "usage": [[430, 20], [510, 43]], "tokens": 1003},
            {"rounds": 1, "usage": [[471, 17]], "tokens": None, "error": "protocol"},
        ]
        costs = usage(traces)
        self.assertEqual(1491, costs["observed"])
        self.assertEqual(3, costs["metered_rounds"])
        self.assertEqual(1, costs["missing"])
        self.assertIsNone(costs["total"])
        traces[-1]["usage"] = [[471, None]]
        self.assertEqual(1003, usage(traces)["observed"])
        traces[-1]["usage"] = [[471, -4]]
        with self.assertRaises(ValueError):
            usage(traces)

    def test_binding_is_per_item_even_if_all_expected_tokens_are_present(self):
        from study_data import build_rows

        paired = next(r for r in build_rows("evaluation") if r["intent"] == "multi_order")
        run = trace(paired)
        run["messages"][-1]["content"] = paired["answer"].replace("已发货", "未发货", 1)
        self.assertFalse(score(paired, run)["solved"])

    def test_compact_gate_rejects_regressions_and_incomplete_pairs(self):
        from study_report import require_compact

        with self.assertRaises(SystemExit) as rejected:
            require_compact({"compact_accepted": False})
        self.assertNotEqual(0, rejected.exception.code)
        require_compact({"compact_accepted": True})
