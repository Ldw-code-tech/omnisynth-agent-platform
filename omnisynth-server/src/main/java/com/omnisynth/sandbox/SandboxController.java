package com.omnisynth.sandbox;

import com.omnisynth.common.ApiResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 沙箱接口（M1）。
 *
 * <p>路径约定：{@code /api/v1/sandboxes}，与一期所有业务域保持一致。</p>
 */
@RestController
@RequestMapping("/api/v1/sandboxes")
public class SandboxController {

    private final SandboxService sandboxService;

    public SandboxController(SandboxService sandboxService) {
        this.sandboxService = sandboxService;
    }

    /** 分配（或复用）当前用户的沙箱；返回体含 degraded 标记 */
    @PostMapping("/allocate")
    public ApiResult<SandboxDtos.SandboxView> allocate(
            @RequestBody(required = false) SandboxDtos.AllocateRequest request) {
        SandboxDtos.AllocateRequest safe = request == null
                ? new SandboxDtos.AllocateRequest(null, null)
                : request;
        return ApiResult.ok(sandboxService.allocate(safe.workspaceId(), safe.executionId()));
    }

    /** 我的活跃沙箱列表 */
    @GetMapping
    public ApiResult<List<SandboxDtos.SandboxView>> mySandboxes() {
        return ApiResult.ok(sandboxService.listMine());
    }

    /** 沙箱详情 */
    @GetMapping("/{id}")
    public ApiResult<SandboxDtos.SandboxView> detail(@PathVariable String id) {
        return ApiResult.ok(sandboxService.detail(id));
    }

    /** 心跳续期：沙箱内的工具调用会周期调用，防止空闲回收 */
    @PostMapping("/{id}/heartbeat")
    public ApiResult<Void> heartbeat(@PathVariable String id) {
        sandboxService.heartbeat(id);
        return ApiResult.ok();
    }

    /** 手动回收：任务结束后立即释放资源（T-M1-05 的手动入口） */
    @PostMapping("/{id}/recycle")
    public ApiResult<SandboxDtos.SandboxView> recycle(@PathVariable String id) {
        return ApiResult.ok(sandboxService.recycle(id));
    }

    /**
     * 异常恢复：容器重建 + 数据卷保留 + 完整性检查（T-M1-06）。
     * 重建次数超限或完整性校验失败会返回 409 并写审计，不会静默重试。
     */
    @PostMapping("/{id}/recover")
    public ApiResult<SandboxDtos.SandboxView> recover(@PathVariable String id) {
        return ApiResult.ok(sandboxService.recover(id, null));
    }

    /**
     * 在沙箱内执行命令：用于验证隔离环境可用，也是任务工具调用的统一入口。
     *
     * <p>命中 {@link CommandGuard} 的策略时返回 {@code blocked=true} 与拦截原因，
     * 不抛异常，便于前端直接展示；超时按 {@code timeoutSeconds}（默认 60，上限 600）终止。</p>
     */
    @PostMapping("/{id}/exec")
    public ApiResult<SandboxDtos.ExecResult> exec(@PathVariable String id,
                                                  @RequestBody(required = false) SandboxDtos.ExecRequest request) {
        return ApiResult.ok(sandboxService.exec(id, request));
    }

    /**
     * 沙箱状态事件流（SSE，T-M1-04）。
     *
     * <p>建立连接先收到 {@code snapshot} 事件，随后每次状态流转推送
     * {@code status} 事件；进入终态后服务端主动关闭连接。</p>
     */
    @GetMapping("/{id}/events")
    public SseEmitter events(@PathVariable String id) {
        return sandboxService.subscribe(id);
    }
}
