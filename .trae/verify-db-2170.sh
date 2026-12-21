#!/usr/bin/env bash
p=$(grep '^MYSQL_ROOT_PASSWORD=' /opt/omnisynth/.env | cut -d= -f2-)
echo "=== 清理验收任务 ==="
docker exec -e MYSQL_PWD="$p" omnisynth-mysql mysql -uroot -N -e \
  "DELETE FROM omnisynth.os_tuning_finetune_job WHERE name='验收-客服话术微调'; SELECT ROW_COUNT();"

echo "=== 关键表结构确认 ==="
docker exec -e MYSQL_PWD="$p" omnisynth-mysql mysql -uroot -N -e \
  "SELECT 'finetune.agent_id', COUNT(*) FROM information_schema.columns WHERE table_schema='omnisynth' AND table_name='os_tuning_finetune_job' AND column_name='agent_id';
   SELECT 'os_connector', COUNT(*) FROM information_schema.tables WHERE table_schema='omnisynth' AND table_name='os_connector';
   SELECT 'os_connector_auth', COUNT(*) FROM information_schema.tables WHERE table_schema='omnisynth' AND table_name='os_connector_auth';"

echo "=== Flyway 版本 ==="
docker exec -e MYSQL_PWD="$p" omnisynth-mysql mysql -uroot -N -e \
  "SELECT version, success FROM omnisynth.flyway_schema_history WHERE version IN ('30','31','32') ORDER BY installed_rank;"
