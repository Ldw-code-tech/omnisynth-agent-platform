package com.omnisynth.workspace;

import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 工作空间落地路径解析（T-M1-02 配套）。
 *
 * <p>沙箱创建真实载体时需要一个「宿主目录」作为数据卷挂载点，
 * 这样容器内 /workspace 与文件中心看到的是同一份数据，回收容器不丢文件。</p>
 *
 * <p>只有在<b>本地存储后端</b>下才能给出确定路径：对象存储（MinIO）是远端，
 * 无法当作 K8s hostPath / Docker bind 挂载，此时返回 {@code null}，
 * 由沙箱退化为临时卷并在状态里说明。</p>
 */
@Component
public class WorkspacePathResolver {

    private final LocalWorkspaceStorage localStorage;
    private final WorkspaceRepository workspaceRepository;
    private final OmniProperties properties;

    public WorkspacePathResolver(LocalWorkspaceStorage localStorage,
                                 WorkspaceRepository workspaceRepository,
                                 OmniProperties properties) {
        this.localStorage = localStorage;
        this.workspaceRepository = workspaceRepository;
        this.properties = properties;
    }

    /**
     * 解析工作空间在宿主上的目录路径。
     *
     * <p>本地存储的目录结构为 {@code <localRoot>/<tenantId>/<workspaceId>}，
     * 因此需要从工作空间实体取真实租户，不能凭空拼接。</p>
     *
     * @param workspaceId 工作空间 ID
     * @return 绝对路径；对象存储后端 / 空间不存在 / 无 ID 时返回 {@code null}（调用方按临时卷处理）
     */
    public String resolve(String workspaceId) {
        if (workspaceId == null || workspaceId.isBlank() || !localStorage.available()) {
            return null;
        }
        return workspaceRepository.findById(workspaceId)
                .map(entity -> {
                    Path root = Paths.get(properties.getWorkspace().getLocalRoot())
                            .toAbsolutePath().normalize();
                    return root.resolve(entity.getTenantId()).resolve(entity.getId()).toString();
                })
                .orElse(null);
    }
}
