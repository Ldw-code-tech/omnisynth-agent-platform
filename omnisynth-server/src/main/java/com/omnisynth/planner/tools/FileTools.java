package com.omnisynth.planner.tools;

import com.omnisynth.common.BizException;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 内置工具：文件读写（T-M2-05）。
 *
 * <p>提供 {@link FileReadTool} 与 {@link FileWriteTool} 两个独立工具实现，
 * 各自向 {@link BuiltinToolRegistry} 注册，共享下方的参数校验工具方法。</p>
 *
 * <h3>安全边界</h3>
 * <ul>
 *   <li>所有路径都经 {@link WorkspaceService} 归一化，杜绝 {@code ../} 越界；</li>
 *   <li>只读写任务工作空间（上下文里的 workspaceId），不能跨任务读别人的产物；</li>
 *   <li>写入单文件大小受工作空间限额约束（{@code WorkspacePaths.validateSize}）。</li>
 * </ul>
 */
public final class FileTools {

    private FileTools() {
    }

    /** 读取时单次返回的最大字符数：避免把超大文件整段塞进模型上下文烧光 Token 预算 */
    private static final int MAX_READ_CHARS = 20_000;

    /** 读取结果的头部摘要格式：路径与字节数，正文在其后 */
    private static final String READ_HEADER_PREFIX = "已读取 ";

    /** 读文件工具 */
    @Component
    public static class FileReadTool implements BuiltinTool {

        private final WorkspaceService workspaceService;

        public FileReadTool(WorkspaceService workspaceService) {
            this.workspaceService = workspaceService;
        }

        @Override
        public String name() {
            return "file_read";
        }

        @Override
        public String label() {
            return "读取文件";
        }

        @Override
        public ToolResult invoke(ToolContext ctx, Map<String, Object> args) throws ToolException {
            String path = str(args, "path");
            if (path.isBlank()) {
                throw ToolException.fatal("file_read 缺少参数 path");
            }
            if (ctx.workspaceId() == null || ctx.workspaceId().isBlank()) {
                throw ToolException.fatal("任务未绑定工作空间，无法读取文件");
            }
            try {
                WorkspaceDtos.FileContent content = workspaceService.read(ctx.workspaceId(), path);
                String text = new String(content.data(), StandardCharsets.UTF_8);
                boolean truncated = text.length() > MAX_READ_CHARS;
                String body = truncated ? text.substring(0, MAX_READ_CHARS) : text;
                String summary = READ_HEADER_PREFIX + content.path() + "（" + content.sizeBytes() + " 字节"
                        + (truncated ? "，超过 " + MAX_READ_CHARS + " 字符已截断" : "") + "）\n" + body;
                return ToolResult.of(summary, java.util.List.of(),
                        Map.of("path", content.path(), "size", content.sizeBytes(), "truncated", truncated));
            } catch (BizException e) {
                // 文件不存在属确定性失败，重试无意义
                throw ToolException.fatal("读取文件失败：" + e.getMessage());
            }
        }
    }

    /** 写文件工具 */
    @Component
    public static class FileWriteTool implements BuiltinTool {

        private final WorkspaceService workspaceService;

        public FileWriteTool(WorkspaceService workspaceService) {
            this.workspaceService = workspaceService;
        }

        @Override
        public String name() {
            return "file_write";
        }

        @Override
        public String label() {
            return "写入文件";
        }

