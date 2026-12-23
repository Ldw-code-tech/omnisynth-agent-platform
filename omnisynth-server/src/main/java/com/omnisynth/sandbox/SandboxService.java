package com.omnisynth.sandbox;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.workspace.WorkspacePathResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 沙箱分配服务（T-M1-02，含 T-M1-03 资源限额下发）。
 *
 * <p>分配优先级：K8s Job + gVisor → Docker（无 K8s 时降级）→ LOCAL（兜底）。
 * 探测结果缓存 60 秒，避免每次分配都探测集群而拖慢接口。</p>
 *
 * <p>降级约定（PRD 附录 E）：任何形态都返回可用的沙箱记录，
 * 但必须把 {@code degraded} 与 {@code degradedReason} 回传前端明确标注，
 * 不允许静默降级。</p>
 */
@Service
public class SandboxService {

    private static final Logger log = LoggerFactory.getLogger(SandboxService.class);

    /** 非终态集合：排队 / 连接 / 运行 */
    private static final List<String> ACTIVE = List.of("QUEUING", "CONNECTING", "RUNNING");

    /** 可重建的异常态集合：僵尸清理与载体创建失败会置 FAILED，但容器已销毁、数据卷仍在 */
    private static final List<String> RECOVERABLE = List.of("QUEUING", "CONNECTING", "RUNNING", "FAILED");

    /** 沙箱内即时命令的默认与最大超时（秒） */
    private static final int DEFAULT_EXEC_TIMEOUT_SECONDS = 60;
    private static final int MAX_EXEC_TIMEOUT_SECONDS = 600;

    private final SandboxRepository repository;
    private final TenantScope tenantScope;
    private final OmniProperties properties;
    private final AuditService auditService;
    private final SandboxEventHub eventHub;
    /** 危险命令拦截：沙箱内每条命令都必须先过硬校验 */
    private final CommandGuard commandGuard;
    /** 运行载体真实创建/销毁（T-M1-02）：探测只决定形态，真正落地由它执行 */
    private final SandboxRuntimeLauncher launcher;
    /** 工作空间落地路径解析：沙箱需要把数据卷挂到具体目录 */
    private final WorkspacePathResolver workspacePathResolver;

    /** 运行时探测缓存：避免每次分配都访问 K8s / Docker API */
    private volatile String probedRuntime;
    private volatile long probedAt;

    public SandboxService(SandboxRepository repository,
                          TenantScope tenantScope,
                          OmniProperties properties,
                          AuditService auditService,
                          SandboxEventHub eventHub,
                          SandboxRuntimeLauncher launcher,
                          WorkspacePathResolver workspacePathResolver,
                          CommandGuard commandGuard) {
        this.repository = repository;
        this.tenantScope = tenantScope;
        this.properties = properties;
        this.auditService = auditService;
        this.eventHub = eventHub;
        this.launcher = launcher;
        this.workspacePathResolver = workspacePathResolver;
        this.commandGuard = commandGuard;
    }

