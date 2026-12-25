"""本机订单客服数据处理。导入、人工复核、封存分开运行。"""

import argparse
import json
import os
import stat
from collections import Counter
from pathlib import Path

from conversations import InvalidRecord, documents, import_rows
from corpus import build, seal
from dataset import ROOT, save


def external(path):
    resolved = path.resolve()
    if resolved.is_relative_to(ROOT.parents[3]):
        raise ValueError("use a location outside the repository")
    return resolved


def key_from(path):
    if path is None or path.is_symlink() or not external(path).is_file():
        raise ValueError("private key file required")
    if os.name == "posix" and stat.S_IMODE(path.stat().st_mode) & 0o077:
        raise ValueError("private key file must be owner-only")
    key = path.read_bytes()
    if len(key) != 32:
        raise ValueError("expected a 32-byte random binary key")
    return key


def store(path, value):
    with path.open("x", encoding="utf-8") as out:
        json.dump(value, out, ensure_ascii=False, indent=2, sort_keys=True)
        out.write("\n")


def write_bundle(dest, items, cutoff, key):
    train, holdout, report = build(items, cutoff, key)
    dest.mkdir(mode=0o700, parents=True)
    save(dest / "train.jsonl", train)
    save(dest / "holdout.jsonl", holdout)
    store(dest / "manifest.json", seal(dest, report, key))
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="action", required=True)
    ingest = sub.add_parser("import", help="导入一个租户的客服历史并脱敏")
    ingest.add_argument("--input", type=Path, required=True)
    release = sub.add_parser("build", help="对已审核的会话去重、切分并封存")
    release.add_argument("--review", type=Path, required=True)
    release.add_argument("--cutoff", required=True)
    for action in (ingest, release):
        action.add_argument("--key-file", type=Path, required=True)
        action.add_argument("--output", type=Path, required=True)
    args = parser.parse_args(argv)
    dest = external(args.output)
    key = key_from(args.key_file)
    if args.action == "import":
        items = import_rows(external(args.input), key)
        report = {
            "sessions": len(items),
            "grades": dict(Counter(r["case"]["grade"] for r in items)),
            "reasons": dict(Counter(k for r in items for k in r["case"]["reasons"])),
        }
        dest.mkdir(mode=0o700, parents=True)
        save(dest / "review.jsonl", items)
        store(dest / "summary.json", report)
    else:
        items = [r for _, r in documents(external(args.review))]
        report = write_bundle(dest, items, args.cutoff, key)
    print(json.dumps(report, ensure_ascii=False, sort_keys=True))


if __name__ == "__main__":
    os.umask(0o077)
    try:
        main()
    except InvalidRecord as error:
        raise SystemExit(str(error)) from None
    except OSError:
        raise SystemExit("无法读取本机输入或创建新目录，请检查路径和权限。") from None
    except (ValueError, TypeError, OverflowError):
        raise SystemExit("拒绝处理。请核对数据格式、审核状态、切分边界与完整性。") from None
