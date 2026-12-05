#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""RAG 评测工具：生成评测集 + 运行端到端评测。

用法：
    python eval/rag_eval.py generate --total 100 --unanswerable 15
    python eval/rag_eval.py run --limit 10
    python eval/rag_eval.py run

依赖：pymysql（pip install pymysql）
环境变量：DEEPSEEK_API_KEY（可选，默认读取 config/application-local.yml）
"""

import argparse
import json
import math
import os
import random
import re
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime

import pymysql

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
EVAL_DIR = os.path.join(ROOT, "eval")
DATASET_PATH = os.path.join(EVAL_DIR, "dataset.jsonl")

DB_CONFIG = {
    "host": os.environ.get("MYSQL_HOST", "127.0.0.1"),
    "port": int(os.environ.get("MYSQL_PORT", "3306")),
    "user": os.environ.get("MYSQL_USER", "kb_user"),
    "password": os.environ.get("MYSQL_PASSWORD", "kb123456"),
    "database": os.environ.get("MYSQL_DATABASE", "ai_kb"),
    "charset": "utf8mb4",
}

API_BASE = os.environ.get("AIKB_API", "http://127.0.0.1:8080")
API_USER = os.environ.get("AIKB_USER", "admin")
API_PASS = os.environ.get("AIKB_PASS", "admin123")
DEEPSEEK_URL = os.environ.get("DEEPSEEK_URL", "https://api.deepseek.com/chat/completions")
DEEPSEEK_MODEL = os.environ.get("DEEPSEEK_MODEL", "deepseek-chat")

UNANSWERABLE_FALLBACK = [
    "公司今年的营业收入目标是多少？",
    "公司的股票代码是什么？",
    "公司目前一共有多少名员工？",
    "公司创始人的名字是什么？",
    "公司总部位于哪条街道？",
    "今年公司的年终奖发放比例是多少？",
    "公司目前完成了哪一轮融资？",
    "公司目前拥有多少项发明专利？",
    "公司客服热线的号码是多少？",
    "公司去年的净利润是多少？",
    "公司有几个自建数据中心？",
    "公司产品的具体报价表在哪里可以查看？",
    "公司未来三年的战略规划是什么？",
    "公司目前有多少家签约客户？",
    "公司下一季度的市场投放预算是多少？",
]

# 指代/上下文引用检测：这类问题脱离切片后无法独立理解
PRONOUN_PATTERN = re.compile(
    r"(这位|那位|说话者|上述|该员工|该开发者|该候选人|该文档|该方案|该条款|该规定|"
    r"该段|该配置|该代码|该接口|该函数|该岗位|该职位|这段|那段|本篇|本文|"
    r"此人|此方案|此项目|此文档|片段|资料中|文中|本段|其中|这个|那个)"
)


def has_pronoun(question):
    return bool(PRONOUN_PATTERN.search(question or ""))


def log(message):
    print(message, flush=True)


def load_api_key():
    key = os.environ.get("DEEPSEEK_API_KEY", "").strip()
    if key:
        return key
    path = os.path.join(ROOT, "config", "application-local.yml")
    if os.path.exists(path):
        with open(path, "r", encoding="utf-8") as fp:
            for line in fp:
                match = re.match(r"\s*api-key:\s*(\S+)", line)
                if match:
                    return match.group(1).strip()
    raise RuntimeError("未找到 DeepSeek API Key，请设置 DEEPSEEK_API_KEY 或配置 config/application-local.yml")


def http_json(url, payload=None, headers=None, timeout=120):
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    request = urllib.request.Request(url, data=data, method="POST" if data is not None else "GET")
    for key, value in (headers or {}).items():
        request.add_header(key, value)
    with urllib.request.urlopen(request, timeout=timeout) as response:
        body = response.read().decode("utf-8")
    return json.loads(body)


def chat(prompt, api_key, json_mode=True, retries=3):
    payload = {
        "model": DEEPSEEK_MODEL,
        "messages": [{"role": "user", "content": prompt}],
        "temperature": 0.2,
    }
    if json_mode:
        payload["response_format"] = {"type": "json_object"}
    last_error = None
    for attempt in range(retries):
        try:
            response = http_json(
                DEEPSEEK_URL,
                payload,
                {"Authorization": "Bearer " + api_key, "Content-Type": "application/json"},
                timeout=90,
            )
            return response["choices"][0]["message"]["content"]
        except Exception as error:  # noqa: BLE001
            last_error = error
            time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"模型调用失败：{last_error}")


def extract_json(text):
    cleaned = text.strip()
    if cleaned.startswith("```"):
        cleaned = re.sub(r"^```[a-zA-Z]*\s*", "", cleaned)
        cleaned = re.sub(r"\s*```$", "", cleaned)
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start < 0 or end <= start:
        raise ValueError("未找到 JSON 对象")
    return json.loads(cleaned[start:end + 1])


def load_chunks():
    connection = pymysql.connect(**DB_CONFIG)
    try:
        with connection.cursor(pymysql.cursors.DictCursor) as cursor:
            cursor.execute(
                """
                SELECT c.id AS chunk_id, c.doc_id, c.chunk_index, c.section_title,
                       c.content, d.file_name
                FROM doc_chunk c
                JOIN document_doc d ON d.id = c.doc_id
                WHERE d.status = 'READY'
                  AND CHAR_LENGTH(c.content) BETWEEN 80 AND 2000
                ORDER BY c.doc_id, c.chunk_index
                """
            )
            return cursor.fetchall()
    finally:
        connection.close()


def allocate(total, groups):
    counts = {doc_id: len(rows) for doc_id, rows in groups.items()}
    available = sum(counts.values())
    quotas = {doc_id: max(1, int(total * count / available)) for doc_id, count in counts.items()}
    while sum(quotas.values()) > total:
        doc_id = max(quotas, key=lambda key: quotas[key])
        quotas[doc_id] -= 1
    while sum(quotas.values()) < total:
        doc_id = min(quotas, key=lambda key: quotas[key] / counts[key])
        quotas[doc_id] += 1
    return quotas


def pick_rows(rows, quota):
    if quota >= len(rows):
        return rows
    step = len(rows) / quota
    return [rows[int(index * step)] for index in range(quota)]


def load_chunks_by_ids(chunk_ids):
    if not chunk_ids:
        return {}
    placeholders = ",".join(["%s"] * len(chunk_ids))
    connection = pymysql.connect(**DB_CONFIG)
    try:
        with connection.cursor(pymysql.cursors.DictCursor) as cursor:
            cursor.execute(
                f"""
                SELECT c.id AS chunk_id, c.doc_id, c.chunk_index, c.section_title,
                       c.content, d.file_name
                FROM doc_chunk c
                JOIN document_doc d ON d.id = c.doc_id
                WHERE c.id IN ({placeholders})
                """,
                chunk_ids,
            )
            rows = cursor.fetchall()
            return {row["chunk_id"]: row for row in rows}
    finally:
        connection.close()


def generate_one(row, api_key):
    content = row["content"][:1200]
    prompt = (
        "你是企业知识库评测数据生成助手。根据给出的资料片段，生成 1 个可以由该片段回答的中文问题，"
        "以及参考答案和 3-5 个答案关键词。\n"
        "要求：\n"
        "1. 问题必须脱离资料片段也能独立理解，必须出现具体主体（人名、系统名、文档名、功能名等）；\n"
        "2. 禁止使用“这位、那位、该员工、上述、其中、这个、那个、说话者、片段中”等指代词或上下文引用；\n"
        "3. 答案必须能在片段中找到依据，简洁准确；\n"
        "4. 关键词是答案中应出现的核心词，2-6 个字；\n"
        "5. 只输出 JSON：{\"question\":\"...\",\"answer\":\"...\",\"keywords\":[\"...\"]}\n\n"
        f"资料片段：\n{content}"
    )
    for _ in range(4):
        try:
            payload = extract_json(chat(prompt, api_key))
            question = str(payload.get("question", "")).strip()
            answer = str(payload.get("answer", "")).strip()
            keywords = [str(item).strip() for item in payload.get("keywords", []) if str(item).strip()]
            if not (question and answer and keywords):
                continue
            if has_pronoun(question):
                continue
            return {
                "type": "answerable",
                "question": question,
                "expected_answer": answer,
                "keywords": keywords[:6],
                "expected_doc_ids": [row["doc_id"]],
                "chunk_ids": [row["chunk_id"]],
                "source_file": row["file_name"],
            }
        except Exception:  # noqa: BLE001
            time.sleep(1)
    return None


def generate_unanswerable(count, titles, api_key):
    prompt = (
        "以下是某企业知识库收录的文档标题：\n"
        + "\n".join(f"- {title}" for title in titles)
        + f"\n\n请生成 {count} 个用户可能提出、但仅凭这些资料无法回答的具体问题"
        "（例如需要实时经营数据、未收录的制度、个人隐私等）。"
        "问题要自然、具体、不重复。只输出 JSON：{\"questions\":[\"...\"]}"
    )
    questions = []
    try:
        payload = extract_json(chat(prompt, api_key))
        for item in payload.get("questions", []):
            text = str(item).strip()
            if text and text not in questions:
                questions.append(text)
    except Exception:  # noqa: BLE001
        pass
    for fallback in UNANSWERABLE_FALLBACK:
        if len(questions) >= count:
            break
        if fallback not in questions:
            questions.append(fallback)
    return questions[:count]


def command_generate(args):
    api_key = load_api_key()
    chunks = load_chunks()
    if not chunks:
        raise RuntimeError("知识库没有可用切片，请先上传文档")

    groups = {}
    for row in chunks:
        groups.setdefault(row["doc_id"], []).append(row)

    answerable_count = max(0, args.total - args.unanswerable)
    quotas = allocate(answerable_count, groups)
    tasks = []
    for doc_id, quota in quotas.items():
        tasks.extend(pick_rows(groups[doc_id], quota))
    random.shuffle(tasks)

    log(f"[generate] chunks={len(chunks)} docs={len(groups)} answerable_target={len(tasks)}")
    dataset = []
    with ThreadPoolExecutor(max_workers=args.workers) as executor:
        futures = {executor.submit(generate_one, row, api_key): row for row in tasks}
        for index, future in enumerate(as_completed(futures), start=1):
            item = future.result()
            if item:
                dataset.append(item)
            if index % 10 == 0 or index == len(futures):
                log(f"[generate] progress {index}/{len(futures)} accepted={len(dataset)}")

    if len(dataset) < answerable_count:
        remaining = [row for row in chunks if row["chunk_id"] not in
                     {chunk_id for item in dataset for chunk_id in item["chunk_ids"]}]
        random.shuffle(remaining)
        for row in remaining[: answerable_count - len(dataset)]:
            item = generate_one(row, api_key)
            if item:
                dataset.append(item)

    titles = sorted({row["file_name"] for row in chunks})
    unanswerable = generate_unanswerable(args.unanswerable, titles, api_key)
    for question in unanswerable:
        dataset.append({
            "type": "unanswerable",
            "question": question,
            "expected_answer": "",
            "keywords": [],
            "expected_doc_ids": [],
            "chunk_ids": [],
            "source_file": "",
        })

    dataset = dataset[: args.total]
    random.shuffle(dataset)
    for index, item in enumerate(dataset, start=1):
        item["id"] = f"q{index:03d}"

    os.makedirs(EVAL_DIR, exist_ok=True)
    with open(DATASET_PATH, "w", encoding="utf-8") as fp:
        for item in dataset:
            fp.write(json.dumps(item, ensure_ascii=False) + "\n")

    answerable = sum(1 for item in dataset if item["type"] == "answerable")
    log(f"[generate] saved {len(dataset)} items (answerable={answerable}) -> {DATASET_PATH}")


def command_clean(args):
    items = load_dataset(args.dataset)
    targets = [item for item in items
               if item["type"] == "answerable" and has_pronoun(item["question"])]
    log(f"[clean] detected {len(targets)} pronoun questions")
    if args.dry_run:
        for item in targets:
            log(f"  {item['id']}: {item['question']}")
        return

    api_key = load_api_key()
    chunk_ids = [item["chunk_ids"][0] for item in targets if item.get("chunk_ids")]
    rows = load_chunks_by_ids(chunk_ids)
    replaced = 0
    failed = []
    with ThreadPoolExecutor(max_workers=args.workers) as executor:
        futures = {}
        for item in targets:
            chunk_id = item["chunk_ids"][0] if item.get("chunk_ids") else None
            row = rows.get(chunk_id)
            if row:
                futures[executor.submit(generate_one, row, api_key)] = item
            else:
                failed.append(item["id"])
        for future in as_completed(futures):
            item = futures[future]
            regenerated = future.result()
            if regenerated:
                item["question"] = regenerated["question"]
                item["expected_answer"] = regenerated["expected_answer"]
                item["keywords"] = regenerated["keywords"]
                replaced += 1
            else:
                failed.append(item["id"])

    with open(args.dataset, "w", encoding="utf-8") as fp:
        for item in items:
            fp.write(json.dumps(item, ensure_ascii=False) + "\n")

    remaining = sum(1 for item in items
                    if item["type"] == "answerable" and has_pronoun(item["question"]))
    log(f"[clean] replaced={replaced} failed={len(failed)} remaining_pronoun={remaining}")
    if failed:
        log("[clean] failed ids: " + ", ".join(failed))


def load_dataset(path):
    items = []
    with open(path, "r", encoding="utf-8") as fp:
        for line in fp:
            line = line.strip()
            if line:
                items.append(json.loads(line))
    return items


def login():
    response = http_json(
        API_BASE + "/api/auth/login",
        {"username": API_USER, "password": API_PASS},
        {"Content-Type": "application/json"},
        timeout=30,
    )
    if response.get("code") != 200:
        raise RuntimeError(f"登录失败：{response.get('message')}")
    return response["data"]["token"]


def ask(token, question, top_k=5):
    response = http_json(
        API_BASE + "/api/chat/ask",
        {"question": question, "topK": top_k},
        {"Authorization": "Bearer " + token, "Content-Type": "application/json; charset=utf-8"},
        timeout=180,
    )
    if response.get("code") != 200:
        raise RuntimeError(response.get("message") or "请求失败")
    return response["data"]


def hit_test(token, question, top_k=5):
    response = http_json(
        API_BASE + "/api/hit-test",
        {"question": question, "topK": top_k},
        {"Authorization": "Bearer " + token, "Content-Type": "application/json; charset=utf-8"},
        timeout=60,
    )
    if response.get("code") != 200:
        raise RuntimeError(response.get("message") or "请求失败")
    return response["data"] or []


def command_run(args):
    dataset_path = args.dataset or DATASET_PATH
    dataset = load_dataset(dataset_path)
    if args.ids:
        wanted = {part.strip() for part in args.ids.split(",") if part.strip()}
        dataset = [item for item in dataset if item["id"] in wanted]
    if args.limit and args.limit > 0:
        dataset = dataset[: args.limit]
    mode = getattr(args, "mode", "end2end")
    top_k = getattr(args, "top_k", 5) or 5
    if mode == "retrieval":
        dataset = [item for item in dataset if item["type"] == "answerable"]

    token = login()
    details = []
    errors = 0
    for index, item in enumerate(dataset, start=1):
        started = time.time()
        answer, sources, refused, tokens = "", [], False, 0
        try:
            if mode == "retrieval":
                hits = hit_test(token, item["question"], top_k)
                sources = [{"docId": hit.get("docId"), "chunkId": hit.get("chunkId"),
                            "score": hit.get("score")} for hit in hits]
                elapsed = int((time.time() - started) * 1000)
            else:
                result = ask(token, item["question"])
                answer = result.get("answer", "") or ""
                sources = result.get("sources", []) or []
                refused = bool(result.get("refused", False))
                elapsed = result.get("elapsedMs") or int((time.time() - started) * 1000)
                tokens = (result.get("promptTokens") or 0) + (result.get("completionTokens") or 0)
            error = ""
        except Exception as exception:  # noqa: BLE001
            sources = []
            elapsed = int((time.time() - started) * 1000)
            error = str(exception)
            errors += 1

        doc_ids = [source.get("docId") for source in sources]
        chunk_ids = [source.get("chunkId") for source in sources if source.get("chunkId")]
        gold_chunks = set(item.get("chunk_ids") or [])
        if item["type"] == "answerable":
            # 优先按金标切片判定；只有数据集中没有切片标注时才退化为文档级
            chunk_rank = next((pos + 1 for pos, chunk_id in enumerate(chunk_ids)
                               if chunk_id in gold_chunks), 0)
            doc_rank = next((pos + 1 for pos, doc_id in enumerate(doc_ids)
                             if doc_id in item["expected_doc_ids"]), 0)
            if gold_chunks:
                hit_rank = chunk_rank
                chunk_recall = chunk_rank > 0
            else:
                hit_rank = doc_rank
                chunk_recall = None
            doc_recall = doc_rank > 0
            retrieval_hit = hit_rank > 0
            keywords = item.get("keywords") or []
            context_precision = (
                sum(1 for doc_id in doc_ids if doc_id in item["expected_doc_ids"]) / len(doc_ids)
                if doc_ids else 0.0)
            ndcg = (1.0 / math.log2(hit_rank + 1)) if hit_rank > 0 else 0.0
            if mode == "retrieval":
                coverage = None
                false_refusal = None
                correct = retrieval_hit
            else:
                coverage = (sum(1 for keyword in keywords if keyword.lower() in answer.lower())
                            / len(keywords)) if keywords else 0.0
                false_refusal = refused
                correct = retrieval_hit and not refused and coverage >= 0.5
        else:
            hit_rank = 0
            retrieval_hit = None
            chunk_recall = None
            doc_recall = None
            context_precision = None
            ndcg = None
            coverage = None
            false_refusal = None
            correct = refused

        details.append({
            "id": item["id"],
            "type": item["type"],
            "question": item["question"],
            "answer": answer,
            "refused": refused,
            "sources": doc_ids,
            "source_chunks": chunk_ids,
            "expected_doc_ids": item["expected_doc_ids"],
            "expected_chunk_ids": item.get("chunk_ids") or [],
            "expected_answer": item.get("expected_answer", ""),
            "keywords": item.get("keywords", []),
            "retrieval_hit": retrieval_hit,
            "chunk_recall": chunk_recall,
            "doc_recall": doc_recall,
            "hit_rank": hit_rank,
            "ndcg": ndcg,
            "context_precision": context_precision,
            "keyword_coverage": coverage,
            "correct": correct,
            "elapsed_ms": elapsed,
            "tokens": tokens,
            "error": error,
        })
        if index % 10 == 0 or index == len(dataset):
            log(f"[run:{mode}] progress {index}/{len(dataset)} errors={errors}")

    answerable = [item for item in details if item["type"] == "answerable"]
    unanswerable = [item for item in details if item["type"] == "unanswerable"]

    def ratio(items, predicate):
        return round(sum(1 for item in items if predicate(item)) / len(items), 4) if items else 0.0

    metrics = {
        "retrieval_hit_rate": ratio(answerable, lambda item: item["retrieval_hit"]),
        "chunk_recall_at_k": ratio(
            [item for item in answerable if item["chunk_recall"] is not None],
            lambda item: item["chunk_recall"]),
        "doc_recall_at_k": ratio(
            [item for item in answerable if item["doc_recall"] is not None],
            lambda item: item["doc_recall"]),
        "mrr": round(
            sum(1.0 / item["hit_rank"] for item in answerable if (item["hit_rank"] or 0) > 0)
            / len(answerable), 4
        ) if answerable else 0.0,
        "ndcg_at_k": round(
            sum(item["ndcg"] or 0 for item in answerable) / len(answerable), 4
        ) if answerable else 0.0,
        "context_precision": round(
            sum(item["context_precision"] or 0 for item in answerable) / len(answerable), 4
        ) if answerable else 0.0,
        "avg_latency_ms": int(sum(item["elapsed_ms"] for item in details) / len(details)) if details else 0,
    }
    if mode == "retrieval":
        metrics["recall_at_k"] = metrics["retrieval_hit_rate"]
    else:
        metrics.update({
            "keyword_coverage_avg": round(
                sum(item["keyword_coverage"] or 0 for item in answerable) / len(answerable), 4
            ) if answerable else 0.0,
            "refusal_accuracy": ratio(unanswerable, lambda item: item["refused"]),
            "false_refusal_rate": ratio(answerable, lambda item: item["refused"]),
            "overall_accuracy": ratio(details, lambda item: item["correct"] and not item["error"]),
            "avg_tokens": int(sum(item["tokens"] for item in details) / len(details)) if details else 0,
        })

    report = {
        "generated_at": datetime.now().isoformat(timespec="seconds"),
        "api_base": API_BASE,
        "mode": mode,
        "top_k": top_k,
        "total": len(details),
        "answerable": len(answerable),
        "unanswerable": len(unanswerable),
        "errors": errors,
        "metrics": metrics,
        "details": details,
    }

    os.makedirs(EVAL_DIR, exist_ok=True)
    stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
    report_path = os.path.join(EVAL_DIR, f"report_{stamp}.json")
    with open(report_path, "w", encoding="utf-8") as fp:
        json.dump(report, fp, ensure_ascii=False, indent=2)

    log("========== summary ==========")
    for key, value in report["metrics"].items():
        log(f"{key}: {value}")
    log(f"report: {report_path}")


def command_compare(args):
    with open(args.baseline, "r", encoding="utf-8") as fp:
        baseline = json.load(fp)
    with open(args.current, "r", encoding="utf-8") as fp:
        current = json.load(fp)
    baseline_metrics = baseline.get("metrics", {})
    current_metrics = current.get("metrics", {})
    log(f"baseline: {args.baseline} ({baseline.get('generated_at')}, mode={baseline.get('mode', 'end2end')})")
    log(f"current : {args.current} ({current.get('generated_at')}, mode={current.get('mode', 'end2end')})")
    log("========== metric delta ==========")
    for key in sorted(set(baseline_metrics) | set(current_metrics)):
        old = baseline_metrics.get(key)
        new = current_metrics.get(key)
        if isinstance(old, (int, float)) and isinstance(new, (int, float)):
            log(f"{key}: {old} -> {new} ({new - old:+.4f})")
        else:
            log(f"{key}: {old} -> {new}")

    baseline_items = {item["id"]: item for item in baseline.get("details", [])}
    regressed, improved = [], []
    for item in current.get("details", []):
        old = baseline_items.get(item["id"])
        if not old:
            continue
        old_hit = old.get("retrieval_hit")
        new_hit = item.get("retrieval_hit")
        if old_hit is None or new_hit is None:
            continue
        if old_hit and not new_hit:
            regressed.append(item["id"])
        elif not old_hit and new_hit:
            improved.append(item["id"])
    log(f"retrieval regressions ({len(regressed)}): {', '.join(regressed[:20]) or '无'}")
    log(f"retrieval improvements ({len(improved)}): {', '.join(improved[:20]) or '无'}")


def main():
    parser = argparse.ArgumentParser(description="RAG evaluation toolkit")
    subparsers = parser.add_subparsers(dest="command", required=True)

    generate_parser = subparsers.add_parser("generate", help="generate evaluation dataset")
    generate_parser.add_argument("--total", type=int, default=100)
    generate_parser.add_argument("--unanswerable", type=int, default=15)
    generate_parser.add_argument("--workers", type=int, default=4)
    generate_parser.set_defaults(func=command_generate)

    run_parser = subparsers.add_parser("run", help="run evaluation")
    run_parser.add_argument("--dataset", default=DATASET_PATH)
    run_parser.add_argument("--limit", type=int, default=0)
    run_parser.add_argument("--ids", default="", help="comma separated item ids, e.g. q001,q002")
    run_parser.add_argument("--mode", choices=["end2end", "retrieval"], default="end2end",
                            help="end2end=问答链路；retrieval=只跑命中测试（recall@k / MRR）")
    run_parser.add_argument("--top-k", type=int, default=5)
    run_parser.set_defaults(func=command_run)

    compare_parser = subparsers.add_parser("compare", help="compare two evaluation reports")
    compare_parser.add_argument("baseline")
    compare_parser.add_argument("current")
    compare_parser.set_defaults(func=command_compare)

    clean_parser = subparsers.add_parser("clean", help="regenerate pronoun questions")
    clean_parser.add_argument("--dataset", default=DATASET_PATH)
    clean_parser.add_argument("--workers", type=int, default=4)
    clean_parser.add_argument("--dry-run", action="store_true")
    clean_parser.set_defaults(func=command_clean)

    args = parser.parse_args()
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    args.func(args)


if __name__ == "__main__":
    main()
