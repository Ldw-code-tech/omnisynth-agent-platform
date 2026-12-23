-- =====================================================================
-- V11__sandbox_workspace_tables.sql
-- 用途：二期批次一 · M1 执行沙箱与工作空间文件中心（T-M1-01）
--
-- 一、新建三张表：
--     os_sandbox         —— 执行沙箱实例（分配 / 状态机 / 资源限额 / 回收）
--     os_workspace       —— 工作空间目录（每用户或每项目一个，按租户隔离）
--     os_workspace_file  —— 工作空间文件（元数据，实体内容存 MinIO 或本地文件系统）
--
-- 二、兼容性（MySQL 8 与 H2 MySQL 模式）：
--     - 建表统一 CREATE TABLE IF NOT EXISTS ... ENGINE = InnoDB DEFAULT CHARSET = utf8mb4，
--       脚本可重复执行（T-M1-01 验收口径：建表脚本可重复执行、含索引）；
--     - 布尔列用 TINYINT(1) NOT NULL DEFAULT 0/1（H2 不支持 b'1' 位字面量），
--       与 V8 写法保持一致；
--     - 所有表均带 tenant_id 外键语义列（不建物理外键，沿用一期约定：
--       跨租户校验在服务层完成，避免级联删除与迁移顺序耦合）；
--     - deleted 采用软删除标记，保证沙箱回收、文件删除后可追溯，不做物理 DELETE。
-- =====================================================================

