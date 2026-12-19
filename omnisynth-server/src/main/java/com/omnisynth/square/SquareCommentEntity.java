package com.omnisynth.square;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 广场评论（T-M12-02）。
 *
 * <p>只支持两级：parentId 为空是主楼，指向主楼的是回复。
 * 开发者回复用 role = 开发者 + replyTo 记录被回复人，前端据此显示官方标识。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_square_comment")
public class SquareCommentEntity {

    public static final String ROLE_USER = "用户";
    public static final String ROLE_DEVELOPER = "开发者";
    public static final String STATUS_VISIBLE = "显示";
    public static final String STATUS_HIDDEN = "隐藏";

    @Id
    @Column(length = 64, nullable = false)
    private String id;

    @Column(name = "subject_type", length = 16, nullable = false)
    private String subjectType;

    @Column(name = "subject_id", length = 64, nullable = false)
    private String subjectId;

    /** 为空即主楼评论 */
    @Column(name = "parent_id", length = 64)
    private String parentId;

    @Column(length = 40, nullable = false)
    private String owner;

    @Column(length = 16, nullable = false)
    private String role = ROLE_USER;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String content;

    /** 被回复人，用于开发者回复时提示「回复 @某人」 */
    @Column(name = "reply_to", length = 40)
    private String replyTo;

    @Column(length = 16, nullable = false)
    private String status = STATUS_VISIBLE;

    @Column(name = "tenant_id", length = 40, nullable = false)
    private String tenantId = "t-1";

    @Column(name = "created_at")
    private LocalDateTime createdAt;
}
