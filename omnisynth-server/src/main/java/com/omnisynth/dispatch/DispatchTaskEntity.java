package com.omnisynth.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 调度任务。
 *
 * <p>两种编排模式共用同一实体：</p>
 * <ul>
 *   <li>ROLE：任务直接指派给项目智能体或同事，按 dependsOnJson 依赖串行/并行；</li>
 *   <li>DAG：绑定已有工作流，工作流节点经 NodeBinding 映射到项目智能体。</li>
 * </ul>
 * 状态机：backlog/active → review → done，任意态可 blocked/cancelled，恢复回 active。
 */
@Getter
@Setter
@Entity
@Table(name = "os_dispatch_task")
public class DispatchTaskEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 64)
    private String projectId;

    /** 父任务 ID，支持拆解子任务 */
    @Column(length = 64)
    private String parentId;

    @Column(nullable = false, length = 200)
    private String title;

    /** 任务输入 JSON（自由格式） */
    @Column(columnDefinition = "TEXT")
    private String payloadJson;

    /** ROLE / DAG */
    @Column(nullable = false, length = 10)
    private String mode = "ROLE";

    /** USER / AGENT */
    @Column(nullable = false, length = 10)
    private String assigneeType = "AGENT";

    @Column(length = 64)
    private String assigneeId;

    @Column(length = 80)
    private String roleCode;

    /** 依赖任务 ID 数组 JSON */
    @Column(columnDefinition = "TEXT")
    private String dependsOnJson;

    /** backlog / active / review / blocked / done / cancelled */
    @Column(nullable = false, length = 20)
    private String status = "backlog";

    @Column(length = 64)
    private String workflowId;

    @Column(length = 64)
    private String executionId;

    @Column(length = 64)
    private String nodeId;

    /** 验收信息 JSON：{evidence, opinion, acceptedBy, acceptedAt} */
    @Column(columnDefinition = "TEXT")
    private String acceptJson;

    // -------------------------------------------------------------------------
    // T-M7-03：定时调度字段。与手动任务共用同一张表，scheduleType 为 NULL 即手动任务，
    // 存量数据天然兼容（数据一体约束，不新建并行表）
    // -------------------------------------------------------------------------

    /** CRON / INTERVAL / ONCE，NULL 表示手动任务 */
    @Column(length = 16)
    private String scheduleType;

    /** Cron 表达式，如 0 0 9 * * ? */
    @Column(length = 120)
    private String cronExpression;

    /** 固定间隔秒数 */
    private Long intervalSeconds;

    /** 一次性执行时间 */
    private LocalDateTime runAt;

    /** 调度开关，仅显式 true 时注册到 Quartz */
    @Column(columnDefinition = "boolean default false")
    private Boolean scheduleEnabled = false;

    /** 下次执行时间，由 Quartz 回写 */
    private LocalDateTime nextFireAt;

    /** 最近一次触发时间 */
    private LocalDateTime lastFireAt;

    /** 连续失败次数，用于指数退避与超上限停机 */
    @Column(nullable = false, columnDefinition = "int default 0")
    private Integer retryCount = 0;

    /** 运行时目标：WORKFLOW / SKILL / AGENT，复用既有 workflowId / skillId / assigneeId */
    @Column(length = 16, columnDefinition = "varchar(16) default 'AGENT'")
    private String targetType = "AGENT";

    /** 绑定的技能 ID，指向 os_component */
    @Column(length = 64)
    private String skillId;

    /** 目标工作空间，调度产物与手动执行落在同一工作空间 */
    @Column(length = 64)
    private String workspaceId;

    /** 调度时区 */
    @Column(length = 64, columnDefinition = "varchar(64) default 'Asia/Shanghai'")
    private String scheduleZone = "Asia/Shanghai";

    @Column(nullable = false, length = 40)
    private String createdBy;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;
}
