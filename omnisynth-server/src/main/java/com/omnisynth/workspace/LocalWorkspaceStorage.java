package com.omnisynth.workspace;

import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * 本地文件系统存储实现（M1 / T-M1-07 的降级后端）。
 *
 * <p>目录结构：{@code <localRoot>/<key>}，key 由服务层生成（含租户/空间前缀）。
 * 生产环境未配置 MinIO 时使用；本地联调与单测默认使用此后端，零外部依赖。</p>
 *
 * <p>安全约束：key 禁止包含 {@code ..} 与绝对路径分隔，防止路径穿越。</p>
 */
@Component
public class LocalWorkspaceStorage implements WorkspaceStorage {

    private static final Logger log = LoggerFactory.getLogger(LocalWorkspaceStorage.class);

    private final Path root;

    public LocalWorkspaceStorage(OmniProperties properties) {
        this.root = Paths.get(properties.getWorkspace().getLocalRoot()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            // 启动期创建失败不阻断启动，首次写入时会再次尝试并抛 500
            log.warn("本地工作空间根目录创建失败：{}", root);
        }
    }

    @Override
    public String backend() {
        return "LOCAL";
    }

    @Override
    public boolean available() {
        return Files.isDirectory(root) && Files.isWritable(root);
    }

    @Override
    public void put(String key, InputStream content, long size, String contentType) {
        Path target = resolve(key);
        try {
            Files.createDirectories(target.getParent());
            // 先写临时文件再原子替换，避免写入中断留下半截文件
            Path temp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.copy(content, temp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new BizException(500, "本地文件写入失败：" + e.getMessage());
        }
    }

    @Override
    public InputStream get(String key) {
        Path target = resolve(key);
        try {
            return Files.newInputStream(target);
        } catch (IOException e) {
            throw BizException.notFound("文件不存在或已被清理：" + key);
        }
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            log.warn("本地文件删除失败：{}", key);
        }
    }

    @Override
    public boolean exists(String key) {
        return Files.isRegularFile(resolve(key));
    }

    @Override
    public String description() {
        return "本地文件系统存储（" + root + "）";
    }

    /** key → 绝对路径，并校验不越界 */
    private Path resolve(String key) {
        if (key == null || key.isBlank() || key.contains("..")) {
            throw BizException.badRequest("非法的存储键");
        }
        Path candidate = root.resolve(key).normalize();
        if (!candidate.startsWith(root)) {
            throw BizException.badRequest("非法的存储路径");
        }
        return candidate;
    }
}
