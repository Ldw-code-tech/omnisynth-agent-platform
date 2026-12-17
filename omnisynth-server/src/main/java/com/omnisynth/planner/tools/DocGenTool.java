package com.omnisynth.planner.tools;

import com.omnisynth.common.BizException;
import com.omnisynth.document.DocumentExporter;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.springframework.stereotype.Component;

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
 *   <li>{@code fileName}：可选，指定落盘文件名（按输出格式自动补扩展名）；</li>
 *   <li>{@code format}：可选，产物格式（md/txt/json/html/docx/xlsx/pptx/pdf），
 *     缺省取任务选定的产物格式，仍未指定时输出 Markdown。</li>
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
        // 输出格式：显式参数 → 任务选定的产物格式 → 默认 Markdown
        String format = DocumentExporter.normalize(FileTools.str(args, "format"));
        if (format.isEmpty()) {
            format = DocumentExporter.normalize(ctx.variable("outputFormat"));
        }
        if (format.isEmpty()) {
            format = DocumentExporter.FMT_MD;
        }
        String markdown = renderMarkdown(title, args, ctx);
        String fileName = resolveFileName(args, ctx, format);
        // 拆目录与文件名：模型可能给「reports/final.md」这种带目录的写法
        String normalized = fileName.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        String dir = slash <= 0 ? "/" : normalized.substring(0, slash);
        String plainName = slash < 0 ? normalized : normalized.substring(slash + 1);
        // 根级落盘重定向到任务产物目录 /产物/<任务名>/：产物按任务名称分类，不散落根目录
        if (dir.equals("/")) {
            dir = FileTools.taskOutputDir(ctx);
        }
        try {
            byte[] bytes = DocumentExporter.export(markdown, format);
            workspaceService.ensureDir(ctx.workspaceId(), dir, "TASK_OUTPUT", ctx.taskId());
            WorkspaceDtos.FileView file = workspaceService.upload(ctx.workspaceId(), dir, plainName,
                    bytes, "TASK_OUTPUT", ctx.taskId());
            ToolResult.Artifact artifact = new ToolResult.Artifact(
                    file.name(), file.path(), file.sizeBytes(), DocumentExporter.mimeOf(format));
            return ToolResult.of("已生成" + DocumentExporter.label(format) + " " + file.path()
                            + "（" + file.sizeBytes() + " 字节）",
                    List.of(artifact),
                    Map.of("path", file.path(), "size", file.sizeBytes(),
                            "chars", markdown.length(), "format", format));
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
        // 模型常把 content 直接写成 {{prev}}，而工具参数替换发生在调用工具之前
        // （执行器只替换模型步骤的提示词），这里必须自己展开一次，
        // 否则每个章节都会原样输出 6 个 "{{prev}}" 字面量。
        for (String[] entry : entries) {
            if (entry[1] != null) {
                entry[1] = expand(entry[1], prev).strip();
            }
        }
        boolean allPlaceholder = !entries.isEmpty() && entries.stream()
                .allMatch(entry -> entry[1] == null || prev.strip().equals(entry[1]));
        if (!hasBody && !entries.isEmpty() && prev != null && !prev.isBlank()) {
            // 模型只给了章节标题没给正文（或每章都只写了 {{prev}}）：
            // 把上游内容按章节切分填充，否则产出的「文档」通篇只有标题，用户拿到手无法使用。
            // 上游本身往往就是一篇 Markdown（自带一级标题与章节），原样塞进来会出现
            // 「# 新标题 → # 上游标题」的重复一级标题和层级嵌套，因此切块前先整体降级标题。
            List<String> blocks = new java.util.ArrayList<>();
            for (String block : demoteHeadings(prev.strip()).split("\\n\\s*\\n")) {
                if (!block.isBlank()) {
                    blocks.add(block.strip());
                }
            }
            int per = Math.max(1, (blocks.size() + entries.size() - 1) / Math.max(1, entries.size()));
            int cursor = 0;
            for (String[] entry : entries) {
                md.append("## ").append(entry[0]).append("\n\n");
                if (!allPlaceholder) {
                    // 该章自己有正文（非占位符）：只补它缺失的部分，不重复塞上游内容
                    if (entry[1] != null) {
                        md.append(demoteHeadings(entry[1])).append("\n\n");
                    }
                    continue;
                }
                int to = Math.min(cursor + per, blocks.size());
                while (cursor < to) {
                    md.append(blocks.get(cursor++)).append("\n\n");
                }
            }
            // 上游内容比章节多时，剩余部分并入最后一章，避免丢内容
            while (allPlaceholder && cursor < blocks.size()) {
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
                md.append(demoteHeadings(entry[1])).append("\n\n");
            }
        }
        if (entries.isEmpty() || !hasBody) {
            if (prev != null && !prev.isBlank()) {
                md.append("## 主要内容\n\n").append(demoteHeadings(prev.strip())).append("\n\n");
            } else if (entries.isEmpty()) {
                md.append("_（本次任务未产出可汇总的正文内容）_\n\n");
            }
        }
        return finish(md);
    }

    /**
     * 展开模型常用的占位符（{{prev}} 与 $prev）。
     *
     * @param text 章节正文原文
     * @param prev 上游步骤输出
     */
    private static String expand(String text, String prev) {
        if (text == null) {
            return "";
        }
        String upstream = prev == null ? "" : prev;
        return text.replace("{{prev}}", upstream).replace("$prev", upstream);
    }

    /**
     * 把上游 Markdown 的标题整体降三级（# → ###、## → ####）。
     *
     * <p>本工具生成的文档用 {@code #} 作文档标题、{@code ##} 作章节标题；
     * 上游内容若原样嵌入，它自己的一级/二级标题会与本工具的两级标题平级，
     * 渲染出来就是「同一个文档里出现多个一级标题 + 章节里套章节」。
     * 降三级后：上游 # 落在章节（##）之下、上游 ## 落在 ####，
     * 内容结构得以保留，同时不会与本文档的标题层级打架。代码块内的 # 不动。</p>
     */
    private static String demoteHeadings(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length() + 32);
        boolean inFence = false;
        for (String line : text.split("\n", -1)) {
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence;
                out.append(line).append('\n');
                continue;
            }
            if (!inFence && trimmed.startsWith("#")) {
                int hashes = 0;
                while (hashes < trimmed.length() && trimmed.charAt(hashes) == '#') {
                    hashes++;
                }
                // 只处理 1~4 级标题：再深的结构降级后已无意义，保持原样更易读
                boolean heading = hashes <= 4
                        && (hashes == trimmed.length() || Character.isWhitespace(trimmed.charAt(hashes)));
                if (heading) {
                    out.append("#".repeat(hashes + 3)).append(trimmed.substring(hashes)).append('\n');
                    continue;
                }
            }
            out.append(line).append('\n');
        }
        return out.toString();
    }

    /** 统一收尾：裁掉尾部空白并按上限截断 */
    private String finish(StringBuilder md) {
        String text = md.toString().strip() + "\n";
        return text.length() > MAX_CONTENT_CHARS
                ? text.substring(0, MAX_CONTENT_CHARS) + "\n\n…（正文超过 " + MAX_CONTENT_CHARS + " 字符已截断）\n"
                : text;
    }

    /** 文件名：优先用参数 fileName，其次按步骤 ID 生成，按目标格式统一补扩展名 */
    private String resolveFileName(Map<String, Object> args, ToolContext ctx, String format) {
        String given = FileTools.str(args, "fileName");
        if (given.isBlank()) {
            // 缺省直接用文档标题命名：产物清单里「s3-25b63ecdaddbe.md」这类名字对用户毫无意义，
            // 而 doc_gen 已经拿到了人类可读的标题。步骤 ID 只作为区分同任务多份文档的后缀。
            String base = ctx.stepId() == null || ctx.stepId().isBlank()
                    ? "" : ctx.stepId().replaceAll("[^a-zA-Z0-9_-]", "");
            String title = FileTools.str(args, "title").replaceAll("[\\\\/:*?\"<>|\\s]+", "");
            if (title.isBlank()) {
                given = (base.isBlank() ? "doc" : base) + "-" + Long.toHexString(System.nanoTime());
            } else if (base.isBlank()) {
                given = title;
            } else {
                given = title + "-" + base;
            }
        }
        String ext = DocumentExporter.extensionOf(format);
        if (ext.isEmpty()) {
            ext = ".md";
        }
        // 去掉模型自带的后缀（可能是 .md 或与目标格式不一致），避免出现「报告.md.docx」
        String lower = given.toLowerCase();
        for (String known : new String[]{".md", ".markdown", ".txt", ".json", ".html", ".htm",
                ".docx", ".doc", ".xlsx", ".xls", ".pptx", ".ppt", ".pdf"}) {
            if (lower.endsWith(known)) {
                given = given.substring(0, given.length() - known.length());
                break;
            }
        }
        return given + ext;
    }
}
