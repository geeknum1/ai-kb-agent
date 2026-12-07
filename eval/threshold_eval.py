#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""按「文件名」判定的 RAG 端到端评测，用于阈值/切片等参数回归。

与 rag_eval.py 的区别：不依赖历史库里的 docId/chunkId 金标（换引擎后会变），
而是用 dataset 里的 source_file 与线上文档名对齐，因此可跨 pgvector / RAGFlow 复跑。

用法：
    python eval/threshold_eval.py --label base-015
    python eval/threshold_eval.py --label thr-030 --dataset eval/dataset_clean.jsonl
环境变量：AIKB_API / AIKB_USER / AIKB_PASS（默认 evalbench / evalbench123）
"""

import argparse
import json
import math
import os
import sys
import time

import requests

BASE = os.environ.get("AIKB_API", "http://127.0.0.1:8080")
USER = os.environ.get("AIKB_USER", "evalbench")
PASS = os.environ.get("AIKB_PASS", "evalbench123")
EVAL_DIR = os.path.dirname(os.path.abspath(__file__))


def login():
    resp = requests.post(BASE + "/api/auth/login", json={"username": USER, "password": PASS},
                         timeout=30).json()
    if resp.get("code") != 200:
        raise RuntimeError("登录失败：%s" % resp.get("message"))
    return resp["data"]["token"]


def headers(token):
    return {"Authorization": "Bearer " + token}


def doc_names(token):
    docs = requests.get(BASE + "/api/doc/list", headers=headers(token), timeout=60).json()["data"] or []
    return {doc["id"]: doc["fileName"] for doc in docs}


def ask(token, question, top_k=5):
    started = time.time()
    resp = requests.post(BASE + "/api/chat/ask", headers=headers(token), timeout=180,
                         json={"question": question, "topK": top_k}).json()
    elapsed = int((time.time() - started) * 1000)
    if resp.get("code") != 200:
        return {"answer": "", "sources": [], "refused": False, "elapsed_ms": elapsed,
                "error": resp.get("message") or "请求失败"}
    data = resp.get("data") or {}
    return {"answer": data.get("answer", "") or "", "sources": data.get("sources") or [],
            "refused": bool(data.get("refused", False)),
            "elapsed_ms": data.get("elapsedMs") or elapsed, "error": ""}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--label", required=True, help="本次跑的标签，写进报告名")
    parser.add_argument("--dataset", default=os.path.join(EVAL_DIR, "dataset_clean.jsonl"))
    parser.add_argument("--limit", type=int, default=0)
    parser.add_argument("--top-k", type=int, default=5)
    args = parser.parse_args()

    dataset = [json.loads(line) for line in open(args.dataset, encoding="utf-8") if line.strip()]
    if args.limit:
        dataset = dataset[: args.limit]

    token = login()
    names = doc_names(token)
    details = []
    for index, item in enumerate(dataset, start=1):
        result = ask(token, item["question"], args.top_k)
        files = [names.get(src.get("docId")) for src in result["sources"]]
        if item["type"] == "answerable":
            gold = item.get("source_file")
            rank = next((pos + 1 for pos, name in enumerate(files) if name == gold), 0)
            keywords = item.get("keywords") or []
            answer_lower = result["answer"].lower()
            coverage = (sum(1 for kw in keywords if kw.lower() in answer_lower) / len(keywords)) if keywords else 0.0
        else:
            rank = 0
            coverage = None
        details.append({
            "id": item["id"], "type": item["type"], "question": item["question"],
            "answer": result["answer"], "refused": result["refused"],
            "source_files": files, "expected_file": item.get("source_file"),
            "rank": rank, "keyword_coverage": coverage,
            "elapsed_ms": result["elapsed_ms"], "error": result["error"],
        })
        if index % 5 == 0 or index == len(dataset):
            print("[%s] %d/%d" % (args.label, index, len(dataset)), flush=True)

    answerable = [d for d in details if d["type"] == "answerable"]
    unanswerable = [d for d in details if d["type"] == "unanswerable"]

    def ratio(items, fn):
        return round(sum(1 for i in items if fn(i)) / len(items), 4) if items else 0.0

    metrics = {
        "doc_recall_at_k": ratio(answerable, lambda d: d["rank"] > 0),
        "mrr": round(sum(1.0 / d["rank"] for d in answerable if d["rank"] > 0) / len(answerable), 4)
        if answerable else 0.0,
        "recall_at_1": ratio(answerable, lambda d: d["rank"] == 1),
        "keyword_coverage_avg": round(
            sum(d["keyword_coverage"] or 0 for d in answerable) / len(answerable), 4) if answerable else 0.0,
        "refusal_accuracy": ratio(unanswerable, lambda d: d["refused"]),
        "false_refusal_rate": ratio(answerable, lambda d: d["refused"]),
        "avg_latency_ms": int(sum(d["elapsed_ms"] for d in details) / len(details)) if details else 0,
        "errors": sum(1 for d in details if d["error"]),
    }
    report = {"label": args.label, "generated_at": time.strftime("%Y-%m-%d %H:%M:%S"),
              "api_base": BASE, "total": len(details), "metrics": metrics, "details": details}
    path = os.path.join(EVAL_DIR, "report_threshold_%s.json" % args.label)
    with open(path, "w", encoding="utf-8") as fp:
        json.dump(report, fp, ensure_ascii=False, indent=2)

    print("========== %s ==========" % args.label)
    for key, value in metrics.items():
        print("%s: %s" % (key, value))
    print("report:", path)


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    main()
