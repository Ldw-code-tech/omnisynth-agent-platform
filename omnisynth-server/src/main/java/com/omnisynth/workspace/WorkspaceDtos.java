package com.omnisynth.workspace;

import java.util.List;

/**
 * 工作空间对外 DTO（M1）。
 */
public final class WorkspaceDtos {

    private WorkspaceDtos() {
    }

    /** 工作空间视图 */
    public record WorkspaceView(
            String id,
            String scope,
            String ownerId,
            String name,
            String storageBackend,
            boolean degraded,
            String storageDescription,
            int quotaMb,
            int usedMb,
            int remainingMb,
            int fileCount,
            boolean isDefault,
            String createdAt
    ) {
        public static WorkspaceView of(WorkspaceEntity entity, boolean degraded, String description) {
            return new WorkspaceView(
                    entity.getId(), entity.getScope(), entity.getOwnerId(), entity.getName(),
                    entity.getStorageBackend(), degraded, description,
                    entity.getQuotaMb(), entity.getUsedMb(), entity.remainingMb(), entity.getFileCount(),
                    entity.isDefault(),
                    entity.getCreatedAt() == null ? null : entity.getCreatedAt().toString());
        }
    }

    /** 创建项目/任务空间请求 */
    public record CreateWorkspaceRequest(
            String name,
            String scope,
            String ownerId
    ) {
    }

    /** 鏂板缓銆屾垜鐨勫伐浣滅┖闂淬�嶈姹傦細鍙粰鍚嶇О锛屽綊灞炲綋鍓嶇敤鎴� */
    public record CreateMySpaceRequest(
            String name
    ) {
    }

    /** 鏂板缓銆屾垜鐨勫伐浣滅┖闂淬�嶈姹傦細鍙粰鍚嶇О锛屽綊灞炲綋鍓嶇敤鎴� */
    public record CreateMySpaceRequest(
            String name
    ) {
    }

    /** 鏂板缓銆屾垜鐨勫伐浣滅┖闂淬�嶈姹傦細鍙粰鍚嶇О锛屽綊灞炲綋鍓嶇敤鎴� */
    public record CreateMySpaceRequest(
            String name
    ) {
    }

    /** 鏂板缓銆屾垜鐨勫伐浣滅┖闂淬�嶈姹傦細鍙粰鍚嶇О锛屽綊灞炲綋鍓嶇敤鎴� */
    public record CreateMySpaceRequest(
            String name
    ) {
    }

    /** 鏂板缓銆屾垜鐨勫伐浣滅┖闂淬�嶈姹傦細鍙粰鍚嶇О锛屽綊灞炲綋鍓嶇敤鎴� */
    public record CreateMySpaceRequest(
            String name
    ) {
    }

    /** 文件/目录条目视图 */
    public record FileView(
            String id,
            String name,
            String path,
            String parentPath,
            String entryType,
            String ext,
            String mimeType,
            long sizeBytes,
            String source,
            String sourceRef,
            boolean referenced,
            String previewKind,
            String updatedAt
    ) {
        public static FileView of(WorkspaceFileEntity entity) {
            return new FileView(entity.getId(), entity.getName(), entity.getPath(), entity.getParentPath(),
                    entity.getEntryType(), entity.getExt(), entity.getMimeType(), entity.getSizeBytes(),
                    entity.getSource(), entity.getSourceRef(), entity.isReferenced(),
                    PreviewKind.of(entity.getMimeType(), entity.getExt()),
                    entity.getUpdatedAt() == null ? null : entity.getUpdatedAt().toString());
        }
    }

    /** 目录内容：当前目录 + 面包屑 + 条目（T-M1-09 前端文件中心直接渲染） */
    public record DirectoryView(
            String workspaceId,
            String path,
            List<Breadcrumb> breadcrumbs,
            List<FileView> entries,
            int total
    ) {
    }

    /** 面包屑单节 */
    public record Breadcrumb(String name, String path) {
    }

    /** 重命名 / 移动请求 */
    public record MoveRequest(
            String targetPath
    ) {
    }

    public record RenameRequest(
            String newName
    ) {
    }

    /** 新建目录请求 */
    public record MkdirRequest(
            String parentPath,
            String name
    ) {
    }

    /** 上传结果（多文件上传逐条返回，失败项带原因，不静默失败） */
    public record UploadResult(
            String name,
            String path,
            boolean success,
            String message
    ) {
    }

    /** 文件内容（预览 / 下载用） */
    public record FileContent(
            String name,
            String path,
            String mimeType,
            long sizeBytes,
            byte[] data
    ) {
    }

    /**
     * 预览类型判定（T-M1-12）：图片 / PDF / 文本 / Markdown / 其他，
     * 前端据此选择预览组件，避免下载整包。
     */
    public static final class PreviewKind {
        private PreviewKind() {
        }

        public static String of(String mimeType, String ext) {
            String mime = mimeType == null ? "" : mimeType.toLowerCase();
            String suffix = ext == null ? "" : ext.toLowerCase();
            if (mime.startsWith("image/") || List.of("png", "jpg", "jpeg", "gif", "webp", "svg").contains(suffix)) {
                return "IMAGE";
            }
            if (mime.equals("application/pdf") || "pdf".equals(suffix)) {
                return "PDF";
            }
            if (mime.startsWith("text/markdown") || "md".equals(suffix) || "markdown".equals(suffix)) {
                return "MARKDOWN";
            }
            if (mime.startsWith("text/") || List.of("txt", "log", "json", "yaml", "yml", "csv", "sql", "java",
                    "py", "ts", "vue", "xml", "html", "css", "js").contains(suffix)) {
                return "TEXT";
            }
            return "OTHER";
        }
    }
}
