"""比较两个外部向量实现。只访问本脚本创建、随机分配回环端口的临时容器。"""
import argparse
import os
import secrets
import subprocess
import tempfile
import time
from pathlib import Path

from verify_samples import runtime_env


def docker(*args, **options):
    return subprocess.check_output(["docker", *args], text=True, timeout=120, **options).strip()


def check(backend, jar):
    check_missing_model = backend == "postgresml-missing"
    pg = backend == "pgvector" or check_missing_model
    image, port, volume = ("pgvector/pgvector:pg16", 5432, "/var/lib/postgresql/data") if pg \
        else ("redis/redis-stack-server:7.4.0-v0", 6379, "/data")
    secret = secrets.token_hex(24)
    env = dict(os.environ, POSTGRES_PASSWORD=secret)
    extra = ["--env", "POSTGRES_PASSWORD"] if pg else []
    container = docker("run", "--pull=never", "-d", "--rm", "--tmpfs", f"{volume}:size=768m",
                       "-p", f"127.0.0.1::{port}", *extra, image, env=env)
    try:
        for _ in range(75):
            probe = ["pg_isready", "-h", "127.0.0.1", "-U", "postgres"] if pg else ["redis-cli", "ping"]
            if subprocess.run(["docker", "exec", container, *probe], stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL, timeout=10).returncode == 0:
                break
            time.sleep(1)
        else:
            raise TimeoutError(f"{backend} 未就绪")
        actual = int(docker("port", container, str(port) + "/tcp").split(":")[-1])
        with tempfile.TemporaryDirectory() as work:
            cfg = runtime_env(work, None if check_missing_model else os.environ["OLLAMA_BASE_URL"])
            cfg.update(VECTOR_FIXTURE="isolated", VECTOR_BACKEND=backend,
                       OLLAMA_EMBED_MODEL=os.getenv("OLLAMA_EMBED_MODEL", "all-minilm"),
                       VECTOR_DIMENSIONS=os.getenv("VECTOR_DIMENSIONS", "384"))
            if check_missing_model:
                # 纯 PGVector 镜像故意没有 pgml。确认查询送到数据库，缺扩展时不会偷偷改用 Ollama。
                del cfg["VECTOR_FIXTURE"]
                cfg.update(VECTOR_BACKEND="pgvector,postgresml", VECTOR_TENANT="training",
                           POSTGRESML_TRANSFORMER="sentence-transformers/all-MiniLM-L6-v2")
            else:
                cfg["SPRING_AI_VECTORSTORE_" + backend.upper() + "_INITIALIZESCHEMA"] = "true"
            if pg:
                cfg.update(SPRING_DATASOURCE_URL=f"jdbc:postgresql://127.0.0.1:{actual}/postgres",
                           SPRING_DATASOURCE_USERNAME="postgres", SPRING_DATASOURCE_PASSWORD=secret)
            else:
                cfg.update(SPRING_DATA_REDIS_HOST="127.0.0.1", SPRING_DATA_REDIS_PORT=str(actual))
            result = subprocess.run(["java", "-jar", str(jar.resolve())], cwd=work, env=cfg, text=True,
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=200)
            if check_missing_model:
                if (result.returncode != 0 and "PostgresMlEmbeddingModel" in result.stdout
                        and "PSQLException" in result.stdout and "pgml" in result.stdout.lower()
                        and "OllamaEmbeddingModel" not in result.stdout):
                    print("已请求数据库侧嵌入，缺少 pgml 时拒绝执行", flush=True)
                    return
                if result.returncode == 0:
                    raise AssertionError("无 pgml 扩展的容器不应返回成功")
            if result.returncode != 0:
                # 仅输出脱敏的异常类别与原因，不转储连接配置。
                for line in result.stdout.splitlines():
                    if line.startswith(("Caused by:", "Exception in thread", "Description:", "Parameter ")):
                        print(line.replace(secret, "***")[:240])
                raise RuntimeError(f"{backend} 测试失败")
            lines = [line for line in result.stdout.splitlines()
                     if line.startswith("backend=") or "发货时效" in line or line.startswith("删除后")]
            if not (any(f"backend={backend} hits=1" in line for line in lines)
                    and any("杭州仓" in line for line in lines)
                    and not any("北京仓" in line for line in lines)
                    and "删除后 east 命中数 = 0" in lines):
                raise AssertionError(f"{backend} 过滤或清理失败")
            print(*lines, sep="\n", flush=True)
    finally:
        docker("rm", "-fv", container)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    for name in ("pgvector", "redis", "postgresml-missing"):
        parser.add_argument("--" + name, type=Path)
    selected = {k: v for k, v in vars(parser.parse_args()).items() if v}
    if not selected or any(not f.is_file() for f in selected.values()):
        parser.error("请指定打包好的 --pgvector、--redis 或 --postgresml-missing JAR 文件")
    for key, file in selected.items():
        check(key.replace("_", "-"), file)
