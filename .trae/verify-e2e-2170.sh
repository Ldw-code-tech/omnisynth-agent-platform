#!/usr/bin/env bash
# v2.17.0 端到端验收探测：M13 微调提交 → 闭环四步 → 回流样本同步评测用例
B=http://127.0.0.1:8081
tok=$(curl -s -X POST $B/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"account":"liudong","password":"Omni@2026"}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
H="Authorization: Bearer $tok"

echo "=== 新建微调任务（关联智能体 agt-verify-01） ==="
job=$(curl -s -X POST $B/api/v1/tuning/finetune -H "$H" -H 'Content-Type: application/json' \
  -d '{"name":"验收-客服话术微调","baseModel":"qwen2.5-7b-instruct","sampleScope":"数据集d1","trainingParams":"{\"epochs\":3}","agentId":"agt-verify-01"}')
echo "$job" | head -c 400; echo
jid=$(echo "$job" | sed -n 's/.*"id":"\([^"]*\)".*/\1/p')
echo "jobId=$jid"

echo "=== 闭环追踪 ==="
curl -s "$B/api/v1/tuning/loop/$jid" -H "$H" | head -c 600; echo

echo "=== 回流样本同步为评测用例 ==="
curl -s -X POST "$B/api/v1/tuning/loop/$jid/sync-eval" -H "$H" | head -c 300; echo

echo "=== 同步平台进度 ==="
curl -s -X POST "$B/api/v1/tuning/finetune/$jid/sync" -H "$H" | head -c 300; echo

echo "=== 评测用例总数 ==="
curl -s "$B/api/v1/eval/cases?page=1&size=1" -H "$H" | head -c 250; echo

echo "=== 门户首页 ==="
curl -s -o /dev/null -w 'portal=%{http_code}\n' http://127.0.0.1:8080/
