package com.omnisynth.system;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DepartmentRepository extends JpaRepository<DepartmentEntity, String> {

    List<DepartmentEntity> findAllByOrderBySortAsc();

    boolean existsByParentId(String parentId);
}
