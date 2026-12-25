package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 知识库文件夹（T-KB-06）。
 *
 * <p>树形结构用 parentId 表达，path 存「/一级/二级/三级」完整路径：
 * 列表展示与「3 层目录」验收直接读 path，移动/改名时按前缀批量刷新子孙路径。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_folder", indexes = {
        @Index(name = "idx_kb_folder_kb", columnList = "kbId"),
        @Index(name = "idx_kb_folder_parent", columnList = "parentId")
})
public class KnowledgeFolderEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String kbId;

    /** 父文件夹 ID，NULL 表示根目录 */
    @Column(length = 64)
    private String parentId;

    /** 完整路径：/一级/二级/三级 */
    @Column(nullable = false, length = 500)
    private String path;

    @Column(nullable = false, length = 200)
    private String name;

    /** 同级排序号，越小越靠前 */
    private int sortNo;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