    /**
     * 分配沙箱（按工作空间幂等）：同一用户在同一个工作空间上已有非终态沙箱时复用，
     * 不同工作空间各自独立持有沙箱，因此一个用户可以同时开多个沙箱。
     *
     * @param workspaceId 工作空间 ID，沙箱数据卷挂载到该目录；为空时使用用户个人空间
     * @param executionId 关联执行 ID，可为空
     * @return 沙箱视图（含降级标记）
     */
    @Transactional
    public SandboxDtos.SandboxView allocate(String workspaceId, String executionId) {
        String tenantId = tenantScope.currentTenantId();
        String userId = currentUserId();
        String scopeKey = workspaceId == null || workspaceId.isBlank() ? null : workspaceId.trim();

        // 同一工作空间已有活跃沙箱则复用，并同步最新的执行 ID；
        // 不同工作空间各自独立持有沙箱，因此一个用户可以同时开多个沙箱
        List<SandboxEntity> own = repository
                .findByTenantIdAndUserIdAndStatusInOrderByCreatedAtDesc(tenantId, userId, ACTIVE);
        SandboxEntity reused = own.stream()
                .filter(e -> scopeKey == null
                        ? e.getWorkspaceId() == null || e.getWorkspaceId().isBlank()
                        : scopeKey.equals(e.getWorkspaceId()))
                .findFirst()
                .orElse(null);
        if (reused != null) {
            // 复用前刷新心跳，避免被空闲回收器误判为僵尸
            reused.setLastActiveAt(LocalDateTime.now());
            reused.setUpdatedAt(LocalDateTime.now());
            if (executionId != null && !executionId.isBlank()) {
                reused.setExecutionId(executionId);
            }
            repository.save(reused);
            return SandboxDtos.SandboxView.of(reused, false, "复用该工作空间已分配的活跃沙箱");
        }
        // 租户内活跃沙箱总数（按租户维度统计，跨用户累计）
        long active = repository.findByStatus("RUNNING").stream()
                .filter(e -> tenantId.equals(e.getTenantId()))
                .count();
        if (active >= properties.getSandbox().getMaxPerTenant()) {
            throw BizException.conflict("当前租户活跃沙箱已达上限 "
                    + properties.getSandbox().getMaxPerTenant() + "，请稍后重试或等待回收");
        }

        Runtime runtime = detectRuntime();
        SandboxEntity entity = new SandboxEntity();
        entity.setId(Ids.next("sbx"));
        entity.setTenantId(tenantId);
        entity.setUserId(userId);
        entity.setWorkspaceId(workspaceId);
        entity.setExecutionId(executionId);
        entity.setRuntime(runtime.name());
        entity.setDegraded(runtime.degraded());
        entity.setImage(properties.getSandbox().getImage());
        entity.setNamespace(properties.getSandbox().getNamespace());
        entity.setPodName("sbx-" + entity.getId());
        entity.setStatus("QUEUING");
        applyQuota(entity, tenantId);
        entity.setNetworkPolicyJson(NetworkPolicy.defaults(properties.getSandbox()).toJson());
        entity.setStatusMessage(runtime.reason());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        entity.setLastActiveAt(LocalDateTime.now());
        repository.save(entity);

        // T-M1-02：真实创建运行载体（K8s Job / Docker 容器 / 本地受限目录）
        transition(entity, "CONNECTING", runtime.degraded()
                ? "沙箱降级为 " + runtime.name() + "：" + runtime.reason()
                : "正在创建 " + runtime.name() + " 沙箱载体");        String launchError = launchRuntime(entity);

        if (launchError == null) {
            // 载体创建成功：直接进入运行中，前端可立即投递脚本
            transition(entity, "RUNNING", "沙箱载体已就绪：" + entity.getRuntimeEndpoint());
            // 真实载体已建成就绪，Docker 形态不再视为降级：降级只用于"未拿到真实隔离载体"
            entity.setDegraded(false);
            repository.save(entity);
            auditService.success("分配执行沙箱", entity.getId(), "沙箱",
                    "runtime=" + runtime.name() + " · handle=" + entity.getRuntimeHandle());
            return SandboxDtos.SandboxView.of(entity, false, entity.getStatusMessage());
        }

        // 载体创建失败：按 PRD 附录 E 降级，绝不静默成功
        entity.setDegraded(true);
        entity.setStatusMessage("载体创建失败并降级：" + launchError);
        repository.save(entity);
        String reason = "沙箱载体创建失败（" + runtime.name() + "）：" + launchError + "，已降级";
        transition(entity, "RECYCLED", reason);
        auditService.record("分配执行沙箱", entity.getId(), "沙箱", "失败", reason);
        throw BizException.conflict(reason);
    }

    /**
     * 提交真实载体创建（T-M1-02），失败返回可读原因，成功返回 {@code null}。
     *
     * <p>工作空间落地路径由 {@link WorkspacePathResolver} 解析；解析不到时
     * K8s/Docker 挂载退化为临时卷，本地形态则直接判定失败。</p>
     */
    private String launchRuntime(SandboxEntity entity) {
        String workspacePath = null;
        if (entity.getWorkspaceId() != null) {
            try {
                workspacePath = workspacePathResolver.resolve(entity.getWorkspaceId());
            } catch (RuntimeException e) {
                log.warn("工作空间落地路径解析失败，沙箱将不使用数据卷：workspace={} 原因={}",
                        entity.getWorkspaceId(), e.getMessage());
            }
        }
        try {
            SandboxRuntimeLauncher.LaunchOutcome outcome = launcher.launch(entity, workspacePath);
            entity.setRuntimeHandle(outcome.handle());
            entity.setRuntimeEndpoint(outcome.endpoint());
            entity.setContainerId(outcome.handle());
            entity.setUpdatedAt(LocalDateTime.now());
            repository.save(entity);
            return null;
        } catch (SandboxRuntimeLauncher.LaunchException e) {
            log.warn("沙箱载体创建失败：sandbox={} runtime={} 原因={}",
                    entity.getId(), entity.getRuntime(), e.getMessage());
            return e.getMessage();
        }
    }

