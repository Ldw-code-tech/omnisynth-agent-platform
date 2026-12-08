package com.omnisynth.developer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DevUsageRepository extends JpaRepository<DevUsageEntity, String> {

    List<DevUsageEntity> findByAppIdOrderByPeriodDesc(String appId);

    Optional<DevUsageEntity> findByAppIdAndKeyIdAndPeriod(String appId, String keyId, String period);

    void deleteByAppId(String appId);
}
