package com.omnisynth.workspace;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 工作空间文件（M1 / T-M1-08）。
 *
 * <p>只存元数据，文件二进制存在存储后端。{@code path} 是工作空间内相对路径
 * （以 {@code /} 开头、用 {@code /} 分隔），保证同一工作空间内路径唯一。</p>
 *
 * <p>目录条目（entryType=DIR）与文件条目共用同一张表，
 * 以便面包屑、同层列表与移动/重命名操作统一处理。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_workspace_file")
public class WorkspaceFileEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String workspaceId;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 40)
    private String userId;

    /** 父目录相对路径，根目录为 "/" */
    @Column(nullable = false, length = 500)
    private String parentPath = "/";

    /** 名称（不含路径），同一目录下唯一 */
    @Column(nullable = false, length = 200)
    private String name;

    /** 完整相对路径，如 /报告/2026-12.pdf */
    @Column(nullable = false, length = 600)
    private String path;

    /** FILE 文件 / DIR 目录 */
    @Column(nullable = false, length = 6)
    private String entryType = "FILE";

    /** 扩展名（小写不带点），前端图标与预览类型判定 */
    @Column(length = 40)
    private String ext;

    @Column(length = 80)
    private String mimeType;

    @Column(nullable = false)
    private long sizeBytes = 0;

    /** 存储后端对象键（MinIO objectKey 或本地相对路径） */
    @Column(length = 600)
    private String storageKey;

    /** 内容 SHA-256，用于完整性检查与秒传去重 */
    @Column(length = 64)
    private String checksum;

    @Column(length = 80)
    private String etag;

    /**
     * 来源：UPLOAD 用户上传 / TASK_OUTPUT 任务产物 / KB_IMPORT 知识库入库 /
     * KB_COPY 知识库文档复制到工作空间 / AGENT 智能体生成。
     */
    @Column(nullable = false, length = 16)
    private String source = "UPLOAD";

    /** 关联对象 ID（产物所属执行 ID、入库来源文档 ID 等） */
    @Column(length = 64)
    private String sourceRef;

    /** 是否被 @文件 引用（前端高亮提示） */
    @Column(nullable = false)
    private boolean referenced = false;

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    /** 是否为目录 */
    public boolean directory() {
        return "DIR".equals(entryType);
    }
}
