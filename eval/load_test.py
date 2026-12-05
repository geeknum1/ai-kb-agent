#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""并发基线：给检索与问答各打一轮压测，输出 P50/P95/P99，作为容量与告警阈值的依据。

    python eval/load_test.py --mode retrieval --total 200 --concurrency 10
    python eval/load_test.py --mode ask --total 20 --concurrency 4

问答会真实调用模型并消耗配额，默认只跑检索；跑问答前确认额度与费用。
"""

import argparse
import json
import math
import statistics
import sys
import threading
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

API = "http://127.0.0.1:8080"
TOKEN = ""


def login(user="demo", password="demo123"):
    body = post("/api/auth/login", {"username": user, "password": password}, auth=False)
    return body["data"]["token"]


def post(path, payload, auth=True, timeout=120):
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(API + path, data=data, method="POST")
    req.add_header("Content-Type", "application/json; charset=utf-8")
    if auth:
        req.add_header("Authorization", "Bearer " + TOKEN)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


QUESTIONS = [
    "员工出差 5 天需要谁审批？",
    "去北京出差住宿一晚最多报销多少？",
    "旗舰版年付多少钱？",
    "私有化部署第二年的维保费比例是多少？",
    "P99 延迟超过多少要回滚？",
    "密码多久必须更换一次？",
    "客服工单超时升级到几级？",
    "采购金额超过多少需要招标？",
]


def one_retrieval(index):
    question = QUESTIONS[index % len(QUESTIONS)]
    start = time.perf_counter()
    body = post("/api/hit-test", {"kbId": 1, "question": question, "topK": 5})
    elapsed = (time.perf_counter() - start) * 1000
    return elapsed, len(body.get("data") or [])


def one_ask(index):
    question = QUESTIONS[index % len(QUESTIONS)]
    start = time.perf_counter()
    body = post("/api/chat/ask", {"kbId": 1, "question": question})
    elapsed = (time.perf_counter() - start) * 1000
    return elapsed, 0 if body["data"]["refused"] else 1


def percentile(values, p):
    if not values:
        return 0
    ordered = sorted(values)
    index = max(0, min(len(ordered) - 1, math.ceil(p / 100 * len(ordered)) - 1))
    return round(ordered[index], 1)


def main():
    global API, TOKEN
    parser = argparse.ArgumentParser()
    parser.add_argument("--mode", choices=["retrieval", "ask"], default="retrieval")
    parser.add_argument("--total", type=int, default=200)
    parser.add_argument("--concurrency", type=int, default=10)
    parser.add_argument("--api", default=API)
    args = parser.parse_args()
    API = args.api.rstrip("/")
    TOKEN = login()

    worker = one_retrieval if args.mode == "retrieval" else one_ask
    latencies, extras, errors = [], [], 0
    start = time.perf_counter()
    with ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        futures = [pool.submit(worker, i) for i in range(args.total)]
        for future in futures:
            try:
                elapsed, extra = future.result()
                latencies.append(elapsed)
                extras.append(extra)
            except Exception as exc:
                errors += 1
                print(f"error: {exc}", file=sys.stderr)
    wall = time.perf_counter() - start

    print(json.dumps({
        "mode": args.mode,
        "total": args.total,
        "concurrency": args.concurrency,
        "errors": errors,
        "qps": round(args.total / wall, 2),
        "avg_ms": round(statistics.mean(latencies), 1) if latencies else 0,
        "p50_ms": percentile(latencies, 50),
        "p95_ms": percentile(latencies, 95),
        "p99_ms": percentile(latencies, 99),
        "max_ms": round(max(latencies), 1) if latencies else 0,
        "avg_extra": round(statistics.mean(extras), 2) if extras else 0,
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
