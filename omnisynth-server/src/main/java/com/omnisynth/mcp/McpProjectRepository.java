package com.omnisynth.mcp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** MCP Server 构建器项目仓储 */
public interface McpProjectRepository extends JpaRepository<McpProjectEntity, String> {

    List<McpProjectEntity> findAllByOrderByUpdatedAtDesc();

    boolean existsByName(String name);
}
