package com.omnisynth.mcp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * MCP 工具导入任务仓储。
 */
public interface McpImportJobRepository extends JpaRepository<McpImportJobEntity, String> {

    /** 全部导入任务，按更新时间倒序 */
    List<McpImportJobEntity> findAllByOrderByUpdatedAtDesc();
}