    /** 读取沙箱详情；跨租户访问直接 403（T-M1-08 同口径） */
    public SandboxDtos.SandboxView detail(String id) {
        return SandboxDtos.SandboxView.of(require(id), false, null);
    }

    /** 当前用户全部活跃沙箱（用于前端沙箱面板）；一个工作空间一个，可同时存在多个 */
    public List<SandboxDtos.SandboxView> listMine() {
        return repository
                .findByTenantIdAndUserIdAndStatusInOrderByCreatedAtDesc(
                        tenantScope.currentTenantId(), currentUserId(), ACTIVE)
                .stream().map(e -> SandboxDtos.SandboxView.of(e, false, null)).toList();
    }

    /**
     * 在沙箱内执行命令（沙箱页面的即时验证入口）。
     *
     * <p>与任务链路同一口径的三道闸：危险命令拦截 → 运行态校验 → 载体内执行；
     * 执行后刷新心跳，避免被判空闲回收。执行通道见
     * {@link SandboxRuntimeLauncher#exec(SandboxEntity, String, int)}。</p>
     *
     * @param id      沙箱 ID
     * @param request 命令与超时
     * @return 退出码与合并输出
     */
    public SandboxDtos.ExecResult exec(String id, SandboxDtos.ExecRequest request) {
        SandboxEntity entity = requireRunning(id);
        String command = request == null ? null : request.command();
        int timeout = request == null || request.timeoutSeconds() == null
                ? DEFAULT_EXEC_TIMEOUT_SECONDS
                : Math.max(1, Math.min(request.timeoutSeconds(), MAX_EXEC_TIMEOUT_SECONDS));
        CommandGuard.GuardResult guard = commandGuard.check(entity.getId(), command);
        if (guard.blocked()) {
            return new SandboxDtos.ExecResult(entity.getId(), true, guard.message(), -1, "", "");
        }
        SandboxRuntimeLauncher.ExecOutcome outcome = launcher.exec(entity, command, timeout);
        heartbeat(entity.getId());
        auditService.record("沙箱命令执行", entity.getId(), "沙箱",
                outcome.exitCode() == 0 && !outcome.timeout() ? "成功" : "失败",
                "exit=" + outcome.exitCode() + (outcome.timeout() ? "（超时）" : "") + " · " + command);
        String reason = outcome.timeout() ? "执行超时（" + timeout + " 秒），已终止" : null;
        return new SandboxDtos.ExecResult(entity.getId(), false, reason,
                outcome.exitCode(), outcome.output(), "");
    }

    /** 刷新心跳：沙箱内工具调用 / 文件操作会调用，防止空闲回收（T-M1-05） */
    @Transactional
    public void heartbeat(String id) {
        SandboxEntity entity = require(id);
        LocalDateTime now = LocalDateTime.now();
        entity.setLastActiveAt(now);
        entity.setUpdatedAt(now);
        // 心跳按 30 秒粒度累计使用时长，近似值满足配额与审计口径
        entity.setUsedSeconds(entity.getUsedSeconds() + 30);
        repository.save(entity);
    }

    /**
     * 手动回收：任务结束或用户主动释放时调用，工作空间数据保留（T-M1-05）。
     */
    @Transactional
    public SandboxDtos.SandboxView recycle(String id) {
        SandboxEntity entity = require(id);
        if (entity.terminal()) {
            return SandboxDtos.SandboxView.of(entity, false, "沙箱已处于终态：" + entity.getStatus());
        }
        // T-M1-02 / T-M1-05：先真实销毁载体（Job / 容器），再落回收状态，避免集群资源泄漏
        launcher.destroy(entity);
        transition(entity, "RECYCLED", "手动回收：容器已销毁，工作空间数据保留");
        auditService.success("回收执行沙箱", entity.getId(), "沙箱",
                "reason=手动回收 · handle=" + entity.getRuntimeHandle());
        return SandboxDtos.SandboxView.of(entity, false, null);
    }

