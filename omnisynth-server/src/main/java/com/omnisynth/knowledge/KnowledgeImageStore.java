package com.omnisynth.knowledge;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * 知识库图片留存（T-KB-13）。
 *
 * <p>解析阶段抽出的图片按内容哈希落盘，切片只记相对路径：</p>
 * <ul>
 *   <li>相同图片只存一份，含图文档重复上传不重复占用卷空间；</li>
 *   <li>画廊与检索缩略图按切片 {@code media_url} 回读二进制；</li>
 *   <li>落盘失败不阻断入库，图片降级为「只有描述与 OCR」的纯文本切片。</li>
 * </ul>
 *
 * <p>存储目录沿用 {@code omnisynth.knowledge.file-store-dir}，挂在持久化卷上，
 * 图片统一落在 {@code images/<kbId>/} 子目录，便于按知识库清理。</p>
 */
@Slf4j
@Component
public class KnowledgeImageStore {

    @Value("${omnisynth.knowledge.file-store-dir:/app/data/knowledge-files}")
    private String storeDir;

    private final KnowledgeFileStore fileStore;

    public KnowledgeImageStore(KnowledgeFileStore fileStore) {
        this.fileStore = fileStore;
    }

    /**
     * 保存图片，返回可回读的相对路径（{@code images/<kbId>/<hash>.<ext>}）。
     *
     * @param kbId  知识库 ID
     * @param bytes 图片二进制
     * @param ext   扩展名（png / jpg / jpeg / gif / bmp / webp）
     * @return 相对路径；保存失败返回 null
     */
    public String save(String kbId, byte[] bytes, String ext) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        String hash = fileStore.hashOf(bytes);
        if (hash == null) {
            return null;
        }
        String safeExt = safeExt(ext);
        String relative = "images/" + kbId + "/" + hash + (safeExt.isEmpty() ? "" : "." + safeExt);
        Path target = Paths.get(storeDir).resolve(relative);
        try {
            Files.createDirectories(target.getParent());
            if (!Files.exists(target)) {
                Path tmp = Files.createTempFile(target.getParent(), "img-", ".tmp");
                Files.write(tmp, bytes);
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            }
            return relative;
        } catch (IOException e) {
            log.warn("图片落盘失败（降级为纯文本切片）：kb={} err={}", kbId, e.getMessage());
            return null;
        }
    }

    /** 按相对路径回读图片，不存在或读取失败返回 null */
    public byte[] read(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return null;
        }
        Path target = Paths.get(storeDir).resolve(relativePath);
        try {
            return Files.exists(target) ? Files.readAllBytes(target) : null;
        } catch (IOException e) {
            log.warn("图片回读失败：path={} err={}", relativePath, e.getMessage());
            return null;
        }
    }

    /** 路径扩展名（小写、无点），用于推断 MIME */
    public static String extOfPath(String path) {
        if (path == null) {
            return "";
        }
        int dot = path.lastIndexOf('.');
        return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 扩展名转 MIME：未知类型按二进制流返回 */
    public static String contentTypeOf(String ext) {
        String value = safeExt(ext);
        return switch (value) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "bmp" -> "image/bmp";
            case "webp" -> "image/webp";
            default -> "application/octet-stream";
        };
    }

    private static String safeExt(String ext) {
        if (ext == null) {
            return "";
        }
        return ext.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
