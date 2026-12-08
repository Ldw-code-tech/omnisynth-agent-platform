package com.omnisynth.system;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 部门树节点：用于账号归属、数据可见范围与审批路由。
 */
@Getter
@Setter
@Entity
@Table(name = "os_department")
public class DepartmentEntity {

    @Id
    @Column(length = 40)
    private String id;

    @Column(nullable = false, length = 80)
    private String name;

    /** 上级部门 ID；根节点为空 */
    @Column(length = 40)
    private String parentId;

    private int sort;

    private LocalDateTime createdAt;
}
