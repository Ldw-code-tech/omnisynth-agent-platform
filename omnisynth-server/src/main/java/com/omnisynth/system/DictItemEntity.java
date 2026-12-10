package com.omnisynth.system;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 字典项实体（系统管理 · 字典管理）。
 *
 * <p>隶属于某个字典类型（typeCode 与 {@link DictTypeEntity#code} 对应），
 * 同一类型下 value 唯一；label 为展示文案，value 为落库/传输的实际值。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_dict_item",
        uniqueConstraints = @UniqueConstraint(name = "uk_dict_item_type_value", columnNames = {"type_code", "item_value"}),
        indexes = @Index(name = "idx_dict_item_type", columnList = "type_code"))
public class DictItemEntity {

    /** 主键，格式 di_xxx */
    @Id
    @Column(length = 40)
    private String id;

    /** 所属字典类型编码 */
    @Column(name = "type_code", nullable = false, length = 60)
    private String typeCode;

    /** 展示文案（下拉框、标签等展示用） */
    @Column(name = "item_label", nullable = false, length = 60)
    private String label;

    /** 实际值（落库与接口传输用） */
    @Column(name = "item_value", nullable = false, length = 60)
    private String value;

    /** 排序值：数字越小越靠前 */
    @Column(nullable = false)
    private int sortOrder;

    /** 状态：启用 / 停用（停用项不出现在下拉选项中） */
    @Column(nullable = false, length = 10)
    private String status = "启用";

    /** 备注说明 */
    @Column(length = 200)
    private String description;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}
