package com.omnisynth.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 项目智能体池成员。
 *
 * <p>只保存 agentId 外键与角色职责，真实提示词/模型/工具/知识库从 os_agent 读取，
 * 避免双写漂移。avatar* 字段描述卡通 IP 形象编码，前端按 series+shape 渲染内联 SVG。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_dispatch_project_agent")
public class DispatchProjectAgentEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 64)
    private String projectId;

    /** 广场上架智能体 ID */
    @Column(nullable = false, length = 64)
    private String agentId;

    /** 分工角色，如 主管 / 执行 / 审核 */
    @Column(nullable = false, length = 80)
    private String roleName;

    @Column(length = 500)
    private String responsibility;

    /** active / removed */
    @Column(nullable = false, length = 20)
    private String status = "active";

    /** IP 系列编码，默认极地小队 */
    @Column(nullable = false, length = 40)
    private String avatarSeries = "polar";

    /** 形象编码：penguin / bear / seal / fox / owl / rabbit */
    @Column(nullable = false, length = 40)
    private String avatarShape = "penguin";

    /** 配色编码，供前端调色板派生 */
    @Column(length = 40)
    private String avatarPalette;

    /** 形象微调种子 */
    @Column(nullable = false)
    private int avatarSeed;

    /** 形象描述内容哈希，便于缓存与扩展 */
    @Column(length = 64)
    private String avatarHash;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;
}
