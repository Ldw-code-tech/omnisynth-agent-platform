-- V33: 回填历史执行节点的 tokens 空值
-- 背景：V20 为 os_execution_node 新增 prompt_tokens / completion_tokens（BIGINT NULL），
--       M10 之前执行的 269 条历史节点这两个字段为 NULL。
--       实体若以基本类型 long 读取会抛异常，导致任务列表接口整体 500。
-- 处理：① 历史 NULL 统一回填 0，与 entity 默认值语义一致；
--       ② 列改为 NOT NULL DEFAULT 0，防止后续新写入再产生 NULL。

UPDATE os_execution_node SET prompt_tokens = 0 WHERE prompt_tokens IS NULL;
UPDATE os_execution_node SET completion_tokens = 0 WHERE completion_tokens IS NULL;

ALTER TABLE os_execution_node
    MODIFY COLUMN prompt_tokens BIGINT NOT NULL DEFAULT 0 COMMENT '输入tokens';

ALTER TABLE os_execution_node
    MODIFY COLUMN completion_tokens BIGINT NOT NULL DEFAULT 0 COMMENT '输出tokens';
