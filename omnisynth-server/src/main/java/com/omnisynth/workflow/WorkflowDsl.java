package com.omnisynth.workflow;

import java.util.List;
import java.util.Map;

/**
 * 工作流 DSL 契约（与前端 Vue Flow 画布一一对应）。
 *
 * <p>使用 Java record 保持不可变，Jackson 可直接反序列化；
 * 前端导出的 YAML 经 JSON 化后同样适配该结构。</p>
 *
 * @param name    流程名称
 * @param version 版本号
 * @param nodes   节点列表
 * @param edges   连线列表
 */
public record WorkflowDsl(String name, String version, List<DslNode> nodes, List<DslEdge> edges) {

    /** 节点：坐标用于画布还原，config 由各节点类型自行解释 */
    public record DslNode(String id, String type, String label, Double x, Double y,
                          Map<String, Object> config) {
    }

    /** 连线：source 出边、target 入边，label 用于条件分支文案 */
    public record DslEdge(String id, String source, String target, String label) {
    }

    /** 校验结果：valid=false 时 errors 给出可读原因，前端可直接展示 */
    public record ValidationResult(boolean valid, List<String> errors, List<String> warnings,
                                   int nodeCount, int edgeCount, List<String> executionOrder) {
    }
}
