package com.omnisynth.system;

import com.omnisynth.common.Ids;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 部门树种子数据：仅在空库时写入，避免覆盖企业后续维护的组织结构。
 */
@Component
public class DepartmentSeeder implements ApplicationRunner {

    private final DepartmentRepository repository;

    public DepartmentSeeder(DepartmentRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (repository.count() > 0) {
            return;
        }
        DepartmentEntity tech = create("平台研发部", null, 1);
        create("智能体平台组", tech.getId(), 1);
        create("数据治理组", tech.getId(), 2);
        DepartmentEntity ops = create("业务运营部", null, 2);
        create("客户成功组", ops.getId(), 1);
        create("市场增长组", ops.getId(), 2);
        create("职能中心", null, 3);
        create("财务部", null, 4);
        create("法务合规部", null, 5);
    }

    private DepartmentEntity create(String name, String parentId, int sort) {
        DepartmentEntity entity = new DepartmentEntity();
        entity.setId(Ids.next("dept"));
        entity.setName(name);
        entity.setParentId(parentId);
        entity.setSort(sort);
        entity.setCreatedAt(LocalDateTime.now());
        repository.save(entity);
        return entity;
    }
}
