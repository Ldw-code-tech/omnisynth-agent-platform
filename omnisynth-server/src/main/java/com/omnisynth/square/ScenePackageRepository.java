package com.omnisynth.square;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 场景包仓储。
 */
public interface ScenePackageRepository extends JpaRepository<ScenePackageEntity, String> {

    List<ScenePackageEntity> findByStatusOrderByInstallsDesc(String status);

    List<ScenePackageEntity> findAllByOrderByInstallsDesc();

    List<ScenePackageEntity> findByOwnerOrderByUpdatedAtDesc(String owner);

    List<ScenePackageEntity> findByCategoryAndStatusOrderByInstallsDesc(String category, String status);
}
