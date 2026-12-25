"""离线质检批次。源证据只读，草稿与封存版本使用独立的签名域。"""

import fcntl
import hmac
import json
from collections import Counter
from contextlib import contextmanager
from datetime import datetime, timezone
from pathlib import Path
from tempfile import TemporaryDirectory

from conversations import documents, instant, mac, suggestion, unique_keys
from corpus import (
    CLOSINGS,
    OPENINGS,
    STRUCTURES,
    approved,
    build,
    load_bundle,
    render_case,
    signed,
)
from history import external, store, write_bundle

CAUSES = {
    "intent": "意图误判",
    "missing": "信息遗漏",
    "facts": "事实错误",
    "tool": "工具错误",
    "promise": "过度承诺",
    "tone": "表达不佳",
    "privacy": "隐私风险",
    "quality": "质量不达标",
    "duplicate": "重复样本",
}


class Conflict(ValueError):
    """另一个标签页已更新同一批次。"""


def timestamp():
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def envelope(key, domain, body):
    return {"data": body, "mac": mac(key, domain, body)}


def verified(path, key, domain):
    if path.is_symlink():
        raise ValueError("symbolic link")
    data = json.loads(path.read_bytes(), object_pairs_hook=unique_keys)
    if not hmac.compare_digest(data["mac"], mac(key, domain, data["data"])):
        raise ValueError("changed workspace")
    return data["data"]


def validate(rows, key):
    seen, tenants = set(), set()
    for item in rows:
        if set(item) != {"case", "signature", "decision", "label"}:
            raise ValueError("unexpected review fields")
        case = item["case"]
        if not signed(case, key, item["signature"]) or case["id"] in seen:
            raise ValueError("invalid evidence")
        seen.add(case["id"])
        tenants.add(case["links"]["tenant_id"])
        if item["decision"] not in {"approve", "reject", "pending"}:
            raise ValueError("invalid decision")
        # 非通过项的原始建议可能为空或不在业务范围内，仍可拒绝。
        if item["decision"] == "approve" and case["grade"] not in ("S", "A"):
            raise ValueError("grade")
        if item["decision"] == "approve" or item["label"] != suggestion(case["messages"]):
            approved(item["label"], case)
    if len(tenants) != 1:
        raise ValueError("requires one nonempty tenant")


