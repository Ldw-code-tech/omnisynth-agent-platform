package com.omnisynth.planner.tools;

import java.util.List;
import java.util.Map;

/**
 * 工具执行上下文（T-M2-05）。
 *
 * <p>把执行器知道的运行态信息一次性传给工具，避免工具自己去查库：</p>
 *
 * @param taskId      任务 ID（产物归档目录、审计落点）
 * @param workspaceId 任务工作空间 ID（文件读写的根）
 * @param sandboxId   沙箱 ID（代码执行用；null 表示当前未分配沙箱）
 * @param stepId      当前步骤 ID（产物命名的前缀，便于追溯到步骤）
 * @param taskTitle   任务标题（产物按任务名称归目录：/产物/<任务名>/）
 * @param variables   执行器维护的上下文变量（前序步骤输出摘要，供工具引用）
 */
public record ToolContext(String taskId,
                          String workspaceId,
                          String sandboxId,
                          String stepId,
                          String taskTitle,
                          Map<String, Object> variables) {

    /** 变量取值：不存在返回空字符串，避免工具里到处判空 */
    public String variable(String key) {
        if (variables == null || key == null) {
            return "";
        }
        Object value = variables.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    /** 派生上下文（切到某一步时替换 stepId） */
    public ToolContext forStep(String newStepId) {
        return new ToolContext(taskId, workspaceId, sandboxId, newStepId, taskTitle, variables);
    }
}
