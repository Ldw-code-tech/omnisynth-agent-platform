package com.omnisynth.mcp.connector;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 连接器目录仓储（M8 / T-M8-06） */
public interface ConnectorRepository extends JpaRepository<ConnectorEntity, String> {

    List<ConnectorEntity> findByTenantIdOrderByCategoryAscNameAsc(String tenantId);

    Optional<ConnectorEntity> findByTenantIdAndCode(String tenantId, String code);

    List<ConnectorEntity> findByTenantIdAndCategory(String tenantId, String category);
}
