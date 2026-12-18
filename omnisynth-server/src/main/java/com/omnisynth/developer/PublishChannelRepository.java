package com.omnisynth.developer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 发布渠道仓储。
 */
public interface PublishChannelRepository extends JpaRepository<PublishChannelEntity, String> {

    List<PublishChannelEntity> findByOwnerOrderByUpdatedAtDesc(String owner);

    List<PublishChannelEntity> findAllByOrderByUpdatedAtDesc();

    List<PublishChannelEntity> findByAppIdOrderByUpdatedAtDesc(String appId);

    Optional<PublishChannelEntity> findByIdAndOwner(String id, String owner);

    void deleteByAppId(String appId);
}
