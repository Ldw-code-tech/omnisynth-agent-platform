# =============================================================================
# 万象智合 OmniSynth 前端门户镜像（v2.1.0+）
# -----------------------------------------------------------------------------
# 多阶段构建：Node 编译 Vite 产物，Nginx 提供静态页面并反向代理 /api 到后端。
# 服务器上只需 Docker，无需预装 Node/npm。
# =============================================================================
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY . .
RUN npm run build

FROM nginx:1.27-alpine
COPY --from=build /app/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1/ || exit 1
