package com.omnisynth.workspace;

import com.omnisynth.sandbox.SandboxEntity;
import com.omnisynth.sandbox.SandboxRepository;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 工作空间与沙箱的联动助手（M1）。
 *
 * <p>拆分出来的目的：让 {@code WorkspaceService} 与 {@code SandboxService} 不互相依赖成环
 * （沙箱恢复时需要工作空间完整性校验，工作空间活跃时需要刷新沙箱心跳）。</p>
 */
@Component
public class SandboxLauncher {

    /** 沙箱非终态集合 */
    private static final List<String> ACTIVE = List.of("QUEUING", "CONNECTING", "RUNNING");

    private final SandboxRepository sandboxRepository;

    public SandboxLauncher(SandboxRepository sandboxRepository) {
        this.sandboxRepository = sandboxRepository;
    }

    /**
     * 工作空间文件写入后刷新挂载该空间的沙箱心跳（T-M1-05 空闲回收依据）。
     * 无沙箱挂载时静默返回，不影响文件写入主流程。
     */
    public void touchWorkspaceSandbox(String workspaceId) {
        for (SandboxEntity sandbox : sandboxRepository.findByWorkspaceIdAndStatusIn(workspaceId, ACTIVE)) {
            sandbox.setLastActiveAt(LocalDateTime.now());
            sandbox.setUpdatedAt(LocalDateTime.now());
            sandboxRepository.save(sandbox);
        }
    }
}
