package com.omnisynth.square;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 场景包安装记录仓储。
 */
public interface SceneInstallRepository extends JpaRepository<SceneInstallEntity, String> {

    Optional<SceneInstallEntity> findByPackageIdAndOwner(String packageId, String owner);

    List<SceneInstallEntity> findByOwnerOrderByCreatedAtDesc(String owner);
}
