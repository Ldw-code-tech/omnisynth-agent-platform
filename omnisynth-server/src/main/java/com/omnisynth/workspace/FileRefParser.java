package com.omnisynth.workspace;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code @文件} 引用语法解析器（M1 / T-M1-11）。
 *
 * <p>在对话 / 任务输入中，用户可以用 {@code @路径} 的方式引用工作空间里的文件，
 * 支持多文件连续引用，例如：</p>
 *
 * <pre>
 *     请汇总 @/会议纪要/12月例会.md 和 @/产品/PRD-二期.pdf 的要点
 * </pre>
 *
 * <p>解析约定：</p>
 * <ul>
 *   <li>{@code @} 后面到下一个空白字符（或字符串结尾）之间视为引用路径；</li>
 *   <li>路径以 {@code /} 开头表示绝对路径，否则视为相对于输入时所在目录的相对路径；</li>
 *   <li>重复引用去重（保留首次出现位置），避免同一文件重复注入上下文；</li>
 *   <li>失配（工作空间中不存在该文件）不静默忽略，而是在解析结果中记为
 *       {@code unresolved}，由调用方明确提示用户，符合 PRD「失配时明确提示」要求。</li>
 * </ul>
 *
 * <p>解析结果 {@link RefResult} 同时给出「清理后的纯文本」（去掉 {@code @...} 标记，
 * 供 LLM 直接使用）与「文件实体列表」（供运行时读取内容注入上下文）。</p>
 */
@Component
public class FileRefParser {

    /** 单条解析结果：引用路径 → 工作空间文件实体（或 null 表示失配） */
    public record Ref(String raw, String path, WorkspaceFileEntity file, boolean unresolved) {
    }

    /** 整体解析结果 */
    public record RefResult(
            String cleanedText,
            List<Ref> refs,
            List<WorkspaceFileEntity> resolvedFiles,
            List<String> unresolvedPaths) {

        /** 是否存在失配引用 */
        public boolean hasUnresolved() {
            return !unresolvedPaths.isEmpty();
        }

        /** 失配提示文案（调用方直接透出给用户） */
        public String unresolvedMessage() {
            return "以下 @文件 引用在工作空间中不存在：" + String.join("、", unresolvedPaths);
        }
    }

    private final WorkspaceFileRepository fileRepository;

    public FileRefParser(WorkspaceFileRepository fileRepository) {
        this.fileRepository = fileRepository;
    }

    /**
     * 解析输入文本中的 @文件 引用。
     *
     * @param workspaceId 工作空间 ID（引用范围限定在该空间内）
     * @param text        用户原始输入
     * @param basePath    输入发生时所在目录（相对路径以此为基准，可为 null 视为根目录）
     * @return 解析结果（文本 + 已解析文件 + 失配清单）
     */
    public RefResult parse(String workspaceId, String text, String basePath) {
        if (text == null || text.isEmpty() || !text.contains("@")) {
            return new RefResult(text, List.of(), List.of(), List.of());
        }

        // 1. 扫描全部 @路径 标记：遇空白即结束，保留原始写法用于回显与提示
        List<String> rawPaths = new ArrayList<>();
        StringBuilder cleaned = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '@' && i + 1 < text.length() && !Character.isWhitespace(text.charAt(i + 1))) {
                int start = i + 1;
                int end = start;
                while (end < text.length() && !Character.isWhitespace(text.charAt(end))) {
                    end++;
                }
                String raw = text.substring(start, end);
                rawPaths.add(raw);
                // 清理后的文本用「[文件:路径]」占位，让模型知道此处引用了哪个文件
                cleaned.append("[文件:").append(raw).append(']');
                i = end;
            } else {
                cleaned.append(c);
                i++;
            }
        }

        // 2. 逐个路径匹配工作空间文件：去重（LinkedHashMap 保序）、失配不静默
        Map<String, Ref> byPath = new LinkedHashMap<>();
        for (String raw : rawPaths) {
            String absolute = toAbsolute(raw, basePath);
            // 同一路径只查一次，重复引用保留首次结果
            if (byPath.containsKey(absolute)) {
                continue;
            }
            WorkspaceFileEntity entity = fileRepository
                    .findByWorkspaceIdAndPathAndDeletedFalse(workspaceId, absolute)
                    .orElse(null);
            byPath.put(absolute, new Ref(raw, absolute, entity, entity == null));
        }

        List<WorkspaceFileEntity> resolved = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        for (Ref ref : byPath.values()) {
            if (ref.unresolved()) {
                unresolved.add(ref.raw());
            } else {
                resolved.add(ref.file());
            }
        }
        return new RefResult(cleaned.toString(), List.copyOf(byPath.values()), resolved, unresolved);
    }

    /**
     * 相对路径转绝对路径：不带 {@code /} 开头的引用视为相对 basePath 的子路径。
     */
    private String toAbsolute(String raw, String basePath) {
        if (raw.startsWith("/")) {
            return raw;
        }
        String base = basePath == null || basePath.isEmpty() ? "/" : basePath;
        return (base.endsWith("/") ? base : base + "/") + raw;
    }
}
