#!/bin/bash
# 生产冒烟：双模式问答 + 非法模式 + 上下文隔离
set -u
BASE=http://127.0.0.1
P=$(grep -m1 '^ADMIN_PASSWORD=' /opt/ai-kb-agent/.env | cut -d= -f2-)
T=$(curl -s -X POST "$BASE/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"username\":\"admin\",\"password\":\"$P\"}" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
if [ -z "$T" ]; then echo "LOGIN FAILED"; exit 1; fi
echo "login ok"

ask() { # mode session message
  curl -s -m 180 -X POST "$BASE/api/chat/unified/ask" -H "Authorization: Bearer $T" \
       -H 'Content-Type: application/json' \
       -d "{\"sessionId\":\"$2\",\"message\":\"$3\",\"mode\":\"$1\"}"
}
summ() {
  python3 -c 'import sys,json
raw=sys.stdin.read()
try: d=json.loads(raw)
except Exception: print("bad json:",raw[:120]); raise SystemExit
data=d.get("data") or {}
tools=[t.get("toolName") for t in (data.get("toolCalls") or [])]
print("code=%s engine=%s mode=%s src=%s tools=%s ans=%s" % (
  d.get("code"), data.get("engine"), data.get("mode"),
  len(data.get("sources") or []), ",".join(tools),
  (data.get("answer") or "").replace("\n"," ")[:70]))'
}

KBS="kb-smoke-$RANDOM"
echo -n "KB      : "; ask kb "$KBS" "一线城市出差住宿每晚最多报销多少？" | summ
echo -n "KB追问  : "; ask kb "$KBS" "那二线城市呢？" | summ
echo -n "AGENT   : "; ask agent "agent-smoke-$RANDOM" "哪些商品缺货，需要补货？" | summ
echo -n "AGENT2  : "; ask agent "agent-smoke-$RANDOM" "现在有哪些待审批的售后？" | summ
echo -n "AGENT隔离: "; ask agent "agent-smoke-$RANDOM" "那二线城市呢？" | summ
echo -n "AUTO    : "; ask auto "auto-smoke" "测试" | summ
