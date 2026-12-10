#!/usr/bin/env bash
# =============================================================================
# OmniSynth 服务器部署 / 版本更新脚本
# -----------------------------------------------------------------------------
# 用法：
#   ./deploy.sh                 # 使用 .env 中的 VERSION（默认 v2.1.0）
#   ./deploy.sh v2.2.0          # 切换到指定版本 tag
#
# 流程：拉取最新代码 → 准备 .env → 优先从 GHCR 拉取镜像 → 失败则本地构建 → 重启服务
# =============================================================================
set -euo pipefail

APP_DIR="${APP_DIR:-/opt/omnisynth}"
cd "$APP_DIR"

VERSION="${1:-$(grep -E '^VERSION=' .env 2>/dev/null | head -n1 | cut -d= -f2 || true)}"
VERSION="${VERSION:-v2.1.0}"

# 1. 同步源码（若目录是 git 仓库）
if [ -d .git ]; then
  echo "[1/5] 同步源码到 main ..."
  git fetch origin main --prune || echo "警告：git fetch 失败，继续使用现有代码"
  git checkout -f main || true
  git pull --ff-only origin main || echo "警告：git pull 失败，继续使用现有代码"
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

# 3. 优先从 GHCR 拉取版本镜像；不可用时回退到本机构建
echo "[3/5] 获取镜像 ${VERSION} ..."
if ! docker compose pull backend portal; then
  echo "GHCR 拉取失败，改为本地构建（需服务器可访问 Maven/Node 基础镜像）"
  docker compose build backend portal
fi

# 4. 启动 / 滚动更新
echo "[4/5] 启动服务 ..."
docker compose up -d --remove-orphans

# 5. 状态检查
echo "[5/5] 当前状态："
docker compose ps
echo "门户地址：http://$(hostname -I | awk '{print $1}'):$(grep -E '^PORTAL_PORT=' .env | cut -d= -f2 | head -n1)"
echo "完成：${VERSION}"
