package com.omnisynth.workspace;

import java.io.InputStream;

/**
 * 工作空间存储后端抽象（M1 / T-M1-07）。
 *
 * <p>两个实现：</p>
 * <ul>
 *   <li>{@link LocalWorkspaceStorage}：本地文件系统（默认，未配置对象存储时降级）；</li>
 *   <li>{@link MinioWorkspaceStorage}：S3 兼容对象存储（MinIO），生产标准形态。</li>
 * </ul>
 * <p>业务代码只依赖本接口，因此切换后端只需改配置 {@code omnisynth.workspace.backend}，
 * 不需要改动 {@code WorkspaceService}。</p>
 */
public interface WorkspaceStorage {

    /** 后端名称：LOCAL / MINIO，写入 {@code os_workspace.storage_backend} */
    String backend();

    /** 后端是否可用：配置缺失或探测失败返回 false，服务层据此降级并明确提示 */
    boolean available();

    /** 写入对象：key 由服务层生成（含租户与空间前缀，保证租户隔离） */
    void put(String key, InputStream content, long size, String contentType);

    /** 读取对象流，调用方负责关闭 */
    InputStream get(String key);

    /** 删除对象（不存在不报错，软删除场景幂等） */
    void delete(String key);

    /** 判断对象是否存在（完整性检查 T-M1-06） */
    boolean exists(String key);

    /** 后端说明（降级原因，前端展示） */
    String description();
}
