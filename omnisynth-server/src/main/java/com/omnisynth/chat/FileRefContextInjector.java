package com.omnisynth.chat;

import com.omnisynth.workspace.FileRefParser;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceFileEntity;
import com.omnisynth.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * {@code @文件} 引用上下文注入器（T-M1-11 接线层）。
 *
 * <p>{@link FileRefParser} 自 M1 起就具备解析能力，但一直没有调用方，
 * 导致用户在对话里写 {@code @/报告.md} 只剩一段文本、模型看不到文件内容。
 * 本类把「解析 → 读取 → 拼上下文」串成一条链路，供对话与任务两条入口复用。</p>
 *
 * <p>注入规则（避免把文件内容当业务问题交给治理闸）：</p>
 * <ul>
 *   <li>用户原文清理 {@code @路径} 后作为「问题」，照常走敏感词与注入检测；</li>
 *   <li>解析出的文件内容追加为独立段落，明确标注来源路径，便于模型引用；</li>
 *   <li>失配引用不静默：作为提示段落回给用户，同时在结果里给出清单；</li>
 *   <li>单个文件与总量都有上限，防止超长文档吃掉整段上下文窗口。</li>
 * </ul>
 */
@Component
public class FileRefContextInjector {

    private static final Logger log = LoggerFactory.getLogger(FileRefContextInjector.class);

    /** 单文件注入上限：超出截断并标注，避免一份大文件挤掉全部对话历史 */
    private static final int MAX_CHARS_PER_FILE = 12_000;
    /** 多文件注入总量上限 */
    private static final int MAX_CHARS_TOTAL = 30_000;
    /** 可注入正文的文本类扩展名：二进制文件只提示已引用，不硬塞乱码 */
    private static final List<String> TEXT_EXTENSIONS = List.of(
            "txt", "md", "markdown", "json", "yaml", "yml", "csv", "tsv", "log",
            "java", "js", "ts", "vue", "py", "go", "sql", "xml", "html", "css", "sh", "ini", "conf");

    private final FileRefParser parser;
    private final WorkspaceService workspaceService;

    public FileRefContextInjector(FileRefParser parser, WorkspaceService workspaceService) {
        this.parser = parser;
        this.workspaceService = workspaceService;
    }

    /**
     * 注入结果。
     *
     * @param question    送模型的问题（已去掉 {@code @路径} 标记）
     * @param augmented   送模型的完整提问（question + 文件正文段落）
     * @param fileCount   成功注入的文件数
     * @param unresolved  失配引用清单（前端可提示用户）
     * @param warnings    需要透出给用户的提示（失配、截断、二进制跳过等）
     */
    public record Injected(String question, String augmented, int fileCount,
                           List<String> unresolved, List<String> warnings) {
    }

    /**
     * 解析并注入 {@code @文件} 引用。
     *
     * <p>未传工作空间或文本中不含 {@code @} 时原样返回，零开销放行。</p>
     *
     * @param workspaceId 工作空间 ID（为空则不解析，避免误伤邮箱等写法）
     * @param content     用户原始输入
     * @param basePath    引用基准目录（可为空）
     */
    public Injected inject(String workspaceId, String content, String basePath) {
        String raw = content == null ? "" : content;
        if (workspaceId == null || workspaceId.isBlank() || !raw.contains("@")) {
            return new Injected(raw, raw, 0, List.of(), List.of());
        }
        FileRefParser.RefResult parsed = parser.parse(workspaceId, raw, basePath);
        List<String> warnings = new java.util.ArrayList<>();
        if (parsed.hasUnresolved()) {
            warnings.add(parsed.unresolvedMessage());
        }
        if (parsed.resolvedFiles().isEmpty()) {
            return new Injected(parsed.cleanedText(), parsed.cleanedText(), 0,
                    parsed.unresolvedPaths(), List.copyOf(warnings));
        }

        StringBuilder context = new StringBuilder(parsed.cleanedText());
        context.append("\n\n---\n以下是用户通过 @ 引用的工作空间文件内容，请以这些内容作为回答依据：\n");
        int total = 0;
        int injected = 0;
        for (WorkspaceFileEntity file : parsed.resolvedFiles()) {
            if (total >= MAX_CHARS_TOTAL) {
                warnings.add("引用文件总长度超出上限，其余文件未注入上下文");
                break;
            }
            String text = readText(workspaceId, file, warnings);
            if (text == null) {
                continue;
            }
            int remain = MAX_CHARS_TOTAL - total;
            if (text.length() > remain) {
                text = text.substring(0, Math.max(0, remain)) + "\n…（内容过长已截断）";
            }
            context.append("\n### 文件：").append(file.getPath()).append('\n')
                    .append(text).append('\n');
            total += text.length();
            injected++;
        }
        return new Injected(parsed.cleanedText(), context.toString(), injected,
                parsed.unresolvedPaths(), List.copyOf(warnings));
    }

    /**
     * 读取单个文件正文：文本类返回内容，二进制类返回说明占位。
     *
     * <p>二进制文件（图片、压缩包等）不塞乱码进上下文，只保留「已引用」这一事实，
     * 具体解析交给多模态通道或后续的文档解析器。</p>
     */
    private String readText(String workspaceId, WorkspaceFileEntity file, List<String> warnings) {
        if (file.directory()) {
            return null;
        }
        if (!isTextual(file)) {
            warnings.add("文件 " + file.getPath() + " 非文本类型，已保留引用但不注入正文");
            return "（该文件为 " + defaultIfBlank(file.getMimeType(), "二进制") + " 类型，正文未注入）";
        }
        try {
            WorkspaceDtos.FileContent content = workspaceService.read(workspaceId, file.getPath());
            String text = new String(content.data(), StandardCharsets.UTF_8);
            if (text.length() > MAX_CHARS_PER_FILE) {
                warnings.add("文件 " + file.getPath() + " 超过单文件上限，已截断注入");
                return text.substring(0, MAX_CHARS_PER_FILE) + "\n…（超过单文件上限已截断）";
            }
            return text;
        } catch (RuntimeException e) {
            log.warn("@文件 读取失败：workspace={} path={} 原因={}",
                    workspaceId, file.getPath(), e.getMessage());
            warnings.add("文件 " + file.getPath() + " 读取失败，未注入正文");
            return null;
        }
    }

    /** 文本类判定：扩展名白名单优先，其次看 MIME 前缀 */
    private boolean isTextual(WorkspaceFileEntity file) {
        String name = file.getName() == null ? "" : file.getName().toLowerCase();
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && TEXT_EXTENSIONS.contains(name.substring(dot + 1))) {
            return true;
        }
        String mime = file.getMimeType() == null ? "" : file.getMimeType().toLowerCase();
        return mime.startsWith("text/") || mime.contains("json") || mime.contains("xml")
                || mime.contains("javascript") || mime.contains("yaml");
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
