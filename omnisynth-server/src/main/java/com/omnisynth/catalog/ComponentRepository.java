package com.omnisynth.catalog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ComponentRepository extends JpaRepository<ComponentEntity, String> {

    List<ComponentEntity> findAllByOrderByUpdatedAtDesc();

    boolean existsByName(String name);
}
