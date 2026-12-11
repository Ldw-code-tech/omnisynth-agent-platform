package com.omnisynth.planner.tools;

import java.util.List;

/**
 * 工具执行结果（T-M2-05 / T-M2-10）。
 *
 * @param summary   文本摘要：写回节点 output，并作为下一步模型上下文的「上一步结果」
 * @param artifacts 产物清单：写入工作空间的成品文件（T-M2-10 一键下载的数据来源）
 * @param meta      附加元数据：图表类型、抓取长度、退出码等，供前端细节展示
 */
public record ToolResult(String summary, List<Artifact> artifacts, java.util.Map<String, Object> meta) {

    /**
     * 产物描述。
     *
     * @param fileName 文件名（含扩展名）
     * @param path     工作空间内相对路径
     * @param size     字节数
     * @param mimeType MIME 类型（前端预览与下载头部使用）
     */
    public record Artifact(String fileName, String path, long size, String mimeType) {
    }

    /** 纯文本结果（不产出文件） */
    public static ToolResult text(String summary) {
        return new ToolResult(summary, List.of(), java.util.Map.of());
    }

    /** 带产物的结果 */
    public static ToolResult of(String summary, List<Artifact> artifacts) {
        return new ToolResult(summary, artifacts == null ? List.of() : artifacts, java.util.Map.of());
    }

    /** 完整结果 */
    public static ToolResult of(String summary, List<Artifact> artifacts, java.util.Map<String, Object> meta) {
        return new ToolResult(summary, artifacts == null ? List.of() : artifacts,
                meta == null ? java.util.Map.of() : meta);
    }
}