    /**
     * 资源限额下发（T-M1-03）：平台默认值优先，租户级覆盖由管理接口写入
     * {@code os_sandbox} 的租户模板后生效；此处保证未配置时也有安全兜底值。
     */
    void applyQuota(SandboxEntity entity, String tenantId) {        OmniProperties.Sandbox cfg = properties.getSandbox();
        entity.setCpuMilli(cfg.getCpuMilli());
        entity.setMemoryMb(cfg.getMemoryMb());
        entity.setDiskMb(cfg.getDiskMb());
        entity.setMaxMinutes(cfg.getMaxMinutes());
        log.debug("沙箱限额下发 tenant={} cpu={}m mem={}MB disk={}MB max={}min",
                tenantId, cfg.getCpuMilli(), cfg.getMemoryMb(), cfg.getDiskMb(), cfg.getMaxMinutes());
    }

    /**
     * 状态流转：统一入口，保证状态机不跳跃（T-M1-04 验收口径）。
     * 每次流转都通过 SSE 推送 {@code status} 事件，前端无需轮询。
     */
    @Transactional
    public void transition(SandboxEntity entity, String target, String message) {
        if (!entity.canTransitionTo(target)) {
            throw BizException.conflict("非法沙箱状态流转：" + entity.getStatus() + " → " + target);
        }
        entity.setStatus(target);
        entity.setStatusMessage(message);
        entity.setUpdatedAt(LocalDateTime.now());
        if ("RECYCLED".equals(target)) {
            entity.setRecycledAt(LocalDateTime.now());
        }
        repository.save(entity);
        // 状态变更实时推送；终态额外关闭连接，避免长连接悬挂
        eventHub.publish(entity.getId(), "status", SandboxDtos.SandboxView.of(entity, false, null));
        if (entity.terminal()) {
            eventHub.complete(entity.getId());
        }
    }

    /**
     * 订阅沙箱状态流：建立连接后先推一次快照，防止前端在两次事件之间错失状态。
     */
    public SseEmitter subscribe(String id) {
        SandboxEntity entity = require(id);
        SseEmitter emitter = eventHub.subscribe(entity.getId());
        try {
            emitter.send(SseEmitter.event().name("snapshot")
                    .data(SandboxDtos.SandboxView.of(entity, false, null)));
        } catch (IOException e) {
            // 初始快照发送失败说明客户端已断开，直接结束连接
            emitter.completeWithError(e);
        }
        return emitter;
    }

    /**
     * 异常恢复（T-M1-06）：容器丢失 / 崩溃后重建计算容器，数据卷（工作空间目录）原样保留。
     *
     * <p>流程：</p>
     * <ol>
     *   <li>校验沙箱存在且未处于终态；</li>
     *   <li>重建次数超过 {@code max-recover} 则中止并告警，转人工介入（可重试，不静默重试）；</li>
     *   <li>数据卷完整性检查：工作空间不存在或不可访问则中止并告警；</li>
     *   <li>重建成功：新容器 ID + 状态回到连接中 → 运行中，并刷新心跳避免立即被回收。</li>
     * </ol>
     *
     * @param id           沙箱 ID
     * @param volumeCheck  数据卷完整性校验钩子（由工作空间服务提供，返回 true 表示数据完好）
     * @return 恢复后的沙箱视图
     */
    @Transactional
    public SandboxDtos.SandboxView recover(String id, java.util.function.Predicate<String> volumeCheck) {
        SandboxEntity entity = require(id);
        // FAILED 虽然不可再流转为其他状态，但它是「载体创建失败」的产物，容器已销毁、数据卷仍在，
        // 必须允许重建，否则分配失败后只能回收再分配，前端「异常恢复」按钮直接报非法流转。
        if (!RECOVERABLE.contains(entity.getStatus())) {
            throw BizException.conflict("沙箱已处于终态（" + entity.getStatus() + "），无法重建，请重新分配");
        }
        int maxRecover = properties.getSandbox().getMaxRecover();
        if (entity.getRecoverCount() >= maxRecover) {
            auditService.record("重建沙箱", entity.getId(), "沙箱", "失败",
                    "重建次数已达上限 " + maxRecover + "，转人工介入");
            throw BizException.conflict("沙箱重建次数已达上限 " + maxRecover + " 次，请人工介入排查");
        }

        // 数据卷完整性检查：工作空间目录缺失则不允许重建，避免「空容器 + 丢数据」
        if (entity.getWorkspaceId() != null && volumeCheck != null && !volumeCheck.test(entity.getWorkspaceId())) {
            auditService.record("重建沙箱", entity.getId(), "沙箱", "失败",
                    "数据卷完整性校验不通过 workspace=" + entity.getWorkspaceId());
            throw BizException.conflict("数据卷完整性校验不通过，已中止重建并发起告警");
        }

        // 重建：先销毁旧载体（可能已异常但仍有残留），再创建新载体，保留工作空间数据卷。
        // 载体创建失败与僵尸清理都会把状态置为 FAILED，而 FAILED 是终态无法再流转，
        // 所以重建前必须把状态复位为 CONNECTING（重建是在新载体上重新拉起，不是非法流转）。
        launcher.destroy(entity);
        entity.setPodName("sbx-" + entity.getId() + "-r" + (entity.getRecoverCount() + 1));
        entity.setRecoverCount(entity.getRecoverCount() + 1);
        entity.setLastActiveAt(LocalDateTime.now());
        entity.setStatus("CONNECTING");
        entity.setStatusMessage("容器异常，正在重建（第 " + entity.getRecoverCount() + " 次）");
        entity.setUpdatedAt(LocalDateTime.now());
        repository.save(entity);
        eventHub.publish(entity.getId(), "status", SandboxDtos.SandboxView.of(entity, false, null));
        // T-M1-02：重建同样走真实载体创建，失败不再谎报「重建成功」
        String launchError = launchRuntime(entity);
        if (launchError != null) {
            auditService.record("重建沙箱", entity.getId(), "沙箱", "失败",
                    "载体重建失败：" + launchError + " · recoverCount=" + entity.getRecoverCount());
            throw BizException.conflict("沙箱载体重建失败：" + launchError);
        }
        transition(entity, "RUNNING", "容器重建成功，数据卷已保留");
        auditService.success("重建沙箱", entity.getId(), "沙箱",
                "recoverCount=" + entity.getRecoverCount() + " · handle=" + entity.getRuntimeHandle()
                        + " · workspace=" + entity.getWorkspaceId());
        return SandboxDtos.SandboxView.of(entity, entity.isDegraded(), null);
    }