        @Override
        public ToolResult invoke(ToolContext ctx, Map<String, Object> args) throws ToolException {
            String path = str(args, "path");
            String content = str(args, "content");
            if (path.isBlank()) {
                throw ToolException.fatal("file_write 缺少参数 path");
            }
            if (ctx.workspaceId() == null || ctx.workspaceId().isBlank()) {
                throw ToolException.fatal("任务未绑定工作空间，无法写入文件");
            }
            // 未指定内容时，用执行器注入的「上一步结果」兜底：常见场景是「把上一步输出存成文件」
            if (content.isBlank()) {
                content = ctx.variable("prevOutput");
            }
            // 归档场景：上一步（如 doc_gen）的输出只是「已生成文档 /s4-xxx.md（1116 字节）」这类摘要，
            // 直接把摘要字符串写进目标文件会得到一个只有一句话的空壳文件。
            // 这里识别摘要里提到的源文件，改为复制它的正文。
            String sourcePath = referencedFilePath(content);
            if (sourcePath != null) {
                try {
                    WorkspaceDtos.FileContent source = workspaceService.read(ctx.workspaceId(), sourcePath);
                    if (source != null && source.data() != null && source.data().length > 0) {
                        content = new String(source.data(), StandardCharsets.UTF_8);
                    }
                } catch (BizException ignored) {
                    // 源文件不存在（可能是上一步降级没真正落盘）：保留摘要文本，走正常写入
                }
            } else {
                // 「文件搬运」场景：上一步是 file_read，输出形如
                // 「已读取 /a.md（8755 字节）\n<正文>」。整段写下去会在目标文件开头多出这行摘要，
                // 下游再归档就会一层层叠加，因此剥掉头部只保留正文。
                content = stripReadHeader(content);
            }
            if (content.isBlank()) {
                throw ToolException.fatal("file_write 缺少参数 content，且没有可用的上一步输出");
            }
            // 拆出文件名与目录：upload(workspaceId, 目录路径, 文件名, 内容)
            String normalized = path.replace('\\', '/');
            int slash = normalized.lastIndexOf('/');
            String dir = slash <= 0 ? "/" : normalized.substring(0, slash);
            String fileName = slash < 0 ? normalized : normalized.substring(slash + 1);
            if (fileName.isBlank()) {
                throw ToolException.fatal("file_write 的 path 缺少文件名：" + path);
            }
            try {
                WorkspaceDtos.FileView existing = workspaceService.stat(ctx.workspaceId(), normalized);
                WorkspaceDtos.FileView file = overwrite(existing, ctx, normalized, content, dir, fileName);
                boolean wasCreated = existing == null;
                ToolResult.Artifact artifact = new ToolResult.Artifact(
                        file.name(), file.path(), file.sizeBytes(), file.mimeType());
                Map<String, Object> meta = new java.util.LinkedHashMap<>();
                meta.put("path", file.path());
                meta.put("size", file.sizeBytes());
                // 同名文件已被覆盖：必须如实告知，否则上层「已写入」的结论会与磁盘内容不符
                meta.put("overwritten", !wasCreated);
                return ToolResult.of("已写入文件 " + file.path() + "（" + file.sizeBytes() + " 字节"
                                + (wasCreated ? "" : "，覆盖同名文件") + "）",
                        java.util.List.of(artifact), meta);
            } catch (BizException e) {
                throw ToolException.fatal("写入文件失败：" + e.getMessage());
            }
        }
    }

    /**
     * 写入目标文件：不存在则新建，已存在则「先删后写」覆盖。
     *
     * <p>任务重跑、同名产物再次归档都属于正常场景，不应因为同名文件存在就整体失败
     * （失败还会连带触发降级，把一次正常覆盖变成一次「写入不可用」）。</p>
     *
     * @param existing 目标路径上已有的文件；null 表示新建
     */
    private WorkspaceDtos.FileView overwrite(WorkspaceDtos.FileView existing, ToolContext ctx, String path,
                                             String content, String dir, String fileName) {
        if (existing != null) {
            workspaceService.delete(ctx.workspaceId(), path);
            dir = existing.parentPath() == null || existing.parentPath().isBlank() ? "/" : existing.parentPath();
            fileName = existing.name();
        }
        return workspaceService.upload(ctx.workspaceId(), dir, fileName,
                content.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 从文本里识别「上游产物文件路径」。
     *
     * <p>只对短文本生效：上游工具（doc_gen / code_run 等）成功时返回的是
     * 「已生成文档 /s4-xxx.md（1116 字节）」这类一句话摘要。长文本是真正的正文，
     * 不应当被当路径解析。</p>
     *
     * @return 识别到的源文件路径；不是摘要文本时返回 null
     */
    private static String referencedFilePath(String text) {
        if (text == null || text.isBlank() || text.length() > 200 || text.contains("\n")) {
            return null;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(/?[\\w\\-./\\u4e00-\\u9fa5]+\\.(?:md|txt|csv|json|html|py|java|log))")
                .matcher(text);
        String found = null;
        while (matcher.find()) {
            String candidate = matcher.group(1);
            if (!candidate.isBlank() && !candidate.contains("..")) {
                found = candidate.startsWith("/") ? candidate : "/" + candidate;
            }
        }
        return found;
    }

    /**
     * 剥掉 file_read 的头部摘要行，只留正文。
     *
     * <p>file_read 为了让模型知道「读的是哪个文件」，会在正文前加一行
     * 「已读取 /x.md（123 字节）」。这行是给模型看的元信息，不是文件内容；
     * 若被 file_write 原样写进目标文件，就成了一份「带调试信息的产物」。</p>
     *
     * @return 去掉首行摘要后的正文；不是读取输出时原样返回
     */
    private static String stripReadHeader(String text) {
        if (text == null || !text.startsWith(READ_HEADER_PREFIX)) {
            return text;
        }
        int newline = text.indexOf('\n');
        return newline < 0 ? text : text.substring(newline + 1);
    }

    /** 参数取值：null 安全 */
    public static String str(Map<String, Object> args, String key) {
        if (args == null) {
            return "";
        }
        Object value = args.get(key);
        return value == null ? "" : String.valueOf(value).strip();
    }
}
