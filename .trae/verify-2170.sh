#!/bin/bash
set -u
cd /opt/omnisynth || exit 1

echo "=== 1. 容器状态 ==="
docker ps --format '{{.Names}}\t{{.Status}}\t{{.Image}}' | grep omnisynth

echo
echo "=== 2. 后端健康 ==="
for i in $(seq 1 40); do
  code=$(curl -s -o /tmp/health.txt -w '%{http_code}' http://127.0.0.1:8081/actuator/health 2>/dev/null)
  if [ "$code" = "200" ]; then
    echo "health 200: $(cat /tmp/health.txt | head -c 200)"
    break
  fi
  sleep 6
done
[ "$code" = "200" ] || echo "后端健康检查未通过，最后状态码=$code"

echo
echo "=== 3. Flyway 迁移（V31/V32） ==="
p=$(grep '^MYSQL_ROOT_PASSWORD=' .env | cut -d= -f2-)
docker exec -e MYSQL_PWD="$p" omnisynth-mysql mysql -uroot -N -e \
  "select version, description, success from omnisynth.flyway_schema_history where version in ('31','32');"

echo
echo "=== 4. 新表 / 新列 ==="
docker exec -e MYSQL_PWD="$p" omnisynth-mysql mysql -uroot -N -e \
  "select table_name from information_schema.tables where table_schema='omnisynth' and table_name in ('os_connector','os_connector_auth');"
docker exec -e MYSQL_PWD="$p" omnisynth-mysql mysql -uroot -N -e \
  "select column_name from information_schema.columns where table_schema='omnisynth' and table_name='os_tuning_finetune_job' and column_name='agent_id';"

echo
echo "=== 5. 门户首页 ==="
curl -s -o /dev/null -w 'portal=%{http_code}\n' http://127.0.0.1:8080/

echo
echo "=== 6. OpenAPI 规范（免登录） ==="
curl -s http://127.0.0.1:8081/api/v1/openapi/spec | head -c 220
echo
