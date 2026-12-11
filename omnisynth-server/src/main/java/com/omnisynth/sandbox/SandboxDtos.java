package com.omnisynth.sandbox;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 沙箱对外 DTO（M1）。
 */
public final class SandboxDtos {

    private SandboxDtos() {
    }

    /** 分配请求：可指定工作空间与关联执行 */
    public record AllocateRequest(
            String workspaceId,
            String executionId
    ) {
    }

    /** 沙箱视图：含降级标记与限额，前端沙箱面板直接渲染 */
    public record SandboxView(
            String id,
            String workspaceId,
            String executionId,
            String runtime,
            boolean degraded,
            String status,
            String image,
            String podName,
            int cpuMilli,
            int memoryMb,
            int diskMb,
            int maxMinutes,
            long usedSeconds,
            String statusMessage,
            String degradedReason,
            String createdAt,
            String lastActiveAt
    ) {
        public static SandboxView of(SandboxEntity entity, boolean degraded, String reason) {
            return new SandboxView(
                    entity.getId(),
                    entity.getWorkspaceId(),
                    entity.getExecutionId(),
                    entity.getRuntime(),
                    entity.isDegraded(),
                    entity.getStatus(),
                    entity.getImage(),
                    entity.getPodName(),
                    entity.getCpuMilli(),
                    entity.getMemoryMb(),
                    entity.getDiskMb(),
                    entity.getMaxMinutes(),
                    entity.getUsedSeconds(),
                    entity.getStatusMessage(),
                    reason == null ? entity.getStatusMessage() : reason,
                    entity.getCreatedAt() == null ? null : entity.getCreatedAt().toString(),
                    entity.getLastActiveAt() == null ? null : entity.getLastActiveAt().toString()
            );
        }
    }

    /** 资源限额调整请求（管理接口用，租户级覆盖） */
    public record QuotaRequest(
            Integer cpuMilli,
            Integer memoryMb,
            Integer diskMb,
            Integer maxMinutes
    ) {
    }

    /** 命令执行请求：沙箱内执行受限命令（T-M1-14 由 CommandGuard 前置校验） */
    public record ExecRequest(
            @NotBlank(message = "命令不能为空") String command,
            Integer timeoutSeconds
    ) {
    }

    /** 命令执行结果 */
    public record ExecResult(
            String sandboxId,
            boolean blocked,
            String reason,
            int exitCode,
            String stdout,
            String stderr
    ) {
    }

    /** 网络策略视图：前端「沙箱安全」面板展示 */
    public record NetworkPolicyView(
            String mode,
            List<String> allowedHosts,
            boolean blockPrivate,
            List<Integer> blockedPorts
    ) {
    }
}
