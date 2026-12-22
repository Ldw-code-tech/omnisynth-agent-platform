# =============================================================================
# 万象智合 OmniSynth · 沙箱基础镜像
# -----------------------------------------------------------------------------
# 智能体 code_run 工具的真实执行环境。设计约束：
#   1. 非 root 运行（uid 10001），即使容器逃逸也不能直接取得宿主 root；
#   2. 常驻进程由平台以 `trap 'exit 0' TERM; while :; do sleep 30; done` 覆盖，
#      本镜像的 CMD 仅作为 docker run 手动调试时的默认值；
#   3. 只装脚本类常用运行时，不装 gcc/网络调试工具，缩小攻击面与镜像体积；
#   4. /workspace 为工作空间挂载点，平台会 bind 到此目录。
# =============================================================================
FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    LANG=C.UTF-8 \
    TZ=Asia/Shanghai

# 脚本类常用工具：文本处理、网络取数、压缩、JSON/表格处理
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        bash coreutils curl ca-certificates jq \
        zip unzip tar gzip \
        git \
    && rm -rf /var/lib/apt/lists/* \
    && pip install --no-cache-dir requests pandas openpyxl \
    && useradd --create-home --uid 10001 --shell /bin/bash sandbox

WORKDIR /workspace
RUN mkdir -p /workspace && chown -R 10001:10001 /workspace

USER 10001

# 常驻模式：平台创建容器后会以同名 Cmd 覆盖，这里保持一致的默认行为
CMD ["sh", "-c", "trap 'exit 0' TERM; while :; do sleep 30; done"]
