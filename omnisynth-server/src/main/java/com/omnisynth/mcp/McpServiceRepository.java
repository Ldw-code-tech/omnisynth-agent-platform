package com.omnisynth.mcp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * MCP 服务仓储。
 */
public interface McpServiceRepository extends JpaRepository<McpServiceEntity, String> {

    /** 列表按更新时间倒序 */
    List<McpServiceEntity> findAllByOrderByUpdatedAtDesc();

    /** 按编码查询：工作流 tool 节点通过编码引用服务 */
    Optional<McpServiceEntity> findByCode(String code);

    boolean existsByName(String name);
}
