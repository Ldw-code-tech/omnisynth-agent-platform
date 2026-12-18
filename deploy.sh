#!/usr/bin/env bash
# =============================================================================
# OmniSynth 服务器部署 / 版本更新脚本
# -----------------------------------------------------------------------------
# 用法：
#   ./deploy.sh                 # 使用 .env 中的 VERSION
#   ./deploy.sh v2.5.0          # 切换到指定版本 tag
#
# 流程：同步源码 → 准备 .env → 从 GHCR 拉取版本镜像 → 重启服务
# 镜像只从 CI 产物拉取，不再本机构建：本地构建会导致"服务器在跑新代码、
# 但 GHCR 里没有对应镜像"的假象，后续换机或扩容时拉不到版本。
# 需临时本地构建时显式指定 ALLOW_LOCAL_BUILD=1。
# =============================================================================
set -euo pipefail

APP_DIR="${APP_DIR:-/opt/omnisynth}"
cd "$APP_DIR"

VERSION="${1:-$(grep -E '^VERSION=' .env 2>/dev/null | head -n1 | cut -d= -f2 || true)}"
VERSION="${VERSION:-v2.1.0}"

# 1. 同步源码（若目录是 git 仓库）
if [ -d .git ]; then
  echo "[1/5] 同步源码到 main ..."
  # 服务器无法访问 GitHub，统一走 Gitee 远端
  REMOTE=gitee
  git remote get-url "$REMOTE" >/dev/null 2>&1 || REMOTE=origin
  git fetch "$REMOTE" main --prune || echo "警告：git fetch 失败，继续使用现有代码"
  git reset --hard FETCH_HEAD || echo "警告：git reset 失败，继续使用现有代码"
else
  echo "[1/5] 当前目录非 git 仓库，跳过源码同步"
fi

# 2. 准备环境变量文件（仅首次生成随机密钥）
echo "[2/5] 检查 .env ..."
if [ ! -f .env ]; then
  cp .env.example .env
  set_env() {
    key="$1"; value="$2"
    if grep -q "^${key}=" .env; then
      sed -i "s|^${key}=.*|${key}=${value}|" .env
    else
      echo "${key}=${value}" >> .env
    fi
  }
  set_env MYSQL_ROOT_PASSWORD "$(openssl rand -hex 24)"
  set_env MYSQL_PASSWORD "$(openssl rand -hex 24)"
  set_env OMNI_JWT_SECRET "$(openssl rand -hex 32)"
  echo "已生成 .env（随机数据库密码与 JWT 密钥）"
fi

if grep -q '^VERSION=' .env; then
  sed -i "s|^VERSION=.*|VERSION=${VERSION}|" .env
else
  echo "VERSION=${VERSION}" >> .env
fi
export VERSION

# 3. 从 GHCR 拉取版本镜像；镜像缺失直接失败，不静默本地构建
echo "[3/5] 拉取镜像 ${VERSION} ..."
if ! docker compose pull backend portal; then
  if [ "${ALLOW_LOCAL_BUILD:-0}" = "1" ]; then
    echo "GHCR 拉取失败，已显式允许本地构建"
    docker compose -f docker-compose.yml -f docker-compose.build.yml build backend portal
  else
    echo "错误：GHCR 中不存在 ${VERSION} 镜像。" >&2
    echo "  请先让 CI 构建该版本（推送 v* tag 或手动触发 workflow_dispatch），" >&2
    echo "  确需本机构建请执行：ALLOW_LOCAL_BUILD=1 ./deploy.sh ${VERSION}" >&2
    exit 1
  fi
fi

# 4. 启动 / 滚动更新
echo "[4/5] 启动服务 ..."
docker compose up -d --remove-orphans

# 5. 状态检查
echo "[5/5] 当前状态："
docker compose ps
echo "门户地址：http://$(hostname -I | awk '{print $1}'):$(grep -E '^PORTAL_PORT=' .env | cut -d= -f2 | head -n1)"
echo "完成：${VERSION}"
