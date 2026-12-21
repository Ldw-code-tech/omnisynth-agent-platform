#!/bin/bash
cd /opt/omnisynth || exit 1
echo "=== 后端健康 ==="
for i in $(seq 1 60); do
  code=$(curl -s -o /tmp/h.txt -w '%{http_code}' http://127.0.0.1:8081/actuator/health 2>/dev/null)
  if [ "$code" = "200" ]; then
    echo "health=200 $(head -c 200 /tmp/h.txt)"
    break
  fi
  sleep 8
done
[ "$code" = "200" ] || { echo "仍未就绪 code=$code"; docker logs --tail 40 omnisynth-server 2>&1; }

echo
echo "=== 登录 ==="
tok=$(curl -s -X POST http://127.0.0.1:8081/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"liudong","password":"Omni@2026"}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
if [ -z "$tok" ]; then
  echo "登录失败"
  curl -s -X POST http://127.0.0.1:8081/api/v1/auth/login -H 'Content-Type: application/json' -d '{"username":"liudong","password":"Omni@2026"}' | head -c 300
  exit 1
fi
echo "token ok (${#tok} chars)"

echo
echo "=== OpenAPI 规范 ==="
curl -s http://127.0.0.1:8081/api/v1/openapi/spec | head -c 260
echo

echo
echo "=== 连接器目录（M8） ==="
curl -s -H "Authorization: Bearer $tok" "http://127.0.0.1:8081/api/v1/connectors" | head -c 400
echo

echo
echo "=== 微调任务列表（M13） ==="
curl -s -H "Authorization: Bearer $tok" "http://127.0.0.1:8081/api/v1/tuning/finetune" | head -c 300
echo

echo
echo "=== 闭环追踪（M13） ==="
jid=$(curl -s -H "Authorization: Bearer $tok" "http://127.0.0.1:8081/api/v1/tuning/finetune" | sed -n 's/.*"id":"\([^"]*\)".*/\1/p' | head -1)
echo "jobId=$jid"
if [ -n "$jid" ]; then
  curl -s -H "Authorization: Bearer $tok" "http://127.0.0.1:8081/api/v1/tuning/loop/$jid" | head -c 600
  echo
  echo "--- sync-eval ---"
  curl -s -X POST -H "Authorization: Bearer $tok" "http://127.0.0.1:8081/api/v1/tuning/loop/$jid/sync-eval" | head -c 300
  echo
fi
