package com.omnisynth.developer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DevUsageRepository extends JpaRepository<DevUsageEntity, String> {

    List<DevUsageEntity> findByAppIdOrderByPeriodDesc(String appId);

    Optional<DevUsageEntity> findByAppIdAndKeyIdAndPeriod(String appId, String keyId, String period);

    /** 成本归因行（T-M10-04）：同一维度对象同一账期只累加，不重复建行 */
    Optional<DevUsageEntity> findByAppIdAndKeyIdAndPeriodAndDimension(
            String appId, String keyId, String period, String dimension);

    /** 按维度取某账期的全部归因行（对账与成本看板） */
    List<DevUsageEntity> findByPeriodAndDimension(String period, String dimension);

    void deleteByAppId(String appId);
}
