#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""检索回归门禁：清点语料 → 补齐上传 → 重建金标 → 跑检索评测 → 卡阈值。

用途：CI（.github/workflows/retrieval-gate.yml）与本地发版前自检，一条命令判断
「这次改动有没有把检索质量做退」。

    python eval/eval_gate.py
    python eval/eval_gate.py --doc-recall 0.95 --mrr 0.88

环境变量：
    AIKB_API=http://127.0.0.1:8080   服务地址
    AIKB_USER=demo / AIKB_PASS=demo123  只读账号即可（上传需管理员或普通登录）
    MYSQL_*                          与 build_clean_dataset.py 一致

退出码：0 通过；1 指标不达标；2 环境或数据准备失败。
"""

import argparse
import glob
import json
import mimetypes
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CORPUS_DIR = os.path.join(ROOT, "eval", "corpus_clean")
DATASET = os.path.join(ROOT, "eval", "dataset_clean.jsonl")
API = os.environ.get("AIKB_API", "http://127.0.0.1:8080").rstrip("/")
USER = os.environ.get("AIKB_USER", "demo")
PASSWORD = os.environ.get("AIKB_PASS", "demo123")
KB_ID = os.environ.get("AIKB_KB_ID", "1")

THRESHOLDS = {
    "doc_recall_at_k": 0.90,
    "mrr": 0.85,
    "ndcg_at_k": 0.85,
    "context_precision": 0.75,
}


def log(message):
    print(f"[gate] {message}", flush=True)


def request(path, payload=None, token=None, method=None):
    url = API + path
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(url, data=data, method=method or ("POST" if data else "GET"))
    req.add_header("Content-Type", "application/json; charset=utf-8")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.loads(resp.read().decode("utf-8"))


def login():
    body = request("/api/auth/login", {"username": USER, "password": PASSWORD})
    if body.get("code") != 200:
        raise RuntimeError(f"登录失败：{body.get('message')}")
    return body["data"]["token"]


def upload(path, token, kb_id):
    """multipart/form-data 手写，避免为了一个上传动作引入 requests 依赖。"""
    boundary = "----aikb" + uuid.uuid4().hex
    filename = os.path.basename(path)
    content_type = mimetypes.guess_type(filename)[0] or "application/octet-stream"
    with open(path, "rb") as fp:
        content = fp.read()
    parts = []
    parts.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"kbId\"\r\n\r\n{kb_id}\r\n".encode())
    parts.append(
        f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{filename}\"\r\n"
        f"Content-Type: {content_type}\r\n\r\n".encode() + content + b"\r\n")
    parts.append(f"--{boundary}--\r\n".encode())
    body = b"".join(parts)
    req = urllib.request.Request(API + "/api/doc/upload", data=body, method="POST")
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=120) as resp:
        return json.loads(resp.read().decode("utf-8"))


def ensure_corpus(token):
    files = sorted(glob.glob(os.path.join(CORPUS_DIR, "*.md")))
    files = [f for f in files if not f.endswith("README.md")]
    if not files:
        raise RuntimeError("语料目录为空：eval/corpus_clean")
    existing = request(f"/api/doc/list?kbId={KB_ID}", token=token)["data"]
    ready = {doc["fileName"] for doc in existing if doc.get("status") == "READY"}
    uploaded = 0
    for path in files:
        name = os.path.basename(path)
        if name in ready:
            continue
        body = upload(path, token, KB_ID)
        if body.get("code") != 200:
            raise RuntimeError(f"上传失败 {name}：{body.get('message')}")
        uploaded += 1
        log(f"已上传 {name}")
    if uploaded:
        for _ in range(60):
            docs = request(f"/api/doc/list?kbId={KB_ID}", token=token)["data"]
            pending = [d["fileName"] for d in docs if d.get("status") != "READY"]
            if not pending:
                break
            time.sleep(2)
        else:
            raise RuntimeError(f"文档解析超时，仍待处理：{pending}")
    docs = request(f"/api/doc/list?kbId={KB_ID}", token=token)["data"]
    log(f"语料就绪 {len(docs)} 篇（本次新上传 {uploaded} 篇）")


def rebuild_dataset():
    result = subprocess.run([sys.executable, os.path.join(ROOT, "eval", "build_clean_dataset.py"),
                             "--out", DATASET], cwd=ROOT)
    if result.returncode != 0:
        raise RuntimeError("金标重建失败（锚点没命中切片？检查语料与切片参数）")
    if not os.path.exists(DATASET):
        raise RuntimeError("金标文件未生成")


def run_eval():
    before = set(glob.glob(os.path.join(ROOT, "eval", "report_*.json")))
    env = dict(os.environ, AIKB_API=API)
    result = subprocess.run([sys.executable, os.path.join(ROOT, "eval", "rag_eval.py"), "run",
                             "--mode", "retrieval", "--dataset", DATASET], cwd=ROOT, env=env)
    if result.returncode != 0:
        raise RuntimeError("评测脚本执行失败")
    created = sorted(set(glob.glob(os.path.join(ROOT, "eval", "report_*.json"))) - before)
    if not created:
        raise RuntimeError("未找到本次评测报告")
    with open(created[-1], encoding="utf-8") as fp:
        return json.load(fp), created[-1]


def main():
    parser = argparse.ArgumentParser()
    for key, default in THRESHOLDS.items():
        parser.add_argument("--" + key.replace("_at_k", "").replace("_", "-"), type=float, default=default)
    args = parser.parse_args()
    thresholds = {
        "doc_recall_at_k": args.doc_recall,
        "mrr": args.mrr,
        "ndcg_at_k": args.ndcg,
        "context_precision": args.context_precision,
    }

    try:
        token = login()
        ensure_corpus(token)
        rebuild_dataset()
        report, path = run_eval()
    except Exception as exc:  # 环境问题与指标问题要区分开，CI 日志才看得懂
        log(f"准备阶段失败：{exc}")
        return 2

    metrics = report["metrics"]
    log(f"报告：{path}")
    failed = []
    for key, threshold in thresholds.items():
        actual = metrics.get(key, 0.0)
        status = "OK" if actual >= threshold else "FAIL"
        log(f"{key}: {actual} (阈值 {threshold}) {status}")
        if actual < threshold:
            failed.append(f"{key}={actual} < {threshold}")
    log(f"平均检索耗时 {metrics.get('avg_latency_ms')} ms，题量 {report.get('total')}")
    if failed:
        log("门禁未通过：" + "；".join(failed))
        return 1
    log("门禁通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
