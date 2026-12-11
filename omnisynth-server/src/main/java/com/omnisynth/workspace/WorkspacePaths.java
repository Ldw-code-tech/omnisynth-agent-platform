package com.omnisynth.workspace;

import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * 路径与文件工具（M1）。
 *
 * <p>集中处理三件事，避免各服务各写一套导致规则漂移：</p>
 * <ol>
 *   <li><b>路径规范化</b>：统一以 / 开头、去掉多余斜杠与结尾斜杠，拒绝 .. 穿越；</li>
 *   <li><b>MIME 推断</b>：按扩展名推断，前端预览类型与响应头都依赖它；</li>
 *   <li><b>校验和</b>：SHA-256，用于完整性检查与秒传去重。</li>
 * </ol>
 */
@Component
public class WorkspacePaths {

    private final OmniProperties properties;

    public WorkspacePaths(OmniProperties properties) {
        this.properties = properties;
    }

    /**
     * 规范化相对路径：{@code report/2026-12.pdf} → {@code /report/2026-12.pdf}。
     *
     * @param raw 原始路径，可为空（返回 /）
     * @return 规范化路径
     */
    public String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "/";
        }
        String path = raw.trim().replace('\\', '/');
        if (path.contains("..")) {
            throw BizException.badRequest("非法路径：不允许包含 ..");
        }
        // 去掉所有重复斜杠
        path = path.replaceAll("/{2,}", "/");
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        while (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }

    /** 父目录路径：{@code /a/b.txt} → {@code /a}；根目录返回 {@code /} */
    public String parentOf(String normalizedPath) {
        int index = normalizedPath.lastIndexOf('/');
        return index <= 0 ? "/" : normalizedPath.substring(0, index);
    }

    /** 校验并清理文件/目录名：不允许斜杠、空白与穿越 */
    public String validateName(String name) {
        if (name == null || name.isBlank()) {
            throw BizException.badRequest("名称不能为空");
        }
        String trimmed = name.trim();
        if (trimmed.length() > 200) {
            throw BizException.badRequest("名称长度不能超过 200 个字符");
        }
        if (trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains("..")) {
            throw BizException.badRequest("名称不能包含斜杠或 ..");
        }
        return trimmed;
    }

    /** 扩展名（小写，不含点）；无扩展名返回 null */
    public String extOf(String name) {
        int index = name.lastIndexOf('.');
        if (index < 0 || index == name.length() - 1) {
            return null;
        }
        return name.substring(index + 1).toLowerCase(Locale.ROOT);
    }

    /** 依据扩展名推断 MIME，未知按二进制流处理 */
    public String mimeOf(String name) {
        String ext = extOf(name == null ? "" : name);
        if (ext == null) {
            return "application/octet-stream";
        }
        return switch (ext) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "svg" -> "image/svg+xml";
            case "pdf" -> "application/pdf";
            case "md", "markdown" -> "text/markdown";
            case "txt", "log" -> "text/plain";
            case "json" -> "application/json";
            case "csv" -> "text/csv";
            case "html", "htm" -> "text/html";
            case "xml" -> "application/xml";
            case "yaml", "yml" -> "application/yaml";
            case "doc" -> "application/msword";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xls" -> "application/vnd.ms-excel";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "ppt" -> "application/vnd.ms-powerpoint";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "zip" -> "application/zip";
            default -> "application/octet-stream";
        };
    }

    /**
     * 生成存储键：{@code <tenantId>/<workspaceId>/<fileId><.ext>}。
     * 租户与空间前缀双重隔离，保证对象存储中不同租户路径不重叠。
     */
    public String storageKey(String tenantId, String workspaceId, String fileId, String ext) {
        return tenantId + "/" + workspaceId + "/" + fileId + (ext == null ? "" : "." + ext);
    }

    /** 计算 SHA-256（十六进制小写） */
    public String sha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException e) {
            // JDK 必定内置 SHA-256，此处仅为编译器满足受检异常
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 单文件大小上限校验（MB） */
    public void validateSize(long sizeBytes) {
        long max = (long) properties.getWorkspace().getMaxFileMb() * 1024 * 1024;
        if (sizeBytes > max) {
            throw BizException.badRequest("单文件超过上限 " + properties.getWorkspace().getMaxFileMb() + "MB");
        }
    }

    /** 单次上传文件数校验 */
    public void validateCount(int count) {
        if (count > properties.getWorkspace().getMaxFilesPerUpload()) {
            throw BizException.badRequest("单次最多上传 "
                    + properties.getWorkspace().getMaxFilesPerUpload() + " 个文件");
        }
    }

    /** 批量路径查询时用于占位符切割 */
    public List<String> splitPaths(List<String> paths) {
        return paths == null ? List.of() : paths;
    }

    /** 生成文件/目录 ID */
    public String nextId() {
        return Ids.next("wsf");
    }
}
