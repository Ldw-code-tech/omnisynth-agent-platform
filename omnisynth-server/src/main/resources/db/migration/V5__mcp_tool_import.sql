-- MCP 工具导入任务：仓库解析记录与导入结果留痕
CREATE TABLE IF NOT EXISTS os_mcp_import_job (
    id                 VARCHAR(64)  NOT NULL PRIMARY KEY,
    repoUrl            VARCHAR(500) NOT NULL,
    repoType           VARCHAR(20),
    owner              VARCHAR(120),
    repo               VARCHAR(120),
    branch             VARCHAR(120),
    status             VARCHAR(20)  NOT NULL,
    parseMode          VARCHAR(20),
    summary            VARCHAR(500),
    resultJson         TEXT,
    error              VARCHAR(500),
    filesAnalyzed      INT          NOT NULL DEFAULT 0,
    importedServiceId  VARCHAR(64),
    importedToolCount  INT          NOT NULL DEFAULT 0,
    ownerActor         VARCHAR(40),
    tenantId           VARCHAR(40),
    createdAt          TIMESTAMP    NOT NULL,
    updatedAt          TIMESTAMP    NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_mcp_import_tenant ON os_mcp_import_job (tenantId);
CREATE INDEX IF NOT EXISTS idx_mcp_import_status ON os_mcp_import_job (status);
