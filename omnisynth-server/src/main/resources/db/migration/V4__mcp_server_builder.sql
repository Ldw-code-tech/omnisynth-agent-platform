-- MCP Server 构建器项目：工具定义、评审状态与网关注册关联
CREATE TABLE IF NOT EXISTS os_mcp_project (
    id                  VARCHAR(64)  NOT NULL PRIMARY KEY,
    name                VARCHAR(120) NOT NULL,
    serverName          VARCHAR(120) NOT NULL,
    language            VARCHAR(20)  NOT NULL,
    transport           VARCHAR(20)  NOT NULL,
    description         VARCHAR(300),
    toolsJson           TEXT,
    status              VARCHAR(20)  NOT NULL,
    registeredServiceId VARCHAR(64),
    owner               VARCHAR(40),
    tenantId            VARCHAR(40),
    createdAt           TIMESTAMP    NOT NULL,
    updatedAt           TIMESTAMP    NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_mcp_project_tenant ON os_mcp_project (tenantId);
CREATE INDEX IF NOT EXISTS idx_mcp_project_status ON os_mcp_project (status);
