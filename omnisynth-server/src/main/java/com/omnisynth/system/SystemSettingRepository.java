package com.omnisynth.system;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 系统设置仓库：单行表，仅按固定主键读写。
 */
public interface SystemSettingRepository extends JpaRepository<SystemSettingEntity, String> {
}
