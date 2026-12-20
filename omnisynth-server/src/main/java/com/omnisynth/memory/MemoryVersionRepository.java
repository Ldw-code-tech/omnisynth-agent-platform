package com.omnisynth.memory;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MemoryVersionRepository extends JpaRepository<MemoryVersionEntity, String> {

    List<MemoryVersionEntity> findByUserIdAndTenantIdOrderByBuiltinDescCreatedAtAsc(String userId, String tenantId);

    Optional<MemoryVersionEntity> findByIdAndTenantId(String id, String tenantId);

    Optional<MemoryVersionEntity> findByUserIdAndTenantIdAndActiveTrue(String userId, String tenantId);

    List<MemoryVersionEntity> findByUserIdAndTenantIdAndActiveTrueOrderByBuiltinDescCreatedAtAsc(String userId,
                                                                                                String tenantId);
}
