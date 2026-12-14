package com.omnisynth.planner.tools;

import com.omnisynth.common.BizException;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 内置工具：文档生成（T-M2-05）。
 *
 * <p>把任务过程中的结论组装成一份 Markdown 文档，落到任务工作空间，
 * 作为可交付物（T-M2-10 一键下载的数据来源之一）。</p>
 *
 * <h3>参数</h3>
 * <ul>
 *   <li>{@code title}：文档标题（缺省用「任务报告」）；</li>
 *   <li>{@code sections}：章节数组，支持两种形态——
 *     <ul>
 *       <li>对象数组 {@code [{heading, content}]}，适合模型直接产出结构化数据；</li>
 *       <li>字符串数组，每一项成为一个无标题段落；</li>
 *     </ul>
 *     为空时退化为「单章节」，正文取执行器注入的 {@code prevOutput}，
 *     这样「把上一步结果整理成文档」不必让模型重复一遍正文。</li>
 *   <li>{@code fileName}：可选，指定落盘文件名（自动补 {@code .md}）。</li>
 * </ul>
 */
@Component
public class DocGenTool implements BuiltinTool {

    /** 正文总长度上限：防止把整篇超长输出写成巨型文件 */
    private static final int MAX_CONTENT_CHARS = 200_000;

    private final WorkspaceService workspaceService;

    public DocGenTool(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override
    public String name() {
        return "doc_gen";
    }

    @Override
    public String label() {
        return "生成文档";
    }

    @Override
    public ToolResult invoke(ToolContext ctx, Map<String, Object> args) throws ToolException {
        if (ctx.workspaceId() == null || ctx.workspaceId().isBlank()) {
            throw ToolException.fatal("任务未绑定工作空间，无法保存文档");
        }
        String title = FileTools.str(args, "title");
        if (title.isBlank()) {
            title = "任务报告";
        }
        String markdown = renderMarkdown(title, args, ctx);
        String fileName = resolveFileName(args, ctx);
        // 拆目录与文件名：模型可能给「reports/final.md」这种带目录的写法
        String normalized = fileName.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        String dir = slash <= 0 ? "/" : normalized.substring(0, slash);
        String plainName = slash < 0 ? normalized : normalized.substring(slash + 1);
        try {
            WorkspaceDtos.FileView file = workspaceService.upload(ctx.workspaceId(), dir, plainName,
                    markdown.getBytes(StandardCharsets.UTF_8));
            ToolResult.Artifact artifact = new ToolResult.Artifact(
                    file.name(), file.path(), file.sizeBytes(), "text/markdown");
            return ToolResult.of("已生成文档 " + file.path() + "（" + file.sizeBytes() + " 字节）",
                    List.of(artifact),
                    Map.of("path", file.path(), "size", file.sizeBytes(), "chars", markdown.length()));
        } catch (BizException e) {
            throw ToolException.fatal("生成文档失败：" + e.getMessage());
        }
    }

    /* ============================================================
     * 渲染
     * ============================================================ */

    /** 组装 Markdown：一级标题 + 各章节 */
    private String renderMarkdown(String title, Map<String, Object> args, ToolContext ctx) {
        StringBuilder md = new StringBuilder();
        md.append("# ").append(title.strip()).append("\n\n");
        Object rawSections = args == null ? null : args.get("sections");
        // 字段：heading=null 表示该段没有章节名（纯段落）
        List<String[]> entries = new java.util.ArrayList<>();
        boolean hasBody = false;
        if (rawSections instanceof List<?> sections) {
            for (Object item : sections) {
                if (item instanceof Map<?, ?> section) {
                    Object heading = section.get("heading");
                    Object content = section.containsKey("content") ? section.get("content") : section.get("text");
                    boolean bodyOk = content != null && !String.valueOf(content).isBlank();
                    if (bodyOk) {
                        hasBody = true;
                    }
                    entries.add(new String[]{
                            heading == null || String.valueOf(heading).isBlank() ? null : String.valueOf(heading).strip(),
                            bodyOk ? String.valueOf(content).strip() : null});
                } else if (item != null && !String.valueOf(item).isBlank()) {
                    // 纯字符串：模型常把章节标题直接写成字符串
                    entries.add(new String[]{String.valueOf(item).strip(), null});
                }
            }
        }

        String prev = ctx.variable("prevOutput");
        if (!hasBody && !entries.isEmpty() && prev != null && !prev.isBlank()) {
            // 模型只给了章节标题没给正文：把上游内容按章节切分填充，
            // 否则产出的「文档」通篇只有标题，用户拿到手无法使用
            List<String> blocks = new java.util.ArrayList<>();
            for (String block : prev.strip().split("\\n\\s*\\n")) {
                if (!block.isBlank()) {
                    blocks.add(block.strip());
                }
            }
            int per = Math.max(1, (blocks.size() + entries.size() - 1) / Math.max(1, entries.size()));
            int cursor = 0;
            for (String[] entry : entries) {
                md.append("## ").append(entry[0]).append("\n\n");
                int to = Math.min(cursor + per, blocks.size());
                while (cursor < to) {
                    md.append(blocks.get(cursor++)).append("\n\n");
                }
            }
            // 上游内容比章节多时，剩余部分并入最后一章，避免丢内容
            while (cursor < blocks.size()) {
                md.append(blocks.get(cursor++)).append("\n\n");
            }
            return finish(md);
        }

        if (!entries.isEmpty() && !hasBody) {
            // 连上游内容都没有：至少把章节标题落下来，并显式标注缺正文
            for (String[] entry : entries) {
                md.append("## ").append(entry[0]).append("\n\n");
            }
            md.append("_（本次任务未产出可汇总的正文内容）_\n\n");
            return finish(md);
        }

        for (String[] entry : entries) {
            if (entry[0] != null) {
                md.append("## ").append(entry[0]).append("\n\n");
            }
            if (entry[1] != null) {
                md.append(entry[1]).append("\n\n");
            }
        }
        if (entries.isEmpty() || !hasBody) {
            if (prev != null && !prev.isBlank()) {
                md.append("## 主要内容\n\n").append(prev.strip()).append("\n\n");
            } else if (entries.isEmpty()) {
                md.append("_（本次任务未产出可汇总的正文内容）_\n\n");
            }
        }
        return finish(md);
    }

    /** 统一收尾：裁掉尾部空白并按上限截断 */
    private String finish(StringBuilder md) {
        String text = md.toString().strip() + "\n";
        return text.length() > MAX_CONTENT_CHARS
                ? text.substring(0, MAX_CONTENT_CHARS) + "\n\n…（正文超过 " + MAX_CONTENT_CHARS + " 字符已截断）\n"
                : text;
    }

    /** 文件名：优先用参数 fileName，其次按步骤 ID 生成，统一补 .md */
    private String resolveFileName(Map<String, Object> args, ToolContext ctx) {
        String given = FileTools.str(args, "fileName");
        if (given.isBlank()) {
            String base = ctx.stepId() == null || ctx.stepId().isBlank()
                    ? "doc" : ctx.stepId().replaceAll("[^a-zA-Z0-9_-]", "");
            if (base.isBlank()) {
                base = "doc";
            }
            given = base + "-" + Long.toHexString(System.nanoTime());
        }
        return given.toLowerCase().endsWith(".md") ? given : given + ".md";
    }
}
