package com.omnisynth.planner.tools;

import java.util.Map;

/**
 * 内置工具统一契约（T-M2-05）。
 *
 * <p>五个实现：文件读写（file_read / file_write）、沙箱代码执行（code_run）、
 * 网页抓取（web_fetch）、图表生成（chart_gen）、文档生成（doc_gen）。</p>
 *
 * <p>统一契约的价值：</p>
 * <ul>
 *   <li>执行器只认 {@link #name()} 分派，新增工具不改执行器；</li>
 *   <li>返回值统一带「产物路径 + 可读文本」，执行器据此既写节点产物清单，又拼下一步上下文；</li>
 *   <li>失败统一抛 {@link ToolException}，执行器按「重试 → 降级 → 人工」处理（T-M2-09）。</li>
 * </ul>
 */
public interface BuiltinTool {

    /** 工具名（与 PlannerService.BUILTIN_TOOLS 的键一致） */
    String name();

    /** 中文名称（前端展示与审计用） */
    String label();

    /**
     * 执行工具。
     *
     * @param ctx    执行上下文（工作空间、沙箱、任务 ID 等）
     * @param args   工具参数（来自计划中的 toolArgs 或上一步输出）
     * @return 执行结果（含文本摘要与产物列表）
     * @throws ToolException 可重试或不可重试的工具错误
     */
    ToolResult invoke(ToolContext ctx, Map<String, Object> args) throws ToolException;

    /** 是否属于「对外发送 / 破坏性」类动作，需要强制人工确认（T-M2-08） */
    default boolean irreversible() {
        return false;
    }
}
