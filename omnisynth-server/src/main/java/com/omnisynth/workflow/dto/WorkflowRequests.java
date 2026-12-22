package com.omnisynth.workflow.dto;

import com.omnisynth.workflow.WorkflowDsl;
import jakarta.validation.constraints.NotBlank;

/**
 * 工作流写操作请求体。
 */
public final class WorkflowRequests {

    private WorkflowRequests() {
    }

    /** 新建工作流：只需名称，系统生成「触发器 → 输出」初始骨架 */
    public record CreateRequest(@NotBlank String name, String domain, String description) {
    }

    /** 保存画布：newVersion=true 时自增次版本号并写入版本链 */
    public record SaveRequest(WorkflowDsl dsl, String note, boolean newVersion) {
    }

    /** 直接校验前端传来的 DSL（不落库），用于编辑器保存前预检 */
    public record ValidateRequest(WorkflowDsl dsl) {
    }

    /**
     * 自主规划生成工作流。
     *
     * @param goal     业务目标描述，必填
     * @param name     期望的流程名称，留空由模型提炼
     * @param modelId  指定模型，留空走默认路由
     * @param maxNodes 节点规模上限，0 表示用服务端默认值
     */
    public record GenerateRequest(String goal, String name, String modelId, int maxNodes) {
    }
}
