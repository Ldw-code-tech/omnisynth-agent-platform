package com.omnisynth.memory;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MemoryItemRepository extends JpaRepository<MemoryItemEntity, String> {

    List<MemoryItemEntity> findByVersionIdAndTenantIdOrderByImportanceDescCreatedAtAsc(String versionId,
                                                                                       String tenantId);

    List<MemoryItemEntity> findByVersionIdAndTenantIdAndStatusOrderByImportanceDescCreatedAtAsc(
            String versionId, String tenantId, String status);

    List<MemoryItemEntity> findByUserIdAndTenantIdOrderByCreatedAtDesc(String userId, String tenantId);

    Optional<MemoryItemEntity> findByIdAndTenantId(String id, String tenantId);

    List<MemoryItemEntity> findByVersionId(String versionId);

    long countByUserIdAndTenantId(String userId, String tenantId);

    /** 同版本内按正文摘要查重：content 过长无法直接建唯一索引，故用 content_hash */
    Optional<MemoryItemEntity> findByVersionIdAndContentHash(String versionId, String contentHash);
}