class Studio:
    @classmethod
    def create(cls, home, review, key, cutoff):
        dest = external(home)
        rows = [r for _, r in documents(external(review))]
        validate(rows, key)
        batch = {"rows": rows, "cutoff": instant(cutoff)}
        dest.parent.mkdir(parents=True, exist_ok=True)
        if dest.exists() or home.is_symlink():
            raise FileExistsError()
        with TemporaryDirectory(dir=dest.parent) as tmp:
            stage = Path(tmp) / "batch"
            stage.mkdir(mode=0o700)
            (stage / "versions").mkdir()
            (stage / "reports").mkdir()
            source = envelope(key, "batch", batch)
            store(stage / "source.json", source)
            labels = [{"decision": r["decision"], "label": r["label"], "causes": []} for r in rows]
            store(
                stage / "draft.json",
                envelope(key, "draft:" + source["mac"], {"seq": 0, "labels": labels}),
            )
            stage.rename(dest)
        return cls(dest, key)

    def __init__(self, home, key):
        self.home = external(home)
        self.key = key
        if home.is_symlink() or self.home.stat().st_mode & 0o077:
            raise ValueError("workspace must be private")
        self.source = verified(self.home / "source.json", key, "batch")
        self.batch = mac(key, "batch", self.source)
        self.rows = self.source["rows"]
        self.cutoff = self.source["cutoff"]

    def _case(self, no):
        if type(no) is not int or not 1 <= no <= len(self.rows):
            raise ValueError("invalid sample")
        return self.rows[no - 1]["case"]

    @contextmanager
    def _snapshot(self, expected=None):
        # 锁定不会被原子替换的源文件。多进程、重启和多标签页使用同一版本检查。
        with (self.home / "source.json").open("rb") as stream:
            fcntl.flock(stream, fcntl.LOCK_EX)
            if verified(self.home / "source.json", self.key, "batch") != self.source:
                raise ValueError("source changed")
            for folder in ("versions", "reports"):
                path = self.home / folder
                if path.is_symlink() or not path.is_dir():
                    raise ValueError("invalid workspace directory")
            draft = verified(self.home / "draft.json", self.key, "draft:" + self.batch)
            versions = []
            for path in sorted((self.home / "versions").iterdir()):
                if path.name == ".DS_Store":
                    continue
                name = f"v{len(versions) + 1:04d}"
                if (
                    path.name != name
                    or path.is_symlink()
                    or any(
                        (path / f).is_symlink()
                        for f in ("train.jsonl", "holdout.jsonl", "manifest.json")
                    )
                ):
                    raise ValueError("invalid sequence")
                info = verified(path / "review.json", self.key, self.batch + ":" + name)
                bundle = load_bundle(path, self.key)
                if info["hashes"] != bundle.hashes:
                    raise ValueError("version mismatch")
                versions.append(info)
            revision = f"{draft['seq']}.{len(versions)}"
            if expected is not None and revision != expected:
                raise Conflict()
            yield draft, versions, revision

    def state(self):
        with self._snapshot() as (draft, versions, revision):
            rows = []
            for no, edit in enumerate(draft["labels"], 1):
                case = self._case(no)
                late = case["end"] >= self.cutoff
                rows.append(
                    dict(
                        no=no,
                        date=case["start"][:10],
                        grade=case["grade"],
                        reasons=case["reasons"],
                        messages=case["messages"],
                        locked=bool(versions) and late,
                        late=late,
                        suggested=suggestion(case["messages"])["intent"],
                        **edit,
                    )
                )
            previous = versions[-1]["labels"] if versions else []
            dirty = sum(a != b for a, b in zip(draft["labels"], previous))
            cards = []
            for i, info in enumerate(versions):
                card = {k: v for k, v in info.items() if k != "labels"}
                card["diff"] = [
                    {"no": n, "before": versions[i - 1]["labels"][n - 1], "after": info["labels"][n - 1]}
                    for n in info["changed"]
                ]
                cards.append(card)
            reports = []
            for path in sorted((self.home / "reports").glob("*.json")):
                report = verified(path, self.key, self.batch + ":" + path.stem)
                if not any(
                    v["name"] == report["version"] and v["hashes"]["manifest.json"] == report["dataset"]
                    for v in versions
                ):
                    raise ValueError("report mismatch")
                reports.append(report)
            return {
                "revision": revision,
                "rows": rows,
                "cutoff": self.cutoff,
                "versions": cards,
                "dirty": dirty,
                "reports": sorted(reports, key=lambda r: r["time"]),
                "causes": CAUSES,
                "openings": OPENINGS,
                "closings": CLOSINGS,
                "structures": STRUCTURES,
            }

    def preview(self, no, label):
        case = self._case(no)
        if case["grade"] not in ("S", "A"):
            raise ValueError("grade")
        split = "holdout" if case["end"] >= self.cutoff else "train"
        row = render_case(case, label, split)
        return {"answer": row["answer"], "tools": [step[0] for step in row["steps"]]}

    def save(self, revision, no, decision, label, causes):
        case = self._case(no)
        if decision not in ("approve", "reject", "pending") or not isinstance(revision, str):
            raise ValueError("invalid decision")
        if (
            not isinstance(causes, list)
            or not all(isinstance(c, str) and c in CAUSES for c in causes)
            or len(set(causes)) != len(causes)
            or (decision == "reject" and not causes)
        ):
            raise ValueError("invalid causes")
        if decision == "approve" or label != suggestion(case["messages"]):
            self.preview(no, label)
        with self._snapshot(revision) as (draft, versions, _):
            old = draft["labels"][no - 1]
            if (
                versions
                and case["end"] >= self.cutoff
                and (decision != old["decision"] or label != old["label"])
            ):
                raise ValueError("frozen evaluation")
            draft["labels"][no - 1] = {"decision": decision, "label": label, "causes": sorted(causes)}
            draft["seq"] += 1
            with TemporaryDirectory(dir=self.home) as tmp:
                path = Path(tmp) / "draft.json"
                store(path, envelope(self.key, "draft:" + self.batch, draft))
                path.replace(self.home / "draft.json")

    def _items(self, labels):
        return [
            dict(row, label=edit["label"], decision=edit["decision"])
            for row, edit in zip(self.rows, labels)
        ]

    def plan(self, revision):
        if not revision:
            raise ValueError("missing revision")
        with self._snapshot(revision) as (draft, versions, _):
            _, holdout, report = build(self._items(draft["labels"]), self.cutoff, self.key)
            if versions and holdout != load_bundle(self.home / "versions/v0001", self.key).holdout:
                raise ValueError("holdout changed")
            return report

    def publish(self, revision):
        if not revision:
            raise ValueError("missing revision")
        with self._snapshot(revision) as (draft, versions, _):
            name = f"v{len(versions) + 1:04d}"
            previous = versions[-1]["labels"] if versions else []
            labels = draft["labels"]
            changed = [i for i, (a, b) in enumerate(zip(previous, labels), 1) if a != b]
            if versions and not changed:
                raise ValueError("no changes")
            items = self._items(labels)
            with TemporaryDirectory(dir=self.home) as tmp:
                path = Path(tmp) / name
                report = write_bundle(path, items, self.cutoff, self.key)
                hashes = load_bundle(path, self.key).hashes
                if versions and hashes["holdout.jsonl"] != versions[0]["hashes"]["holdout.jsonl"]:
                    raise ValueError("holdout changed")
                causes = Counter(c for edit in labels for c in edit["causes"])
                info = {
                    "name": name,
                    "time": timestamp(),
                    "report": report,
                    "hashes": hashes,
                    "labels": labels,
                    "changed": changed,
                    "causes": dict(causes),
                }
                store(path / "review.json", envelope(self.key, self.batch + ":" + name, info))
                path.rename(self.home / "versions" / name)
            return name
