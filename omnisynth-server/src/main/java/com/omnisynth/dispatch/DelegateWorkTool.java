package com.omnisynth.dispatch;

import com.omnisynth.planner.tools.BuiltinTool;
import com.omnisynth.planner.tools.ToolContext;
import com.omnisynth.planner.tools.ToolException;
import com.omnisynth.planner.tools.ToolResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 多智能体委派工具（T-M14-02）。
 *
 * <p>借鉴 DS-Bot 的 delegate_work：智能体不再只是「被指派」，而能在运行时
 * 把子任务派给项目内的其他智能体。工具本身只负责参数校验与落台账，
 * 真正的并发执行、批次栅栏与汇总唤醒由 {@link DispatchAgentRuntime} 承担。</p>
 *
 * <p>非群任务场景（ToolContext 里没有 runId 变量）直接抛确定性失败，
 * 保证工作流 / 单 Agent 任务里的模型即使误调本工具也不会产生跨任务委派。</p>
 */
@Component
public class DelegateWorkTool implements BuiltinTool {

    /** 运行时上下文变量名：由 DispatchAgentRuntime 注入 */
    public static final String VAR_RUN_ID = "runId";
    public static final String VAR_AGENT_ID = "agentId";
    public static final String VAR_DEPTH = "delegationDepth";

    private final DispatchAgentRuntime runtime;

    public DelegateWorkTool(DispatchAgentRuntime runtime) {
        this.runtime = runtime;
    }

    @Override
    public String name() {
        return "delegate_work";
    }

    @Override
    public String label() {
        return "多智能体委派";
    }

    @Override
    public ToolResult invoke(ToolContext ctx, Map<String, Object> args) throws ToolException {
        String runId = ctx == null ? "" : ctx.variable(VAR_RUN_ID);
        if (runId.isBlank()) {
            throw ToolException.fatal("当前任务不在多智能体运行中，不支持委派");
        }
        List<String> agents = readAgents(args);
        if (agents.isEmpty()) {
            throw ToolException.fatal("委派至少需要指定一个目标智能体");
        }
        String brief = args == null ? null : stringOf(args.get("brief"));
        if (brief == null || brief.isBlank()) {
            throw ToolException.fatal("委派必须提供 brief 说明子任务");
        }
        boolean waitAll = args == null || !(args.get("waitAll") instanceof Boolean flag) || flag;
        DispatchAgentRuntime.DelegationOutcome outcome = runtime.delegate(
                runId, ctx.variable(VAR_AGENT_ID), agents, brief, waitAll);
        return ToolResult.of(outcome.summary(), List.of(), new LinkedHashMap<>(Map.of(
                "runId", runId,
                "batchNo", outcome.batchNo(),
                "delegations", outcome.delegationIds())));
    }

    /** 兼容模型给出的数组 / 单值 / 逗号分隔字符串三种形态 */
    private List<String> readAgents(Map<String, Object> args) {
        List<String> agents = new ArrayList<>();
        if (args == null) {
            return agents;
        }
        Object raw = args.get("agents");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                String value = stringOf(item);
                if (value != null && !value.isBlank()) {
                    agents.add(value.strip());
                }
            }
        } else if (raw != null) {
            for (String value : stringOf(raw).split(",")) {
                if (!value.isBlank()) {
                    agents.add(value.strip());
                }
            }
        }
        return agents;
    }

    private String stringOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
