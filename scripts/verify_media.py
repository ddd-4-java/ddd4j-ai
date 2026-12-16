"""在临时目录执行图文、文生图和语音样例，只连接回环 HTTP 契约服务。"""
import argparse
import base64
from http.server import HTTPServer
import json
from pathlib import Path
import struct
import subprocess
import tempfile
import threading
from zipfile import ZipFile
import zlib

from verify_samples import LocalOllama, check_jar, runtime_env


def pixel(gray):
    """生成有正确校验和的单像素灰度 PNG，便于判断上传次序。"""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    header = struct.pack(">IIBBBBB", 1, 1, 8, 0, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(bytes([0, gray]))) + chunk(b"IEND", b""))


class MediaEndpoint(LocalOllama):
    def log_message(self, *args):
        pass

    def do_POST(self):
        body = self.read_body()
        self.server.requests.append((self.path, body))
        if self.path == "/v1/images/generations":
            self.send_json({"created": 1750000000,
                            "data": [{"b64_json": base64.b64encode(pixel(80)).decode()}]})
        elif self.path == "/api/chat":
            prompt = body["messages"][-1]["content"]
            if "invoiceNumber" in prompt:
                answer = json.dumps({"invoiceNumber": "000123", "seller": "示例店", "amount": "12.30",
                                     "date": "2024-02-29"})
            elif "JSON" in prompt:
                answer = '{"item":"media-ok"}'
            else:
                answer = "media-ok"
            self.send_json({"model": body["model"], "done": True, "done_reason": "stop",
                            "message": {"role": "assistant", "content": answer}})
        else:
            self.send_error(404)


def exercise(folder, server):
    jars = {name: check_jar("ddd4j-ai-sample-" + name) for name in ("vision", "image", "ocr", "tts")}
    with ZipFile(jars["vision"]) as jar:
        if any(name.startswith(("BOOT-INF/lib/tika-", "BOOT-INF/lib/pdfbox-")) for name in jar.namelist()):
            raise AssertionError("Vision 不需要本地文档解析依赖")
    url = f"http://127.0.0.1:{server.server_port}"
    env = runtime_env(str(folder), url)
    env.update(OPENAI_IMAGE_BASE_URL=url + "/v1", OPENAI_API_KEY="local-contract",
               OLLAMA_VISION_MODEL="vision-contract")

    def run(name, *args, error=False):
        result = subprocess.run(["java", "-jar", str(jars[name]), *args], env=env, cwd=folder,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=90)
        if bool(result.returncode) != error:
            raise AssertionError(f"{name} 执行结果不符合预期，退出码 {result.returncode}\n{result.stdout[-2500:]}")
        return result.stdout

    output = folder / "generated.png"
    run("image", "春日湖面", output)
    if output.read_bytes() != pixel(80) or len(server.requests) != 1:
        raise AssertionError("图像生成次数或 PNG 内容不匹配")
    route, body = server.requests.pop()
    if (route != "/v1/images/generations" or body.get("prompt") != "春日湖面"
            or body.get("model") != "gpt-image-1" or body.get("size") != "1024x1024"
            or body.get("n") != 1 or "response_format" in body):
        raise AssertionError("图像生成请求缺少模型、尺寸或提示词")
    run("image", "不得覆盖", output, error=True)
    if server.requests or output.read_bytes() != pixel(80):
        raise AssertionError("重复文件不得触发二次计费请求")
    print("Image 文生图请求与 PNG 输出通过", flush=True)

    first = folder / "first.png"
    second = folder / "second.png"
    first.write_bytes(pixel(0))
    second.write_bytes(pixel(255))
    cases = [
        ("vision", ("ask", first, "什么颜色"), "vision-contract", "什么颜色", [first]),
        ("vision", ("compare", first, second), "vision-contract", "对比", [first, second]),
        ("ocr", ("paddleocr", "formula", first), "MedAIBase/PaddleOCR-VL", "Formula", [first]),
        ("ocr", ("deepseek", "layout", first), "deepseek-ai/DeepSeek-OCR-2", "grounding", [first]),
        ("ocr", ("glm", "fields", first), "glm-ocr", "JSON", [first]),
        ("ocr", ("qianfan", "invoice", first), "baidu/Qianfan-OCR", "invoiceNumber", [first]),
    ]
    for name, args, model, prompt, pictures in cases:
        result = run(name, *args)
        if len(server.requests) != 1:
            raise AssertionError(f"{model} 图像请求次数不匹配")
        route, body = server.requests.pop()
        message = body["messages"][-1]
        images = [base64.b64decode(data, validate=True) for data in message.get("images", [])]
        if (route != "/api/chat" or model != body["model"] or message.get("role") != "user"
                or prompt not in message["content"] or images != [pic.read_bytes() for pic in pictures]):
            raise AssertionError(f"{model} 请求未按顺序提交原始图片或对应指令")
        expected = ("000123", "2024-02-29", "12.30", "示例店") if "invoice" in args else ("media-ok",)
        if any(token not in result for token in expected):
            raise AssertionError(f"{model} 没有输出预期结果")
        print(f"{name} {model} {args[0]} 图文请求通过", flush=True)

    if "zh-CN-YunxiNeural" not in run("tts", "--voices"):
        raise AssertionError("缺少音色示例")
    audio = folder / "answer.mp3"
    if "语速" not in run("tts", "参数校验", audio, "zh-CN-YunxiNeural", "999", error=True) or audio.exists():
        raise AssertionError("无效语速必须在调用 Edge 前拒绝")
    print("TTS 离线音色与参数拒绝通过，未请求 Edge 服务", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--contract", action="store_true", required=True, help="仅运行本地契约验证")
    parser.parse_args()
    with tempfile.TemporaryDirectory() as tmp, HTTPServer(("127.0.0.1", 0), MediaEndpoint) as server:
        server.requests = []
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            exercise(Path(tmp), server)
        finally:
            server.shutdown()
            thread.join()


if __name__ == "__main__":
    main()
