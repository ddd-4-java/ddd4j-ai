"""离线回归只依赖标准库。词元掩码另用本地分词器实测。"""
import copy
import json
import tempfile
from unittest.mock import patch
import unittest
from pathlib import Path

from dataset import partition, example, score, clean, metrics
from runtime import decode, messages_for
from train import supervised
from run import check_tag, compare, deploy


def trace(row):
    messages = example(row)
    return {"id": row["id"], "question": row["question"], "messages": messages,
            "tokens": 35, "elapsed_ms": 120, "error": None}


class DatasetTest(unittest.TestCase):
    def setUp(self):
        self.train, self.test = partition()
        self.case = self.train[0]

    def test_leakage(self):
        for duplicate in (self.case, dict(self.case, id="copy", question="另一种问法"),
                          dict(self.test[0], question=self.case["question"].replace("0001", "0009"))):
            with self.assertRaises(ValueError):
                partition(self.train, [duplicate])

    def test_failed_turns_never_count_as_solved(self):
        good = trace(self.case)
        self.assertTrue(score(self.case, good)["solved"])
        for change in ("argument", "tool", "foreign", "answer", "missing", "error"):
            bad = copy.deepcopy(good)
            if change == "argument":
                bad["messages"][1]["tool_calls"][0]["function"]["arguments"]["id"] = "DDD11111111"
            if change == "tool":
                bad["messages"][1]["tool_calls"][0]["function"]["name"] = "delete"
            if change == "foreign":
                bad["messages"][2]["tool_call_id"] = "different"
            if change == "answer":
                bad["messages"][-1]["content"] += " 退款已经到账，SF-999"
            if change == "missing":
                bad["messages"].pop(2)
            if change == "error":
                bad["error"] = "timeout"
            self.assertFalse(score(self.case, bad)["solved"], change)

    def test_no_order_needs_clarification_not_a_guessed_order(self):
        row = next(c for c in self.train if not c["steps"])
        out = trace(row)
        self.assertTrue(score(row, out)["solved"])
        out["messages"][-1]["content"] = "订单号 DDD20260001，已发货"
        self.assertFalse(score(row, out)["solved"])

    def test_rejected_output_is_not_copied_to_training(self):
        good = trace(self.case)
        bad = trace(self.train[1])
        bad["messages"][-1]["content"] += " 联系 13800000000"
        rows, report = clean(self.train[:2], [good, good, bad])
        self.assertEqual(["verified", "reference"], [r["source"] for r in rows])
        self.assertEqual(1, report["duplicates"])
        self.assertNotIn("13800000000", json.dumps(rows))
        with self.assertRaises(ValueError):
            clean(self.train[:1], [trace(self.test[0])])

    def test_tool_order_and_prior_assistant_text_are_checked(self):
        good = trace(self.case)
        good["messages"][3:7] = good["messages"][5:7] + good["messages"][3:5]
        self.assertTrue(score(self.case, good)["solved"])
        mixed = copy.deepcopy(good)
        mixed["messages"][1]["content"] = "联系 user@example.com"
        rows, _ = clean([self.case], [mixed])
        self.assertEqual("reference", rows[0]["source"])
        mixed = copy.deepcopy(good)
        mixed["messages"].insert(3, {"role": "user", "content": "其他会话"})
        self.assertFalse(score(self.case, mixed)["solved"])

    def test_holdout_and_train_identifiers_in_answers_must_be_separate(self):
        # 不允许把留出集订单号拼接到一条完整但无关的参考答复中。
        with self.assertRaises(ValueError):
            partition([dict(self.case, answer=self.case["answer"] + " DDD20260009")], self.test)
        for field in ("question", "answer"):
            with self.assertRaises(ValueError):
                partition([dict(self.case, **{field: "  "})], self.test)
        with self.assertRaises(ValueError):
            partition([dict(self.case, facts=[])], self.test)

    def test_ledger_and_ids(self):
        for case in self.train + self.test:
            self.assertTrue(score(case, trace(case))["solved"])
        bad = trace(self.case)
        bad["messages"][2]["content"] = '"已退款"'
        self.assertFalse(score(self.case, bad)["solved"])
        with self.assertRaises(ValueError):
            clean(self.train, [])

    def test_metrics_include_failures_and_missing_usage(self):
        ok, error = trace(self.case), trace(self.train[1])
        error.update(error="timeout", tokens=None, elapsed_ms=999)
        results = [score(c, t) for c,t in zip(self.train, (ok, error))]
        summary = metrics(results)
        self.assertEqual(0.5, summary["completion"])
        self.assertEqual(999, summary["p95_ms"])
        self.assertEqual(1, summary["missing_usage"])
        with self.assertRaises(ValueError):
            compare(results, results[:-1])


class ProtocolTest(unittest.TestCase):
    def test_tool_calls_are_parsed_not_guessed(self):
        text = '<tool_call>\n{"name":"query_order","arguments":{"id":"DDD20260001"}}\n</tool_call>'
        self.assertEqual("query_order", decode(text)["tool_calls"][0]["function"]["name"])
        for invalid in (text[:-1], text.replace("query_order","shell"), text.replace('"id"', '"file"'),
                        "<think>private", text + text):
            with self.assertRaises(ValueError):
                decode(invalid)
        self.assertEqual("答复", decode("<think>private</think>答复")["content"])

    def test_protocol_rejects_extra_parameters_and_unmarked_reasoning(self):
        for text in ('<tool_call>{"name":"query_order","arguments":{"id":"x"},"extra":true}</tool_call>',
                     '遗漏结束标签</think>答复', '<tool_call>broken</tool_call>'):
            with self.assertRaises(ValueError):
                decode(text)

    def test_history_and_usage_do_not_go_into_labels(self):
        class Tokenizer:
            def apply_chat_template(self, messages, **kw):
                return "system user tool assistant " + ("answer!" if messages[-1]["role"] == "assistant" else "")

            def encode(self, text, **kw):
                return list(text.encode())

        inp, labels = supervised(Tokenizer(), [], [{"role":"user"}, {"role":"assistant","content":"abc"}])
        self.assertEqual(len(inp), len(labels))
        self.assertEqual([-100] * len("system user tool assistant "), labels[:-7])
        self.assertEqual(b"answer!", bytes(labels[-7:]))

    def test_arguments_normalized_and_server_metadata_discarded(self):
        raw = [{"role":"assistant", "name":"unused", "tool_calls":[
            {"id":"c1", "function":{"name":"query_order", "arguments":json.dumps({"id":"DEMO"})}}]}]
        normalized = messages_for(raw)[0]
        self.assertNotIn("name", normalized)
        self.assertEqual({"id":"DEMO"}, normalized["tool_calls"][0]["function"]["arguments"])

    def test_existing_model_not_replaced(self):
        with tempfile.TemporaryDirectory() as folder, patch("run.tags", return_value={"ddd4j-order:keep":"hash"}):
            with self.assertRaises(FileExistsError):
                deploy(Path(folder), "ddd4j-order:keep")

    def test_no_replay_of_same_model_under_different_tags(self):
        from run import evaluate
        a, b = "ddd4j-order:a", "ddd4j-order:b"
        with patch("run.tags", return_value={a: "same", b: "same"}):
            with self.assertRaises(ValueError):
                evaluate(None, a, b, None)

    def test_local_tag_guard(self):
        check_tag("ddd4j-order:example")
        for bad in ("", "other:tag", "../test", "ddd4j-order:cloud", "ddd4j-order:foo-cloud"):
            with self.assertRaises(ValueError):
                check_tag(bad)
