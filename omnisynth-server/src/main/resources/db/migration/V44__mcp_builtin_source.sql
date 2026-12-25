-- T-KB-11 知识库 MCP Server：MCP 服务台账增加「来源」标识，用于区分平台内置服务与外部接入服务
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_mcp_service'
                 AND COLUMN_NAME = 'source') = 0,
    'ALTER TABLE os_mcp_service ADD COLUMN source VARCHAR(20) NOT NULL DEFAULT ''外部接入''',
    'DO 0');
PREPARE s FROM @ddl;
EXECUTE s;
DEALLOCATE PREPARE s;
