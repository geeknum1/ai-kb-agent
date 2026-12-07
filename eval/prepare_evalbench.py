#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""评测语料准备：建独立租户 evalbench、建知识库、上传 corpus_clean 全部文档，等到 READY。

用法：python eval/prepare_evalbench.py
幂等：已存在且 READY 的文档会跳过，重复执行只补缺失/未就绪的。
"""

import glob
import os
import sys
import time

import requests

BASE = os.environ.get("AIKB_API", "http://127.0.0.1:8080")
ADMIN_USER = os.environ.get("AIKB_ADMIN_USER", "admin")
ADMIN_PASS = os.environ.get("AIKB_ADMIN_PASS", "admin123")
TENANT = os.environ.get("EVAL_TENANT", "evalbench")
USER = os.environ.get("EVAL_USER", "evalbench")
PASS = os.environ.get("EVAL_PASS", "evalbench123")
CORPUS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "corpus_clean")


def login(username, password):
    resp = requests.post(BASE + "/api/auth/login",
                         json={"username": username, "password": password}, timeout=30).json()
    if resp.get("code") != 200:
        raise RuntimeError("登录失败：%s" % resp.get("message"))
    return resp["data"]["token"]


def headers(token):
    return {"Authorization": "Bearer " + token}


def ensure_user(admin_token):
    page = requests.get(BASE + "/api/admin/users",
                        params={"page": 1, "size": 100, "keyword": USER},
                        headers=headers(admin_token), timeout=30).json()["data"]
    for row in page.get("records") or []:
        if row["username"] == USER:
            return
    resp = requests.post(BASE + "/api/admin/users", headers=headers(admin_token), timeout=30,
                         json={"username": USER, "password": PASS, "displayName": "评测租户",
                               "tenantId": TENANT, "role": "ADMIN", "dept": "EVAL"}).json()
    print("create user:", resp.get("code"), resp.get("message"))


def ensure_kb(token):
    kbs = requests.get(BASE + "/api/kb", headers=headers(token), timeout=30).json()["data"] or []
    if kbs:
        return kbs[0]["id"]
    resp = requests.post(BASE + "/api/kb", headers=headers(token), timeout=30,
                         json={"name": "评测知识库", "description": "corpus_clean 评测语料"}).json()
    return resp["data"]["id"]


def list_docs(token):
    return requests.get(BASE + "/api/doc/list", headers=headers(token), timeout=60).json()["data"] or []


def main():
    admin = login(ADMIN_USER, ADMIN_PASS)
    ensure_user(admin)
    token = login(USER, PASS)
    kb_id = ensure_kb(token)
    print("kb_id =", kb_id)

    files = sorted(glob.glob(os.path.join(CORPUS, "*")))
    ready = {d["fileName"]: d for d in list_docs(token)}
    for path in files:
        name = os.path.basename(path)
        current = ready.get(name)
        if current and current.get("status") == "READY":
            continue
        with open(path, "rb") as fp:
            resp = requests.post(BASE + "/api/doc/upload", headers=headers(token),
                                 files={"file": (name, fp, "text/markdown")},
                                 data={"kbId": kb_id}, timeout=180).json()
        data = resp.get("data") or {}
        print("upload %-32s code=%s status=%s" % (name, resp.get("code"), data.get("status")))

    names = [os.path.basename(p) for p in files]
    deadline = time.time() + 900
    while time.time() < deadline:
        state = {d["fileName"]: d["status"] for d in list_docs(token)}
        pending = [n for n in names if state.get(n) != "READY"]
        if not pending:
            break
        print("waiting: %d pending" % len(pending))
        time.sleep(6)

    state = {d["fileName"]: d["status"] for d in list_docs(token)}
    missing = [n for n in names if state.get(n) != "READY"]
    print("ready=%d/%d" % (len(names) - len(missing), len(names)))
    if missing:
        print("not ready:", ", ".join(missing))
        sys.exit(1)


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    main()
