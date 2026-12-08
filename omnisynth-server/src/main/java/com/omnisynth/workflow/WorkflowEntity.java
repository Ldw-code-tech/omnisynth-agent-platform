package com.omnisynth.workflow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 工作流定义。
 *
 * <p>「流程即智能体」：工作流与智能体共用生命周期（草稿/待审核/灰度中/已上线/已下线）、
 * 分类目录与审计口径。画布节点与连线以 JSON 文本存储，保证前端 Vue Flow 模型
 * 可以直接导入导出，不需要为每种节点建表。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_workflow")
public class WorkflowEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 500)
    private String description;

    /** 业务域，与智能体分类目录同口径 */
    @Column(length = 80)
    private String domain;

    @Column(length = 40)
    private String owner;

    /** P0 / P1 / P2 */
    @Column(length = 4)
    private String priority = "P1";

    /** 生命周期状态 */
    @Column(nullable = false, length = 16)
    private String status = "草稿";

    @Column(nullable = false, length = 16)
    private String version = "v0.1";

    /** 节点定义 JSON：数组，元素为 {id,type,label,x,y,config} */
    @Column(columnDefinition = "TEXT")
    private String nodesJson;

    /** 连线定义 JSON：数组，元素为 {id,source,target,label} */
    @Column(columnDefinition = "TEXT")
    private String edgesJson;

    /** 版本链 JSON：数组，元素为 {version,savedAt,operator,note} */
    @Column(columnDefinition = "TEXT")
    private String versionsJson;

    /** 版本快照 JSON：{版本号: {name,nodes,edges,...}}，用于对比与回滚 */
    @Column(columnDefinition = "TEXT")
    private String versionsSnapshotJson;

    /** 累计运行次数，执行成功后自增，用于广场用量排行 */
    private long runs;

    /** 运行成功率（百分比） */
    private double successRate;

    /** 平均耗时（毫秒） */
    private long avgCostMs;

    /** 触发方式：手动 / 定时 / Webhook / 事件 */
    @Column(length = 20)
    private String triggerType = "手动";

    /** 是否包含人工确认节点 */
    @Column(nullable = false)
    private boolean hitl;

    @Column(length = 40)
    private String tenantId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
