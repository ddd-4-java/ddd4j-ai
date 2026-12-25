"""订单客服本机质检。init 导入指定的已脱敏清单，serve 复核，attach 离线校验评测。"""

import argparse
import json
import os
import secrets
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

from conversations import unique_keys
from history import key_from
from studio import Conflict, Studio

UI = Path(__file__).with_name("ui")
ASSETS = {
    "/": ("index.html", "text/html"),
    "/desk.css": ("desk.css", "text/css"),
    "/desk.js": ("desk.js", "text/javascript"),
}
ACTIONS = {
    "/api/preview": ("preview", {"no", "label"}),
    "/api/save": ("save", {"revision", "no", "decision", "label", "causes"}),
    "/api/plan": ("plan", {"revision"}),
    "/api/publish": ("publish", {"revision"}),
}
INVALID = (TypeError, KeyError, IndexError, AttributeError, ValueError, RecursionError, OverflowError)


class Handler(BaseHTTPRequestHandler):
    timeout = 6

    def log_message(self, *args):
        pass

    def respond(self, status, data, mime="application/json"):
        if not isinstance(data, bytes):
            data = json.dumps(data, ensure_ascii=False, allow_nan=False).encode()
        self.send_response(status)
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header(
            "Content-Security-Policy",
            "default-src 'none'; script-src 'self'; style-src 'self'; "
            "connect-src 'self'; img-src 'self' data:; frame-ancestors 'none'; "
            "base-uri 'none'; form-action 'none'",
        )
        self.send_header("Content-Type", mime + "; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def local(self):
        host = f"127.0.0.1:{self.server.server_port}"
        return (
            self.headers.get_all("Host") == [host]
            and self.headers.get("Sec-Fetch-Site", "none") in ("none", "same-origin")
            and self.headers.get("Origin", "http://" + host) == "http://" + host
        )

    def do_GET(self):
        if not self.local():
            return self.respond(403, {})
        if self.path in ASSETS:
            name, mime = ASSETS[self.path]
            return self.respond(200, (UI / name).read_bytes(), mime)
        if self.path != "/api/state":
            return self.respond(404, {})
        if self.headers.get("X-Workbench") != "local":
            return self.respond(403, {})
        try:
            self.respond(200, dict(self.server.desk.state(), token=self.server.token))
        except INVALID + (OSError,):
            self.respond(422, {"error": "工作区校验失败，请检查签名、版本文件与访问权限。"})

    def do_POST(self):
        if (
            not self.local()
            or "Origin" not in self.headers
            or self.headers.get("X-Workbench") != self.server.token
            or self.headers.get_content_type() != "application/json"
        ):
            return self.respond(403, {"error": "页面已失效，请重新打开本机工作台。"})
        if self.path not in ACTIONS:
            return self.respond(404, {})
        method, fields = ACTIONS[self.path]
        try:
            size = int(self.headers.get("Content-Length", "-1"))
            if not 0 < size <= 16384 or "Transfer-Encoding" in self.headers:
                return self.respond(413, {"error": "请求大小超限。"})
            data = json.loads(self.rfile.read(size).decode("utf-8"), object_pairs_hook=unique_keys)
            if not isinstance(data, dict) or set(data) != fields:
                raise ValueError()
            result = getattr(self.server.desk, method)(**data)
            self.respond(200, {"result": result})
        except Conflict:
            self.respond(409, {"error": "其他页面已更新这批数据。请刷新后重新核对。"})
        except INVALID:
            message = (
                "请确认已有改动、训练集与留出集均非空，且未改变冻结集或引入重复样本。"
                if method in ("plan", "publish")
                else "请检查质量等级、意图、原有编号占位符、业务用词及改写片段。拒绝时须标注原因。"
            )
            self.respond(400, {"error": message})
        except OSError:
            self.respond(500, {"error": "工作区读写失败，请检查文件及权限。"})


class LocalHTTP(HTTPServer):
    def handle_error(self, request, client_address):
        # 避免底层解析异常、断连或路径信息进入请求日志。
        print("本机请求未完成。", flush=True)


def server(desk, port):
    site = LocalHTTP(("127.0.0.1", port), Handler)
    site.desk = desk
    site.token = secrets.token_urlsafe(32)
    return site


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    sub = cli.add_subparsers(dest="action", required=True)
    init = sub.add_parser("init", help="以已签名复核文件创建新批次")
    init.add_argument("--review", required=True, type=Path)
    init.add_argument("--cutoff", required=True)
    serve = sub.add_parser("serve", help="仅在本机提供质检页面")
    serve.add_argument("--port", type=int, default=18186)
    attach = sub.add_parser("attach", help="从同一实验目录核对报告及双模型轨迹")
    attach.add_argument("--version", required=True)
    attach.add_argument("--report", required=True, type=Path)
    for action in (init, serve, attach):
        action.add_argument("--workspace", required=True, type=Path)
        action.add_argument("--key-file", required=True, type=Path)
    args = cli.parse_args(argv)
    key = key_from(args.key_file)
    if args.action == "init":
        desk = Studio.create(args.workspace, args.review, key, args.cutoff)
        print(f"已建立本机复核批次，共 {len(desk.rows)} 条。")
        return
    desk = Studio(args.workspace, key)
    if args.action == "attach":
        from assessment import attach as import_report

        rid = import_report(desk, args.version, args.report)
        print(f"已校验 {args.version} 双模型轨迹，报告 {rid[:12]}。")
    else:
        desk.state()
        with server(desk, args.port) as site:
            print(f"请打开 http://127.0.0.1:{site.server_port}/ ，按 Ctrl+C 停止。", flush=True)
            site.serve_forever()


if __name__ == "__main__":
    os.umask(0o077)
    try:
        main()
    except KeyboardInterrupt:
        pass
    except INVALID:
        raise SystemExit("校验失败，请核对复核文件、密钥、数据版本、轨迹与报告，勿重复导入。") from None
    except OSError:
        raise SystemExit("请核对本机端口、输入文件和工作区权限。初始化须使用新目录。") from None
