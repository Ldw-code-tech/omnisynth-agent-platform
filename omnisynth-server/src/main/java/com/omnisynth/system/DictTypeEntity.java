package com.omnisynth.system;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 字典类型实体（系统管理 · 字典管理）。
 *
 * <p>一类字典对应一个业务枚举域（如「通知渠道」「审批状态」），字典项存放在
 * {@link DictItemEntity}。字典类型编码 code 全局唯一，供前端按编码拉取下拉选项，
 * 实现平台各处枚举文案的集中维护，避免散落在前端硬编码。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_dict_type")
public class DictTypeEntity {

    /** 主键，格式 dt_xxx */
    @Id
    @Column(length = 40)
    private String id;

    /** 字典类型编码：全局唯一，小写字母/数字/下划线，供接口按编码查询选项 */
    @Column(nullable = false, length = 60, unique = true)
    private String code;

    /** 字典类型名称（页面展示） */
    @Column(nullable = false, length = 60)
    private String name;

    /** 备注说明：描述该字典的使用场景 */
    @Column(length = 200)
    private String description;

    /** 状态：启用 / 停用（停用后选项接口不再返回） */
    @Column(nullable = false, length = 10)
    private String status = "启用";

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}
