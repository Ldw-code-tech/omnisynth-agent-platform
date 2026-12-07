package com.omnisynth.mcp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * MCP 工具仓储。
 */
public interface McpToolRepository extends JpaRepository<McpToolEntity, String> {

    /** 按服务列出工具 */
    List<McpToolEntity> findByServiceIdOrderByNameAsc(String serviceId);

    /** 精确定位工具：服务 + 工具名 */
    Optional<McpToolEntity> findByServiceIdAndName(String serviceId, String name);

    long countByServiceId(String serviceId);

    /** 删除服务时级联清理工具 */
    void deleteByServiceId(String serviceId);
}