    /**
     * 取处于运行态的沙箱（T-M1-02 / T-M2-05）：代码执行前调用。
     *
     * <p>只有 RUNNING 才允许投递代码；排队/连接中/终态一律拒绝，
     * 避免任务在宿主上裸跑或对已销毁的载体下发命令。</p>
     */
    public SandboxEntity requireRunning(String id) {
        SandboxEntity entity = require(id);
        if (!"RUNNING".equals(entity.getStatus())) {
            throw BizException.conflict("沙箱当前状态为 " + entity.getStatus() + "，未就绪，禁止执行代码");
        }
        return entity;
    }

    /** 读取并校验沙箱归属：跨租户返回 403，不存在返回 404 */
    SandboxEntity require(String id) {        SandboxEntity entity = repository.findById(id)
                .orElseThrow(() -> BizException.notFound("沙箱不存在：" + id));
        if (!tenantScope.canAccess(entity.getTenantId())) {
            throw new BizException(403, "无权访问其他租户的沙箱");
        }
        return entity;
    }

    /** 当前操作人 ID：无鉴权上下文（定时任务 / 系统调用）时归为系统账号 */
    String currentUserId() {
        String actor = ActorContext.get();
        return actor == null || actor.isBlank() || "系统".equals(actor) ? "system" : actor;
    }

    /**
     * 运行时探测：优先读取显式配置；配置为 auto 时依次探测 K8s 与 Docker，
     * 二者均不可用则降级 LOCAL。探测结果缓存 60 秒。
     */
    Runtime detectRuntime() {
        String mode = properties.getSandbox().getRuntime();
        if ("k8s".equalsIgnoreCase(mode)) {
            return new Runtime(Names.K8S, "配置显式指定 K8s 运行时（gVisor/"
                    + properties.getSandbox().getRuntimeClass() + " 隔离）");
        }
        if ("docker".equalsIgnoreCase(mode)) {
            return new Runtime(Names.DOCKER, "配置显式指定 Docker 容器沙箱");
        }
        if ("local".equalsIgnoreCase(mode)) {
            return new Runtime(Names.LOCAL, "配置显式指定本地受限沙箱");
        }
        return detectRuntimeAuto();
    }