-- ---------------------------------------------------------------------
-- 执行沙箱实例（SandboxEntity）
--   一次「分配 → 连接 → 运行 → 回收」的完整生命周期记录。
--   运行时标识（namespace/podName/containerId）用于回收与重建，
--   资源限额落列便于超限巡检与审计。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_sandbox (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL,
    user_id VARCHAR(40) NOT NULL,
    -- 所属工作空间：沙箱内的数据卷挂载到该工作空间目录，回收后数据不丢
    workspace_id VARCHAR(64),
    -- 关联任务/工作流执行 ID（可空，独立调试沙箱不绑定执行）
    execution_id VARCHAR(64),
    -- 运行时形态：K8S（K8s Job + gVisor）/ DOCKER（无 K8s 时的降级形态）/ LOCAL（纯本地进程占位）
    runtime VARCHAR(10) NOT NULL DEFAULT 'DOCKER',
    -- 是否处于降级形态（1 表示当前环境无 K8s，走 Docker/本地降级）
    degraded TINYINT(1) NOT NULL DEFAULT 0,
    -- 状态机：QUEUING 排队中 / CONNECTING 连接中 / RUNNING 运行中 / RECYCLED 已回收 / FAILED 失败
    status VARCHAR(12) NOT NULL DEFAULT 'QUEUING',
    -- 镜像（含 gVisor runtimeClass 说明）
    image VARCHAR(200),
    namespace VARCHAR(80),
    pod_name VARCHAR(120),
    container_id VARCHAR(120),
    -- 资源限额：核数（单位 0.1 核，避免小数精度问题；如 1000 = 1 核）
    cpu_milli INT NOT NULL DEFAULT 1000,
    -- 内存限额（MB）
    memory_mb INT NOT NULL DEFAULT 2048,
    -- 磁盘限额（MB）
    disk_mb INT NOT NULL DEFAULT 1024,
    -- 单次运行最长时长（分钟），到期强制回收
    max_minutes INT NOT NULL DEFAULT 60,
    -- 出口网络策略 JSON：{mode, allowHosts, blockPrivate, blockedPorts}
    network_policy_json TEXT,
    -- 最近一次状态变更说明（失败原因、回收原因、降级说明）
    status_message VARCHAR(300),
    -- 已使用的时长（秒），用于超限巡检与计费
    used_seconds BIGINT NOT NULL DEFAULT 0,
    -- 最近心跳时间：空闲超时回收据此判断
    last_active_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    -- 回收时间与重试次数（异常恢复场景）
    recycled_at DATETIME(6),
    recover_count INT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_sandbox_tenant_user (tenant_id, user_id),
    KEY idx_sandbox_status (status),
    KEY idx_sandbox_workspace (workspace_id),
    KEY idx_sandbox_last_active (last_active_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 工作空间目录（WorkspaceEntity）
--   每用户/项目一个目录，按租户隔离；物理内容由存储后端承载
--   （MinIO 未配置时降级本地文件系统，见 WorkspaceStorage）。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_workspace (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL,
    user_id VARCHAR(40) NOT NULL,
    -- 归属维度：USER 个人空间 / PROJECT 项目空间 / TASK 任务空间 / AGENT 智能体空间
    scope VARCHAR(10) NOT NULL DEFAULT 'USER',
    -- 归属对象 ID：scope=PROJECT 时为项目 ID，scope=TASK 时为执行 ID，USER 时同 user_id
    owner_id VARCHAR(64),
    name VARCHAR(120) NOT NULL,
    -- 存储后端：MINIO / LOCAL（未配置对象存储时降级本地文件系统）
    storage_backend VARCHAR(10) NOT NULL DEFAULT 'LOCAL',
    -- 对象存储桶 / 本地根路径前缀
    storage_prefix VARCHAR(200),
    -- 配额与用量（MB），超额上传被拒绝
    quota_mb INT NOT NULL DEFAULT 10240,
    used_mb INT NOT NULL DEFAULT 0,
    file_count INT NOT NULL DEFAULT 0,
    -- 默认工作空间标记：用户未指定时自动落到默认空间
    is_default TINYINT(1) NOT NULL DEFAULT 0,
    deleted TINYINT(1) NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_workspace_tenant_owner_name (tenant_id, owner_id, name, deleted),
    KEY idx_workspace_tenant_user (tenant_id, user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 工作空间文件（WorkspaceFileEntity）
--   仅存元数据，文件实体存存储后端；path 为工作空间内相对路径（以 / 开头）。
--   parent_path 冗余存储便于面包屑与同层列表查询。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_workspace_file (
    id VARCHAR(64) NOT NULL,
    workspace_id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL,
    user_id VARCHAR(40) NOT NULL,
    -- 父目录相对路径：根目录为 "/"
    parent_path VARCHAR(500) NOT NULL DEFAULT '/',
    -- 文件或目录名（不含路径）
    name VARCHAR(200) NOT NULL,
    -- 完整相对路径，如 /报告/2026-12.pdf
    path VARCHAR(600) NOT NULL,
    -- FILE 文件 / DIR 目录
    entry_type VARCHAR(6) NOT NULL DEFAULT 'FILE',
    -- 扩展名（小写，不含点）
    ext VARCHAR(40),
    -- MIME 类型，前端据此选择预览组件
    mime_type VARCHAR(80),
    size_bytes BIGINT NOT NULL DEFAULT 0,
    -- 存储后端对象键（MinIO objectKey 或本地相对路径）
    storage_key VARCHAR(600),
    -- 内容校验：SHA-256（完整性检查、秒传去重）+ ETag
    checksum VARCHAR(64),
    etag VARCHAR(80),
    -- 来源：UPLOAD 用户上传 / TASK_OUTPUT 任务产物 / KB_IMPORT 知识库入库 / AGENT 智能体生成
    source VARCHAR(16) NOT NULL DEFAULT 'UPLOAD',
    -- 关联对象 ID（如产物所属执行 ID、入库来源文档 ID）
    source_ref VARCHAR(64),
    -- 是否被 @文件 引用标记（便于前端高亮）
    referenced TINYINT(1) NOT NULL DEFAULT 0,
    deleted TINYINT(1) NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_workspace_file_path (workspace_id, path),
    KEY idx_workspace_file_parent (workspace_id, parent_path),
    KEY idx_workspace_file_tenant (tenant_id),
    KEY idx_workspace_file_source (source, source_ref)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
