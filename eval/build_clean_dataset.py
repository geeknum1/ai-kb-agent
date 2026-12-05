#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""把「问题 + 锚点」映射成 rag_eval 可用的金标集。

用法：
    python eval/build_clean_dataset.py                     # 用默认环境变量连本地 3307
    python eval/build_clean_dataset.py --out eval/dataset_clean.jsonl

设计说明：
- 金标里不写死 chunk_id，改为写「锚点原文」，由脚本按 file_name + content LIKE 解析，
  这样调切片参数、重切片之后金标依然有效（chunk_id 会变，锚点不会）。
- 一个锚点可能同时落在相邻两个有 overlap 的切片里，命中任意一个都算对，
  因此 chunk_ids 存成列表。
"""

import argparse
import json
import os
import sys

import pymysql

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
QUESTIONS = os.path.join(ROOT, "eval", "corpus_clean_questions.jsonl")

DB = {
    "host": os.environ.get("MYSQL_HOST", "127.0.0.1"),
    "port": int(os.environ.get("MYSQL_PORT", "3307")),
    "user": os.environ.get("MYSQL_USER", "root"),
    "password": os.environ.get("MYSQL_PASSWORD", "root123"),
    "database": os.environ.get("MYSQL_DATABASE", "ai_kb"),
    "charset": "utf8mb4",
}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default=os.path.join(ROOT, "eval", "dataset_clean.jsonl"))
    args = parser.parse_args()

    rows = [json.loads(line) for line in open(QUESTIONS, encoding="utf-8") if line.strip()]
    conn = pymysql.connect(**DB)
    try:
        with conn.cursor() as cur:
            output, missing = [], []
            for item in rows:
                record = {
                    "id": item["id"],
                    "type": item["type"],
                    "question": item["question"],
                    "expected_answer": item.get("expected_answer", ""),
                    "keywords": item.get("keywords", []),
                }
                if item["type"] == "answerable":
                    cur.execute(
                        "SELECT id FROM document_doc WHERE file_name = %s LIMIT 1", (item["doc"],))
                    doc = cur.fetchone()
                    if not doc:
                        missing.append(f"{item['id']} 文档未入库: {item['doc']}")
                        continue
                    doc_id = doc[0]
                    cur.execute(
                        "SELECT id FROM doc_chunk WHERE doc_id = %s AND content LIKE %s "
                        "ORDER BY chunk_index", (doc_id, "%" + item["anchor"] + "%"))
                    chunk_ids = [row[0] for row in cur.fetchall()]
                    if not chunk_ids:
                        missing.append(f"{item['id']} 锚点未命中任何切片: {item['anchor']}")
                        continue
                    record["expected_doc_ids"] = [doc_id]
                    record["chunk_ids"] = chunk_ids
                    record["anchor"] = item["anchor"]
                    record["source_file"] = item["doc"]
                else:
                    record["expected_doc_ids"] = []
                    record["chunk_ids"] = []
                output.append(record)
    finally:
        conn.close()

    with open(args.out, "w", encoding="utf-8") as f:
        for record in output:
            f.write(json.dumps(record, ensure_ascii=False) + "\n")

    print(f"写出 {len(output)} 条（可答 {sum(1 for r in output if r['type']=='answerable')}，"
          f"不可答 {sum(1 for r in output if r['type']=='unanswerable')}）-> {args.out}")
    if missing:
        print("以下条目未生成，请检查：", file=sys.stderr)
        for line in missing:
            print("  " + line, file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main()
