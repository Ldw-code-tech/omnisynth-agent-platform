package com.omnisynth.developer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DevAppRepository extends JpaRepository<DevAppEntity, String> {

    List<DevAppEntity> findByOwnerOrderByUpdatedAtDesc(String owner);

    Optional<DevAppEntity> findByIdAndOwner(String id, String owner);
}
