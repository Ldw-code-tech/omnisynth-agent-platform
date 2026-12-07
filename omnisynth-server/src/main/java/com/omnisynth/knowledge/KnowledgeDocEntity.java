package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 知识库文档（P2-B）。
 *
 * <p>演示环境以纯文本 / Markdown 内容入库：上传后立即切分为切片并落库，
 * 状态直接置为「已完成」。接入对象存储与异步解析队列后，
 * 这里会先写「处理中」，再由解析任务回写切片数。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_doc")
public class KnowledgeDocEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String kbId;

    /** 原始文件名，检索结果用于展示引用来源 */
    @Column(nullable = false, length = 200)
    private String fileName;

    /** 文件类型：txt / md / pdf / docx 等 */
    @Column(length = 20)
    private String fileType;

    /** 文件大小（字节）：文本内容按 UTF-8 计算 */
    private long sizeBytes;

    /** 解析状态：已完成 / 处理中 / 失败 */
    @Column(nullable = false, length = 12)
    private String status = "已完成";

    /** 切片数量 */
    private int chunks;

    /** 解析失败原因：仅在状态为「失败」时展示，便于运营人员定位问题 */
    @Column(length = 300)
    private String errorMessage;

    private LocalDateTime uploadedAt;
}
