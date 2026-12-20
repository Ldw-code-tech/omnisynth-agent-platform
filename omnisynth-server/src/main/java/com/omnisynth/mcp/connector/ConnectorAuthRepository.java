package com.omnisynth.mcp.connector;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 连接器授权仓储（M8 / T-M8-01） */
public interface ConnectorAuthRepository extends JpaRepository<ConnectorAuthEntity, String> {

    Optional<ConnectorAuthEntity> findByTenantIdAndConnectorIdAndOwnerAndScopeType(
            String tenantId, String connectorId, String owner, String scopeType);

    Optional<ConnectorAuthEntity> findByTenantIdAndConnectorIdAndScopeTypeAndScopeId(
            String tenantId, String connectorId, String scopeType, String scopeId);

    Optional<ConnectorAuthEntity> findByOauthState(String oauthState);

    List<ConnectorAuthEntity> findByTenantIdAndOwnerOrderByUpdatedAtDesc(String tenantId, String owner);

    List<ConnectorAuthEntity> findByTenantIdAndConnectorId(String tenantId, String connectorId);
}
