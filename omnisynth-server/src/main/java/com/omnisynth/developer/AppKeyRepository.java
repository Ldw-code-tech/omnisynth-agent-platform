package com.omnisynth.developer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AppKeyRepository extends JpaRepository<AppKeyEntity, String> {

    List<AppKeyEntity> findByAppIdOrderByCreatedAtDesc(String appId);

    Optional<AppKeyEntity> findByPrefix(String prefix);

    void deleteByAppId(String appId);
}
