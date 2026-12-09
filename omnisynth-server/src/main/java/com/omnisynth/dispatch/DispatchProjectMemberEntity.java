package com.omnisynth.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 项目组成员。
 *
 * <p>同租户内自由选择同事加入项目，owner 拥有全部权限，
 * member 可派发与处理任务，observer 只读。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_dispatch_project_member")
public class DispatchProjectMemberEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 64)
    private String projectId;

    /** 用户档案名（平台统一以 name 作为用户标识） */
    @Column(nullable = false, length = 40)
    private String userId;

    /** owner / member / observer */
    @Column(nullable = false, length = 20)
    private String role = "member";

    @Column(nullable = false)
    private LocalDateTime createdAt;
}
