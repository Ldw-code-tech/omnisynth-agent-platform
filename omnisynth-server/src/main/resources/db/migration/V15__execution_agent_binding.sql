-- 任务绑定智能体（T-M3-01）：任务规划与执行时注入智能体的角色定位、绑定知识库与 MCP 工具
-- agent_id 为空表示不绑定，沿用平台通用规划行为，完全向下兼容
ALTER TABLE os_execution
    ADD COLUMN agent_id VARCHAR(64) NULL COMMENT '绑定的智能体 ID（空表示平台通用规划）';
