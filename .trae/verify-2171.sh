#!/usr/bin/env bash
# v2.17.1 验收：健康 / 版本 / 删除接口权限 / 附件对话
B=http://127.0.0.1:8081

echo "=== 后端健康 ==="
curl -s -o /dev/null -w 'health=%{http_code}\n' $B/actuator/health
curl -s $B/actuator/health | head -c 120; echo

echo "=== 未登录删除（应 401） ==="
curl -s -o /dev/null -w 'anon_delete=%{http_code}\n' -X DELETE $B/api/v1/agents/not-exist

tok=$(curl -s -X POST $B/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"account":"liudong","password":"Omni@2026"}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
H="Authorization: Bearer $tok"
echo "=== 登录 ==="
[ -n "$tok" ] && echo "登录成功 token 长度=${#tok}" || { echo "登录失败"; exit 1; }

echo "=== 删除不存在的智能体（应 404） ==="
curl -s -X DELETE "$B/api/v1/agents/no-such-agent" -H "$H" | head -c 200; echo

echo "=== 创建草稿 → 删除（应成功） ==="
created=$(curl -s -X POST $B/api/v1/agents -H "$H" -H 'Content-Type: application/json' \
  -d '{"name":"验收-待删草稿","domain":"办公","description":"验收用临时对象","systemPrompt":"你是验收助手","model":"qwen-plus"}')
aid=$(echo "$created" | sed -n 's/.*"id":"\([^"]*\)".*/\1/p')
echo "id=$aid status=$(echo "$created" | sed -n 's/.*"status":"\([^"]*\)".*/\1/p')"
if [ -n "$aid" ]; then
  curl -s -o /dev/null -w 'delete=%{http_code}\n' -X DELETE "$B/api/v1/agents/$aid" -H "$H"
  curl -s -o /dev/null -w 'after=%{http_code}\n' "$B/api/v1/agents/$aid" -H "$H"
fi

echo "=== 版本号 ==="
cd /opt/omnisynth
grep -m1 -o '<version>2\.17\.[0-9]*</version>' omnisynth-server/pom.xml
grep -m1 '"version"' omnisynth-portal/package.json
git describe --tags

echo "=== 门户 ==="
curl -s -o /dev/null -w 'portal=%{http_code}\n' http://127.0.0.1:8080/
