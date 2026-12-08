package com.omnisynth.catalog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AtomRepository extends JpaRepository<AtomEntity, String> {

    List<AtomEntity> findAllByOrderByUpdatedAtDesc();

    boolean existsByName(String name);
}