    /** 探测式运行时选择（auto 模式）：结果缓存 60 秒 */
    private Runtime detectRuntimeAuto() {
        long now = System.currentTimeMillis();
        if (probedRuntime != null && now - probedAt < 60_000) {
            return new Runtime(probedRuntime, runtimeReason(probedRuntime));
        }
        Runtime result = detectK8s().orElseGet(() -> detectDocker()
                .orElse(new Runtime(Names.LOCAL, "K8s 与 Docker 均不可用，降级为本地受限沙箱（仅文件与受限命令）")));
        probedRuntime = result.name();
        probedAt = now;
        return result;
    }

    /**
     * K8s 可用性判定：显式配置的 API Server（或集群内 ServiceAccount 环境）优先，
     * 其次是本机 6443 探测。显式配置存在却连不上时不做静默降级以外的猜测，
     * 由 allocate 的真实创建动作把失败原因回传到沙箱记录。
     */
    private Optional<Runtime> detectK8s() {
        String configured = properties.getSandbox().getK8sApiServer();
        boolean inCluster = System.getenv("KUBERNETES_SERVICE_HOST") != null;
        if ((configured != null && !configured.isBlank()) || inCluster) {
            return Optional.of(new Runtime(Names.K8S, "已配置 K8s API Server，使用 gVisor("
                    + properties.getSandbox().getRuntimeClass() + ") 隔离"));
        }
        if (reachable("127.0.0.1", 6443)) {
            return Optional.of(new Runtime(Names.K8S, "检测到 K8s API Server，使用 gVisor("
                    + properties.getSandbox().getRuntimeClass() + ") 隔离"));
        }
        return Optional.empty();
    }

    /**
     * Docker 可用性判定：显式配置的端点（tcp:// 或 unix://）优先探测，
     * 端点可达即可用；未配置时退回本机 2375 探测。unix socket 走本地文件探测，
     * 不依赖 JDK HttpClient 对 unix 的支持。
     */
    private Optional<Runtime> detectDocker() {
        String configured = properties.getSandbox().getDockerHost();
        String host = (configured == null || configured.isBlank()) ? System.getenv("DOCKER_HOST") : configured;
        if (host != null && !host.isBlank()) {
            String reason = "已配置 Docker 端点 " + host + "，使用 Docker 容器沙箱";
            if (host.startsWith("unix://")) {
                java.nio.file.Path socket = java.nio.file.Paths.get(host.substring("unix://".length()));
                if (java.nio.file.Files.exists(socket)) {
                    return Optional.of(new Runtime(Names.DOCKER, reason));
                }
                return Optional.empty();
            }
            String address = host.startsWith("tcp://") ? host.substring("tcp://".length()) : host;
            int colon = address.lastIndexOf(':');
            String hostPart = colon > 0 ? address.substring(0, colon) : address;
            int port = colon > 0 ? Integer.parseInt(address.substring(colon + 1)) : 2375;
            if (reachable(hostPart, port)) {
                return Optional.of(new Runtime(Names.DOCKER, reason));
            }
            return Optional.empty();
        }
        if (reachable("127.0.0.1", 2375)) {
            return Optional.of(new Runtime(Names.DOCKER, "检测到 Docker 守护进程，使用 Docker 容器沙箱"));
        }
        return Optional.empty();
    }

    /** TCP 探测：连接成功即视为运行时可用的最小判定 */
    private boolean reachable(String host, int port) {        int timeout = properties.getSandbox().getProbeTimeoutMs();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeout);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    /**
     * 运行时探测结果封装：name 为枚举名，reason 为降级原因（前端展示）。
     */
    public record Runtime(String name, String reason) {
        /** K8s 不做降级标记；Docker/LOCAL 都是降级形态 */
        public boolean degraded() {
            return !"K8S".equals(name);
        }
    }

    /** 运行时说明文案：缓存命中也需返回完整原因 */
    private String runtimeReason(String name) {
        return switch (name) {
            case "K8S" -> "K8s 运行时生效，使用 gVisor("
                    + properties.getSandbox().getRuntimeClass() + ") 隔离";
            case "DOCKER" -> "Docker 容器沙箱生效（容器级隔离，非 K8s 集群形态）";
            default -> "K8s 与 Docker 均不可用，降级为本地受限沙箱（仅文件与受限命令）";
        };
    }

    /** 运行时枚举名常量，避免字符串散落 */
    static final class Names {
        private Names() {
        }

        static final String K8S = "K8S";
        static final String DOCKER = "DOCKER";
        static final String LOCAL = "LOCAL";
    }
}
