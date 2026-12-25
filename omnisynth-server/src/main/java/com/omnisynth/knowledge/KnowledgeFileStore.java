package com.omnisynth.knowledge;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 知识库原始文件留存（T-KB-04）。
 *
 * <p>问题背景：本地上传的文档在请求结束后原始字节即被丢弃，
 * 解析失败时 {@code refetch} 无法回溯，只能提示用户重新上传。
 * 而上传恰恰是最主要的使用场景，这个限制让「重试」按钮对上传类文档形同虚设。</p>
 *
 * <p>方案：上传时把原始文件按内容哈希落盘，文档表记录相对路径
 * （{@code sourcePath}）；重试时按路径读回原始字节重新解析。
 * 相同内容只落一份，天然具备去重效果。</p>
 *
 * <p>存储位置由 {@code omnisynth.knowledge.file-store-dir} 配置，
 * 容器部署时挂在持久化卷上。</p>
 */
@Slf4j
@Component
public class KnowledgeFileStore {

    /** 留存目录：容器内默认 /app/data/knowledge-files，落在 docker-compose 的 server-data 卷上 */
    @Value("${omnisynth.knowledge.file-store-dir:/app/data/knowledge-files}")
    private String storeDir;

    /**
     * 保存原始文件，返回可直接回读的相对路径。
     *
     * <p>文件以 {@code <kbId>/<sha256前32位>.<ext>} 命名：
     * 按知识库分目录便于清理，按内容哈希命名避免重复占用空间。</p>
     *
     * <p>落盘失败不阻断上传主流程——留存是「重试能力」的增强，
     * 不能因为它反而让正常上传失败，此时记日志并返回 null。</p>
     */
    public String save(String kbId, String fileName, byte[] content, String contentHash) {
        if (content == null || content.length == 0 || contentHash == null) {
            return null;
        }
        String ext = extensionOf(fileName);
        String relative = kbId + "/" + contentHash + (ext.isEmpty() ? "" : "." + ext);
        Path target = Paths.get(storeDir).resolve(relative);
        try {
            Files.createDirectories(target.getParent());
            if (!Files.exists(target)) {
                Path tmp = Files.createTempFile(target.getParent(), "upload-", ".tmp");
                Files.write(tmp, content);
                // 原子替换，避免并发写同一哈希时读到半截文件
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            }
            return relative;
        } catch (IOException e) {
            log.warn("留存原始文件失败（不影响上传）：kbId={} file={} err={}",
                    kbId, fileName, e.getMessage());
            return null;
        }
    }

    /** 按相对路径回读原始文件，不存在或读取失败返回 null */
    public byte[] read(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return null;
        }
        Path target = Paths.get(storeDir).resolve(relativePath);
        try {
            return Files.exists(target) ? Files.readAllBytes(target) : null;
        } catch (IOException e) {
            log.warn("回读留存文件失败：path={} err={}", relativePath, e.getMessage());
            return null;
        }
    }

    /** 计算内容哈希（SHA-256 前 32 位十六进制） */
    public String hashOf(byte[] content) {
        if (content == null) {
            return null;
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(content);
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            log.warn("计算内容哈希失败：{}", e.getMessage());
            return null;
        }
    }

    private String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        String ext = fileName.substring(dot + 1).toLowerCase();
        // 只保留安全字符，避免路径穿越
        return ext.replaceAll("[^a-z0-9]", "");
    }
}
