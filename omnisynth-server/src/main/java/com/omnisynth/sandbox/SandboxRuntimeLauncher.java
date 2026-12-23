package com.omnisynth.sandbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.workspace.WorkspacePathResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 沙箱运行载体创建与销毁（T-M1-02 的真实落地实现）。
 *
 * <p>M1 原先只做「运行时探测 + 记账」，没有真正创建任何载体，
 * 导致回收、重建、审计都指向不存在的容器。本类补齐真实链路：</p>
 *
 * <ul>
 *   <li><b>K8S</b>：调用 K8s API Server 创建 Job（{@code batch/v1}），
 *       容器带 CPU/内存限额、gVisor runtimeClassName、工作空间目录 hostPath 挂载；</li>
 *   <li><b>DOCKER</b>：调用 Docker Engine API（{@code POST /containers/create} + {@code /start}），
 *       带 Memory / NanoCpus 限额与工作空间目录 bind 挂载；</li>
 *   <li><b>LOCAL</b>：在宿主上创建受限执行目录（工作空间下的隐藏执行目录），
 *       作为最后的兜底形态，{@code degraded=true} 并回传原因。</li>
 * </ul>
 *
 * <p>所有创建动作都有超时（{@code launch-timeout-ms}）；创建失败一律抛
 * {@link LaunchException}，由服务层决定是降级还是置失败，绝不静默吞掉。</p>
 */
@Component
public class SandboxRuntimeLauncher {

    private static final Logger log = LoggerFactory.getLogger(SandboxRuntimeLauncher.class);

    /** K8s Job 标签：归属与回收定位依据 */
    private static final String LABEL_APP = "omnisynth-sandbox";
    private static final String LABEL_SANDBOX_ID = "omnisynth.io/sandbox-id";

    /** 单次执行输出保留上限，避免超大日志撑爆响应与内存 */
    private static final int MAX_OUTPUT_CHARS = 8_000;

    private final OmniProperties properties;
    private final ObjectMapper mapper;
    /** 工作空间落地路径解析：本地形态执行时需要定位工作空间目录 */
    private final WorkspacePathResolver workspacePathResolver;
    /** HTTP 客户端按需构建：K8s 走 HTTPS（跳过集群内自签证书校验），Docker 走 http/unix 代理 */
    private volatile HttpClient k8sClient;
    private volatile HttpClient dockerClient;

    public SandboxRuntimeLauncher(OmniProperties properties, ObjectMapper mapper,
                                  WorkspacePathResolver workspacePathResolver) {
        this.properties = properties;
        this.mapper = mapper;
        this.workspacePathResolver = workspacePathResolver;
    }

    /**
     * 创建运行载体。
     *
     * @param entity      沙箱记录（已带 runtime / 限额 / 命名空间 / Pod 名）
     * @param workspacePath 工作空间在宿主上的落地路径（可用时挂载进容器，保证数据一体）
     * @return 载体描述（名称 + 落点），由调用方回填到 {@code runtime_handle / runtime_endpoint}
     */
    public LaunchOutcome launch(SandboxEntity entity, String workspacePath) throws LaunchException {
        return switch (entity.getRuntime()) {
            case "K8S" -> launchK8sJob(entity, workspacePath);
            case "DOCKER" -> launchDockerContainer(entity, workspacePath);
            default -> launchLocalDir(entity, workspacePath);
        };
    }

    /**
     * 销毁运行载体：回收沙箱时必须真实删除载体，否则集群资源会泄漏。
     *
     * <p>幂等：载体不存在（已被外部清理）视为成功，只记日志。</p>
     */
    public void destroy(SandboxEntity entity) {
        if (entity.getRuntimeHandle() == null || entity.getRuntimeHandle().isBlank()) {
            return;
        }
        switch (entity.getRuntime()) {
            case "K8S" -> destroyK8sJob(entity.getRuntimeHandle());
            case "DOCKER" -> destroyDockerContainer(entity.getRuntimeHandle());
            default -> destroyLocalDir(entity.getRuntimeHandle());
        }
    }

    // ============================ K8s Job ============================

    /**
     * 创建 K8s Job。
     *
     * <p>Job 采用 {@code batch/v1}，Pod 模板包含：</p>
     * <ul>
     *   <li>{@code runtimeClassName}：gVisor/Kata 用户态内核隔离，未配置则不加；</li>
     *   <li>resources.limits/requests：CPU/内存限额来自沙箱记录（T-M1-03）；</li>
     *   <li>emptyDir + hostPath：工作空间目录挂载到 {@code /workspace}，回收后数据保留；</li>
     *   <li>{@code activeDeadlineSeconds}：单次运行时长上限，到期由 K8s 强停（T-M1-03）。</li>
     * </ul>
     */
    private LaunchOutcome launchK8sJob(SandboxEntity entity, String workspacePath) throws LaunchException {
        String jobName = "sbx-job-" + sanitize(entity.getId());
        Map<String, Object> job = buildJobManifest(entity, jobName, workspacePath);
        String apiBase = k8sApiBase();
        String path = "/apis/batch/v1/namespaces/" + entity.getNamespace() + "/jobs";
        HttpResponse<String> response = k8sSend(apiBase + path, "POST", job);
        if (response.statusCode() != 200 && response.statusCode() != 201) {
            throw new LaunchException("K8s Job 创建失败：HTTP " + response.statusCode() + " " + brief(response.body()));
        }
        log.info("K8s 沙箱 Job 已创建：sandbox={} job={} namespace={}",
                entity.getId(), jobName, entity.getNamespace());
        return new LaunchOutcome(jobName,
                "k8s://" + entity.getNamespace() + "/jobs/" + jobName);
    }

    /** 组装 Job 清单：限额、gVisor、工作空间挂载、运行时长上限全部下发 */
    private Map<String, Object> buildJobManifest(SandboxEntity entity, String jobName, String workspacePath) {
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("cpu", millisToCpu(entity.getCpuMilli()));
        limits.put("memory", entity.getMemoryMb() + "Mi");
        limits.put("ephemeral-storage", entity.getDiskMb() + "Mi");

        Map<String, Object> volumeMount = new LinkedHashMap<>();
        volumeMount.put("name", "workspace");
        volumeMount.put("mountPath", "/workspace");

        Map<String, Object> container = new LinkedHashMap<>();
        container.put("name", "sandbox");
        container.put("image", entity.getImage());
        // 常驻等待命令：沙箱由任务通过执行通道下发脚本，容器本身不主动退出
        container.put("command", List.of("sh", "-c", "trap 'exit 0' TERM; while :; do sleep 30; done"));
        container.put("resources", Map.of("limits", limits, "requests", limits));
        container.put("volumeMounts", List.of(volumeMount));
        Map<String, Object> securityContext = new LinkedHashMap<>();
        securityContext.put("allowPrivilegeEscalation", false);
        securityContext.put("runAsNonRoot", true);
        securityContext.put("readOnlyRootFilesystem", false);
        securityContext.put("capabilities", Map.of("drop", List.of("ALL")));
        container.put("securityContext", securityContext);

        Map<String, Object> podSpec = new LinkedHashMap<>();
        podSpec.put("containers", List.of(container));
        podSpec.put("restartPolicy", "Never");
        podSpec.put("activeDeadlineSeconds", entity.getMaxMinutes() * 60L);
        // 沙箱 Pod 不挂载 ServiceAccount 令牌：集群内不可访问 K8s API，杜绝越权
        podSpec.put("automountServiceAccountToken", false);
        podSpec.put("securityContext", Map.of(
                "runAsNonRoot", true,
                "runAsUser", 10001,
                "seccompProfile", Map.of("type", "RuntimeDefault")));
        // 工作空间卷：有宿主路径走 hostPath（单机/开发集群），否则空目录兜底
        Map<String, Object> volume = new LinkedHashMap<>();
        volume.put("name", "workspace");
        if (workspacePath != null && !workspacePath.isBlank()) {
            volume.put("hostPath", Map.of("path", workspacePath, "type", "DirectoryOrCreate"));
        } else {
            volume.put("emptyDir", Map.of("sizeLimit", entity.getDiskMb() + "Mi"));
        }
        podSpec.put("volumes", List.of(volume));
        podSpec.put("serviceAccountName", "omnisynth-sandbox");
        String runtimeClass = properties.getSandbox().getRuntimeClass();
        if (runtimeClass != null && !runtimeClass.isBlank()) {
            podSpec.put("runtimeClassName", runtimeClass);
        }

        Map<String, Object> template = new LinkedHashMap<>();
        template.put("metadata", Map.of("labels", Map.of(LABEL_APP, "true", LABEL_SANDBOX_ID, entity.getId())));
        template.put("spec", podSpec);

        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("backoffLimit", 0);
        spec.put("ttlSecondsAfterFinished", 600);
        spec.put("template", template);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("name", jobName);
        metadata.put("namespace", entity.getNamespace());
        metadata.put("labels", Map.of(LABEL_APP, "true", LABEL_SANDBOX_ID, entity.getId()));

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("apiVersion", "batch/v1");
        manifest.put("kind", "Job");
        manifest.put("metadata", metadata);
        manifest.put("spec", spec);
        return manifest;
    }

    private void destroyK8sJob(String jobName) {
        String apiBase = k8sApiBase();
        String namespace = properties.getSandbox().getNamespace();
        String path = "/apis/batch/v1/namespaces/" + namespace + "/jobs/" + jobName
                + "?propagationPolicy=Background";
        try {
            HttpResponse<String> response = k8sSend(apiBase + path, "DELETE", null);
            if (response.statusCode() == 404) {
                log.debug("K8s Job 已不存在，视为已清理：{}", jobName);
                return;
            }
            if (response.statusCode() >= 300) {
                throw new LaunchException("K8s Job 删除失败：HTTP " + response.statusCode()
                        + " " + brief(response.body()));
            }
        } catch (LaunchException e) {
            // 销毁失败由上层统一记录告警，不阻断回收流程
            log.warn("K8s Job 删除未成功：{} 原因：{}", jobName, e.getMessage());
        }
    }

    /** K8s API 根地址：显式配置优先，否则读取集群内 ServiceAccount 环境 */
    private String k8sApiBase() {
        String configured = properties.getSandbox().getK8sApiServer();
        if (configured != null && !configured.isBlank()) {
            return configured.endsWith("/") ? configured.substring(0, configured.length() - 1) : configured;
        }
        // 集群内运行时的标准环境变量
        String host = System.getenv("KUBERNETES_SERVICE_HOST");
        String port = System.getenv("KUBERNETES_SERVICE_PORT");
        if (host != null && !host.isBlank()) {
            return "https://" + host + ":" + (port == null || port.isBlank() ? "443" : port);
        }
        return "https://127.0.0.1:6443";
    }

    /** 读取 K8s 令牌：显式配置 → 挂载文件 → 环境变量 */
    private String k8sToken() throws LaunchException {
        String configured = properties.getSandbox().getK8sToken();
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        String tokenFile = properties.getSandbox().getK8sTokenFile();
        if (tokenFile != null && !tokenFile.isBlank()) {
            Path path = Paths.get(tokenFile);
            if (Files.isReadable(path)) {
                try {
                    return Files.readString(path, StandardCharsets.UTF_8).strip();
                } catch (IOException e) {
                    throw new LaunchException("K8s 令牌文件读取失败：" + tokenFile);
                }
            }
        }
        throw new LaunchException("未找到 K8s 访问令牌（配置 omnisynth.sandbox.k8s-token 或挂载 ServiceAccount）");
    }

    private HttpResponse<String> k8sSend(String url, String method, Object body) throws LaunchException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(1000, properties.getSandbox().getLaunchTimeoutMs())))
                .header("Authorization", "Bearer " + k8sToken())
                .header("Accept", "application/json");
        if ("POST".equals(method)) {
            builder.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(toJson(body), StandardCharsets.UTF_8));
        } else if ("DELETE".equals(method)) {
            builder.DELETE();
        } else {
            builder.GET();
        }
        try {
            return client(true).send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new LaunchException("K8s API 调用失败：" + e.getMessage());
        } catch (InterruptedException e) {
            // 恢复中断标记，避免线程池中的中断信号被吞掉
            Thread.currentThread().interrupt();
            throw new LaunchException("K8s API 调用被中断");
        }
    }

    // ============================ Docker ============================

    /**
     * 创建 Docker 容器（Engine API）。
     *
     * <p>限额：{@code HostConfig.Memory} 与 {@code NanoCpus}；
     * 挂载：工作空间宿主目录 → {@code /workspace}。创建后立即 start，
     * 并回读容器短 ID 作为运行载体标识。</p>
     */
    private LaunchOutcome launchDockerContainer(SandboxEntity entity, String workspacePath) throws LaunchException {
        String name = "sbx-" + sanitize(entity.getId());
        Map<String, Object> hostConfig = new LinkedHashMap<>();
        hostConfig.put("Memory", (long) entity.getMemoryMb() * 1024 * 1024);
        // NanoCpus = 核数 × 1e9；cpuMilli=1000 → 1 核
        hostConfig.put("NanoCpus", (long) entity.getCpuMilli() * 1_000_000L);
        hostConfig.put("AutoRemove", false);
        hostConfig.put("NetworkMode", resolveNetworkMode());
        String hostPath = hostWorkspacePath(workspacePath);
        if (hostPath != null) {
            hostConfig.put("Binds", List.of(hostPath + ":/workspace"));
            grantWorkspacePermission(hostPath);
        }

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("Image", entity.getImage());
        config.put("Cmd", List.of("sh", "-c", "trap 'exit 0' TERM; while :; do sleep 30; done"));
        config.put("WorkingDir", "/workspace");
        config.put("HostConfig", hostConfig);
        config.put("Labels", Map.of(LABEL_APP, "true", LABEL_SANDBOX_ID, entity.getId()));

        String base = dockerBase();
        HttpResponse<String> created = dockerSend(base + "/containers/create?name="
                + URLEncoder.encode(name, StandardCharsets.UTF_8), "POST", config);
        if (created.statusCode() != 201 && created.statusCode() != 200) {
            throw new LaunchException("Docker 容器创建失败：HTTP " + created.statusCode() + " " + brief(created.body()));
        }
        String containerId = jsonField(created.body(), "Id");
        if (containerId == null || containerId.isBlank()) {
            throw new LaunchException("Docker 容器创建响应缺少 Id：" + brief(created.body()));
        }
        HttpResponse<String> started = dockerSend(base + "/containers/" + containerId + "/start", "POST", null);
        if (started.statusCode() != 204 && started.statusCode() != 304 && started.statusCode() != 200) {
            throw new LaunchException("Docker 容器启动失败：HTTP " + started.statusCode() + " " + brief(started.body()));
        }
        String shortId = containerId.length() > 12 ? containerId.substring(0, 12) : containerId;
        log.info("Docker 沙箱容器已创建：sandbox={} container={}", entity.getId(), shortId);
        return new LaunchOutcome(name, "docker://" + shortId);
    }

    private void destroyDockerContainer(String handle) {
        String base = dockerBase();
        // handle 可能是容器名，也可能是容器 ID：Docker API 两者都接受
        try {
            HttpResponse<String> response = dockerSend(base + "/containers/" + handle + "?force=true&v=true",
                    "DELETE", null);
            if (response.statusCode() == 404) {
                log.debug("Docker 容器已不存在，视为已清理：{}", handle);
                return;
            }
            if (response.statusCode() >= 300) {
                throw new LaunchException("Docker 容器删除失败：HTTP " + response.statusCode()
                        + " " + brief(response.body()));
            }
        } catch (LaunchException e) {
            log.warn("Docker 容器删除未成功：{} 原因：{}", handle, e.getMessage());
        }
    }

    /** Docker 守护进程地址：显式配置 → 环境变量 → 平台默认 */
    private String dockerBase() {
        String configured = properties.getSandbox().getDockerHost();
        if (configured != null && !configured.isBlank()) {
            return normalizeDockerHost(configured);
        }
        String env = System.getenv("DOCKER_HOST");
        if (env != null && !env.isBlank()) {
            return normalizeDockerHost(env);
        }
        // Linux 默认 unix socket（走 UnixDomainSocket 通道）；Windows 走 npipe（不支持，需配 TCP 端点）
        return isWindows() ? "npipe://./pipe/docker_engine" : "unix:///var/run/docker.sock";
    }

    private String normalizeDockerHost(String host) {
        if (host.startsWith("tcp://")) {
            return "http://" + host.substring("tcp://".length());
        }
        return host;
    }

    /**
     * 沙箱工作空间目录授权。
     *
     * <p>沙箱容器以 uid 10001 运行，而工作空间目录由后端进程（容器内 root）创建，
     * 默认属主不可写。这里在宿主侧补 0777 权限，使沙箱内的 sandbox 用户可读写；
     * 目录只挂给单用户的沙箱，跨租户不共享，权限放大风险局限在沙箱数据本身。</p>
     */
    private void grantWorkspacePermission(String hostPath) {
        try {
            Path dir = Paths.get(hostPath);
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwxrwx"));
        } catch (UnsupportedOperationException e) {
            // Windows 等非 POSIX 文件系统：权限模型不同，交由 Docker Desktop 处理
        } catch (IOException e) {
            log.warn("沙箱工作空间目录授权失败，容器内可能无写权限：{} 原因={}", hostPath, e.getMessage());
        }
    }

    /**
     * 沙箱容器网络模式。
     *
     * <p>默认 {@code bridge} 为独立出网，无法访问平台内部服务名；开启共享网络后
     * 沿用平台容器的 NetworkMode（{@code container:<id>}），使沙箱内代码可直接
     * 连接 mysql/redis，但网络隔离随之下放给平台网络边界。</p>
     */
    private String resolveNetworkMode() {
        if (!properties.getSandbox().isShareBackendNetwork()) {
            return "bridge";
        }
        String mode = properties.getSandbox().getBackendNetworkMode();
        if (mode == null || mode.isBlank()) {
            throw new IllegalStateException("已开启沙箱共享网络但未配置平台容器网络模式（backend-network-mode）");
        }
        return mode;
    }

    /**
     * 工作空间目录的宿主路径。
     *
     * <p>容器内解析出的工作空间路径对宿主 Docker 无意义，必须经
     * {@code host-workspace-root} 映射；未配置时返回 null（不挂载，避免挂到宿主同名的无关目录）。</p>
     */
    private String hostWorkspacePath(String workspacePath) {
        if (workspacePath == null || workspacePath.isBlank()) {
            return null;
        }
        Path resolved = Paths.get(workspacePath).toAbsolutePath().normalize();
        String root = properties.getSandbox().getHostWorkspaceRoot();
        String localRoot = properties.getWorkspace().getLocalRoot();
        if (root == null || root.isBlank()) {
            log.warn("未配置 sandbox.host-workspace-root，沙箱容器不挂载工作空间目录：{}", resolved);
            return null;
        }
        Path local = Paths.get(localRoot == null || localRoot.isBlank() ? "data/workspace" : localRoot)
                .toAbsolutePath().normalize();
        Path relative = resolved.startsWith(local) ? local.relativize(resolved) : resolved.getFileName();
        return Paths.get(root).resolve(relative).toString().replace('\\', '/');
    }

    private HttpResponse<String> dockerSend(String url, String method, Object body) throws LaunchException {
        // JDK HttpClient 不支持 unix socket，挂载 docker.sock 的部署必须走 UnixDomainSocket 通道
        if (url.startsWith("unix://")) {
            return dockerSendUnix(url, method, body);
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new LaunchException("当前 Docker 端点 " + url
                    + " 不支持 HTTP 直连，请配置 omnisynth.sandbox.docker-host=tcp://host:2375");
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(Math.max(1000, properties.getSandbox().getLaunchTimeoutMs())));
        if ("POST".equals(method)) {
            String json = body == null ? "{}" : toJson(body);
            builder.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        } else if ("DELETE".equals(method)) {
            builder.DELETE();
        } else {
            builder.GET();
        }
        try {
            return client(false).send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new LaunchException("Docker API 调用失败：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LaunchException("Docker API 调用被中断");
        }
    }

    /**
     * 通过 unix socket 调用 Docker Engine API（Java 16+ 的 UnixDomainSocketAddress）。
     *
     * <p>手写最小 HTTP/1.1 报文：请求自带 Content-Length，响应兼容
     * {@code Content-Length} 与 {@code Transfer-Encoding: chunked} 两种形式，
     * 并跳过 {@code 100-continue} 之类的中间响应。仅服务于本类的 create/start/delete 动作。</p>
     *
     * @param url    形如 {@code unix:///var/run/docker.sock} 的端点 + 请求路径
     * @param method POST / DELETE / GET
     * @param body   请求体，POST 时序列化为 JSON
     */
    private HttpResponse<String> dockerSendUnix(String url, String method, Object body) throws LaunchException {
        int separator = url.indexOf("/v1.");
        int socketEnd = separator > 0 ? separator : url.indexOf('/', "unix://".length());
        if (socketEnd <= "unix://".length()) {
            throw new LaunchException("Docker unix 端点格式不正确：" + url);
        }
        String socketPath = url.substring("unix://".length(), socketEnd);
        String path = url.substring(socketEnd);
        java.nio.file.Path socket = Paths.get(socketPath);
        if (!Files.exists(socket)) {
            throw new LaunchException("Docker socket 不存在：" + socketPath);
        }
        byte[] payload = body == null ? new byte[0]
                : (("POST".equals(method) ? toJson(body) : String.valueOf(body)))
                .getBytes(StandardCharsets.UTF_8);
        StringBuilder head = new StringBuilder();
        head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        head.append("Host: docker\r\n");
        head.append("Connection: close\r\n");
        head.append("Content-Length: ").append(payload.length).append("\r\n");
        if ("POST".equals(method)) {
            head.append("Content-Type: application/json\r\n");
        }
        head.append("\r\n");
        int timeout = Math.max(1000, properties.getSandbox().getLaunchTimeoutMs());
        try (java.nio.channels.SocketChannel channel = java.nio.channels.SocketChannel
                .open(java.net.UnixDomainSocketAddress.of(socket))) {
            channel.configureBlocking(true);
            ByteBuffer buffer = ByteBuffer.allocate(Math.max(8192, payload.length + head.length()));
            buffer.put(head.toString().getBytes(StandardCharsets.US_ASCII));
            buffer.put(payload);
            buffer.flip();
            long deadline = System.currentTimeMillis() + timeout;
            while (buffer.hasRemaining()) {
                if (System.currentTimeMillis() > deadline) {
                    throw new LaunchException("Docker API 请求超时（" + timeout + "ms）");
                }
                channel.write(buffer);
            }
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            ByteBuffer chunk = ByteBuffer.allocate(8192);
            while (true) {
                if (System.currentTimeMillis() > deadline) {
                    throw new LaunchException("Docker API 响应超时（" + timeout + "ms）");
                }
                chunk.clear();
                int read = channel.read(chunk);
                if (read < 0) {
                    break;
                }
                raw.write(chunk.array(), 0, read);
            }
            return parseUnixResponse(raw.toByteArray());
        } catch (IOException e) {
            throw new LaunchException("Docker API 调用失败：" + e.getMessage());
        }
    }

    /** 解析 unix socket 上读到的原始 HTTP 响应（状态码 + body，解 chunked） */
    private HttpResponse<String> parseUnixResponse(byte[] raw) throws LaunchException {
        String text = new String(raw, StandardCharsets.UTF_8);
        int split = text.indexOf("\r\n\r\n");
        if (split < 0) {
            throw new LaunchException("Docker API 响应格式不正确：" + brief(text));
        }
        String[] headerLines = text.substring(0, split).split("\r\n");
        int status = 0;
        try {
            status = Integer.parseInt(headerLines[0].split(" ")[1]);
        } catch (RuntimeException e) {
            throw new LaunchException("Docker API 状态行无法解析：" + headerLines[0]);
        }
        String bodyText = text.substring(split + 4);
        boolean chunked = false;
        for (int i = 1; i < headerLines.length; i++) {
            if (headerLines[i].toLowerCase(java.util.Locale.ROOT).startsWith("transfer-encoding:")
                    && headerLines[i].toLowerCase(java.util.Locale.ROOT).contains("chunked")) {
                chunked = true;
            }
        }
        if (chunked) {
            StringBuilder decoded = new StringBuilder();
            int cursor = 0;
            while (cursor < bodyText.length()) {
                int lineEnd = bodyText.indexOf("\r\n", cursor);
                if (lineEnd < 0) {
                    break;
                }
                int size = Integer.parseInt(bodyText.substring(cursor, lineEnd).trim(), 16);
                if (size == 0) {
                    break;
                }
                decoded.append(bodyText, lineEnd + 2, Math.min(lineEnd + 2 + size, bodyText.length()));
                cursor = lineEnd + 2 + size + 2;
            }
            bodyText = decoded.toString();
        }
        final int statusCode = status;
        final String finalBody = bodyText;
        return new HttpResponse<>() {
            @Override
            public int statusCode() {
                return statusCode;
            }

            @Override
            public HttpRequest request() {
                return null;
            }

            @Override
            public Optional<HttpResponse<String>> previousResponse() {
                return Optional.empty();
            }

            @Override
            public java.net.http.HttpHeaders headers() {
                return java.net.http.HttpHeaders.of(Map.of(), (a, b) -> true);
            }

            @Override
            public String body() {
                return finalBody;
            }

            @Override
            public Optional<javax.net.ssl.SSLSession> sslSession() {
                return Optional.empty();
            }

            @Override
            public URI uri() {
                return URI.create("unix:///var/run/docker.sock");
            }

            @Override
            public HttpClient.Version version() {
                return HttpClient.Version.HTTP_1_1;
            }
        };
    }

    // ============================ LOCAL 兜底 ============================

    /**
     * 本地兜底形态：在工作空间目录下创建受限执行目录（{@code _sandbox}）。
     *
     * <p>明确标注降级原因：本地形态只提供文件隔离与命令闸，没有内核级隔离，
     * 不得用于不可信代码，生产环境应配置 K8s 或 Docker。</p>
     */
    private LaunchOutcome launchLocalDir(SandboxEntity entity, String workspacePath) throws LaunchException {
        // 未分配工作空间时退到本地根目录下的临时执行目录，保证兜底形态始终可用
        Path base = (workspacePath == null || workspacePath.isBlank())
                ? Paths.get(properties.getWorkspace().getLocalRoot()).toAbsolutePath().normalize()
                    .resolve("_sandbox-tmp")
                : Paths.get(workspacePath);
        Path root = base.resolve(properties.getSandbox().getWorkDirName())
                .resolve(sanitize(entity.getId()));
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new LaunchException("本地沙箱执行目录创建失败：" + e.getMessage());
        }
        log.info("本地受限沙箱已就绪：sandbox={} dir={}", entity.getId(), root);
        return new LaunchOutcome(root.getFileName().toString(), "file://" + root.toAbsolutePath());
    }

    private void destroyLocalDir(String handle) {
        // 本地形态只删除执行临时目录，工作空间数据保留在上级目录，不随回收丢失
        log.debug("本地沙箱执行目录随工作空间保留，不单独删除：{}", handle);
    }

    // ============================ 载体内执行 ============================

    /**
     * 在沙箱载体里执行一条命令（沙箱页面即时验证用）。
     *
     * <p>三种形态各走真实通道：K8s 用 {@code kubectl exec} 进 Pod、
     * Docker 用 Engine API 的 exec 两段式调用、本地形态在工作空间执行目录内起受限进程。
     * 调用方必须已完成危险命令拦截与运行态校验，本方法不再重复判定。</p>
     *
     * @param entity         运行中的沙箱
     * @param command        命令原文（由 {@code sh -c} 解释）
     * @param timeoutSeconds 墙钟超时
     * @return 退出码、是否超时与合并输出
     */
    public ExecOutcome exec(SandboxEntity entity, String command, int timeoutSeconds) {
        return switch (entity.getRuntime()) {
            case "K8S" -> execInK8s(entity, command, timeoutSeconds);
            case "DOCKER" -> execInDocker(entity, command, timeoutSeconds);
            default -> execInLocal(entity, command, timeoutSeconds);
        };
    }

    /** K8s：按标签选择器定位沙箱 Pod（Job 名不等于 Pod 名） */
    private ExecOutcome execInK8s(SandboxEntity entity, String command, int timeoutSeconds) {
        List<String> argv = List.of("kubectl", "exec", "-n", entity.getNamespace(),
                "-l", LABEL_SANDBOX_ID + "=" + entity.getId(),
                "-c", "sandbox", "--", "sh", "-c", command);
        try {
            return runProcess(argv, timeoutSeconds, null);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new ExecOutcome(-1, false, "kubectl 执行失败：" + e.getMessage());
        }
    }

    /** Docker：创建 exec → 启动 exec（附加输出）→ 回读退出码 */
    private ExecOutcome execInDocker(SandboxEntity entity, String command, int timeoutSeconds) {
        String handle = entity.getRuntimeHandle();
        if (handle == null || handle.isBlank()) {
            return new ExecOutcome(-1, false, "沙箱未创建 Docker 容器，无法执行");
        }
        try {
            String base = dockerBase();
            Map<String, Object> create = new LinkedHashMap<>();
            create.put("AttachStdout", true);
            create.put("AttachStderr", true);
            create.put("Tty", false);
            create.put("Cmd", List.of("sh", "-c", command));
            HttpResponse<String> created = dockerSend(base + "/containers/" + handle + "/exec",
                    "POST", create);
            String execId = jsonField(created.body(), "Id");
            if (created.statusCode() >= 300 || execId == null || execId.isBlank()) {
                return new ExecOutcome(-1, false, "Docker exec 创建失败：HTTP "
                        + created.statusCode() + " " + brief(created.body()));
            }
            Map<String, Object> start = Map.of("Detach", false, "Tty", false);
            RawBody output = dockerSendRaw(base + "/exec/" + execId + "/start",
                    start, Math.max(1000L, timeoutSeconds * 1000L));
            String text = dockerDemux(output.bytes());
            HttpResponse<String> inspect = dockerSend(base + "/exec/" + execId + "/json",
                    "GET", null);
            int exitCode = intField(inspect.body(), "ExitCode", output.timeout() ? -1 : 0);
            return new ExecOutcome(output.timeout() ? -1 : exitCode, output.timeout(), text);
        } catch (LaunchException e) {
            return new ExecOutcome(-1, false, e.getMessage());
        }
    }

    /** 本地：在工作空间执行目录内起受限进程 */
    private ExecOutcome execInLocal(SandboxEntity entity, String command, int timeoutSeconds) {
        Path dir;
        try {
            dir = localExecDir(entity);
        } catch (LaunchException e) {
            return new ExecOutcome(-1, false, e.getMessage());
        }
        List<String> argv = isWindows()
                ? List.of("cmd.exe", "/c", command)
                : List.of("sh", "-c", command);
        try {
            return runProcess(argv, timeoutSeconds, dir);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new ExecOutcome(-1, false, "执行进程启动失败：" + e.getMessage());
        }
    }

    /** 本地沙箱执行目录：与载体创建时的落点保持一致，不存在则创建 */
    private Path localExecDir(SandboxEntity entity) throws LaunchException {
        Path base = null;
        if (entity.getWorkspaceId() != null) {
            try {
                String workspacePath = workspacePathResolver.resolve(entity.getWorkspaceId());
                if (workspacePath != null && !workspacePath.isBlank()) {
                    base = Paths.get(workspacePath);
                }
            } catch (RuntimeException e) {
                log.warn("工作空间路径解析失败，本地沙箱退回临时目录：{}", e.getMessage());
            }
        }
        if (base == null) {
            base = Paths.get(properties.getWorkspace().getLocalRoot()).toAbsolutePath().normalize()
                    .resolve("_sandbox-tmp");
        }
        Path dir = base.resolve(properties.getSandbox().getWorkDirName()).resolve(sanitize(entity.getId()));
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new LaunchException("本地沙箱执行目录创建失败：" + e.getMessage());
        }
        return dir;
    }

    /** 受控执行：合并 stderr，超时强杀，输出独立线程读取避免管道满溢死锁 */
    private ExecOutcome runProcess(List<String> argv, int timeoutSeconds, Path workDir)
            throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(new java.util.ArrayList<>(argv));
        if (workDir != null) {
            builder.directory(workDir.toFile());
        }
        builder.redirectErrorStream(true);
        Process process = builder.start();
        StringBuilder buffer = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (buffer.length() < MAX_OUTPUT_CHARS * 2) {
                        buffer.append(line).append('\n');
                    }
                }
            } catch (IOException e) {
                log.debug("读取沙箱执行输出异常：{}", e.getMessage());
            }
        }, "sandbox-exec-reader");
        reader.setDaemon(true);
        reader.start();
        boolean finished = process.waitFor(Math.max(1, timeoutSeconds), java.util.concurrent.TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            reader.join(1000);
            return new ExecOutcome(-1, true, truncate(buffer.toString()));
        }
        reader.join(2000);
        return new ExecOutcome(process.exitValue(), false, truncate(buffer.toString()));
    }

    /** 去掉 Docker 多路复用帧头（8 字节：流类型 + 3 保留 + 4 长度） */
    private String dockerDemux(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        int index = 0;
        while (index + 8 <= raw.length) {
            int length = ((raw[index + 4] & 0xFF) << 24) | ((raw[index + 5] & 0xFF) << 16)
                    | ((raw[index + 6] & 0xFF) << 8) | (raw[index + 7] & 0xFF);
            int start = index + 8;
            int end = Math.min(start + Math.max(length, 0), raw.length);
            if (end <= start) {
                break;
            }
            text.append(new String(raw, start, end - start, StandardCharsets.UTF_8));
            index = end;
        }
        return text.length() == 0 ? new String(raw, StandardCharsets.UTF_8) : text.toString();
    }

    /**
     * Docker 请求（可指定超时并保留原始字节）：exec start 是流式响应，
     * 需要按字节解多路复用帧，普通字符串响应无法区分 stdout/stderr 帧。
     */
    private RawBody dockerSendRaw(String url, Object body, long timeoutMs) throws LaunchException {
        if (!url.startsWith("unix://")) {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(toJson(body), StandardCharsets.UTF_8));
            try {
                HttpResponse<byte[]> response = client(false)
                        .send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
                if (response.statusCode() >= 400) {
                    throw new LaunchException("Docker API 返回 " + response.statusCode() + "："
                            + brief(new String(response.body(), StandardCharsets.UTF_8)));
                }
                return new RawBody(response.body(), false);
            } catch (java.net.http.HttpTimeoutException e) {
                return new RawBody(new byte[0], true);
            } catch (IOException e) {
                throw new LaunchException("Docker API 调用失败：" + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LaunchException("Docker API 调用被中断");
            }
        }
        int separator = url.indexOf("/v1.");
        if (separator <= "unix://".length()) {
            throw new LaunchException("Docker unix 端点格式不正确：" + url);
        }
        String socketPath = url.substring("unix://".length(), separator);
        String path = url.substring(separator);
        Path socket = Paths.get(socketPath);
        if (!Files.exists(socket)) {
            throw new LaunchException("Docker socket 不存在：" + socketPath);
        }
        byte[] payload = toJson(body).getBytes(StandardCharsets.UTF_8);
        StringBuilder head = new StringBuilder();
        head.append("POST ").append(path).append(" HTTP/1.1\r\n")
                .append("Host: docker\r\nConnection: close\r\n")
                .append("Content-Type: application/json\r\n")
                .append("Content-Length: ").append(payload.length).append("\r\n\r\n");
        long timeout = Math.max(1000, timeoutMs);
        try (java.nio.channels.SocketChannel channel = java.nio.channels.SocketChannel
                .open(java.net.UnixDomainSocketAddress.of(socket))) {
            channel.configureBlocking(true);
            ByteBuffer out = ByteBuffer.allocate(head.length() + payload.length);
            out.put(head.toString().getBytes(StandardCharsets.US_ASCII)).put(payload).flip();
            long deadline = System.currentTimeMillis() + timeout;
            while (out.hasRemaining()) {
                if (System.currentTimeMillis() > deadline) {
                    throw new LaunchException("Docker API 请求超时（" + timeout + "ms）");
                }
                channel.write(out);
            }
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            ByteBuffer chunk = ByteBuffer.allocate(8192);
            while (true) {
                if (System.currentTimeMillis() > deadline) {
                    return new RawBody(raw.toByteArray(), true);
                }
                chunk.clear();
                int read = channel.read(chunk);
                if (read < 0) {
                    break;
                }
                raw.write(chunk.array(), 0, read);
            }
            return new RawBody(unixRawBody(raw.toByteArray()), false);
        } catch (IOException e) {
            throw new LaunchException("Docker API 调用失败：" + e.getMessage());
        }
    }

    /** 从原始 HTTP 响应中取 body 字节：4xx 抛错，chunked 按块拼接（保留原始字节供解帧） */
    private byte[] unixRawBody(byte[] raw) throws LaunchException {
        String text = new String(raw, StandardCharsets.UTF_8);
        int split = text.indexOf("\r\n\r\n");
        if (split < 0) {
            return raw;
        }
        String[] lines = text.substring(0, split).split("\r\n");
        int status;
        try {
            status = Integer.parseInt(lines[0].split(" ")[1]);
        } catch (RuntimeException e) {
            throw new LaunchException("Docker API 状态行无法解析：" + brief(lines[0]));
        }
        byte[] body = java.util.Arrays.copyOfRange(raw, split + 4, raw.length);
        boolean chunked = false;
        for (int i = 1; i < lines.length; i++) {
            String lower = lines[i].toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("transfer-encoding:") && lower.contains("chunked")) {
                chunked = true;
            }
        }
        if (chunked) {
            ByteArrayOutputStream decoded = new ByteArrayOutputStream();
            int cursor = 0;
            while (cursor < body.length) {
                int lineEnd = -1;
                for (int i = cursor; i + 1 < body.length; i++) {
                    if (body[i] == '\r' && body[i + 1] == '\n') {
                        lineEnd = i;
                        break;
                    }
                }
                if (lineEnd < 0) {
                    break;
                }
                int size;
                try {
                    size = Integer.parseInt(new String(body, cursor, lineEnd - cursor,
                            StandardCharsets.US_ASCII).trim(), 16);
                } catch (RuntimeException e) {
                    break;
                }
                if (size == 0) {
                    break;
                }
                int start = lineEnd + 2;
                decoded.write(body, start, Math.min(size, body.length - start));
                cursor = start + size + 2;
            }
            body = decoded.toByteArray();
        }
        if (status >= 400) {
            throw new LaunchException("Docker API 返回 " + status + "："
                    + brief(new String(body, StandardCharsets.UTF_8)));
        }
        return body;
    }

    // ============================ 公共辅助 ============================

    /** 毫核 → K8s CPU 字符串：1000 → "1"，500 → "500m" */
    static String millisToCpu(int cpuMilli) {
        if (cpuMilli % 1000 == 0) {
            return String.valueOf(cpuMilli / 1000);
        }
        return cpuMilli + "m";
    }

    /** 载体名合法化：K8s/Docker 名称只允许小写字母数字与 - */
    static String sanitize(String raw) {
        if (raw == null) {
            return "unknown";
        }
        String cleaned = raw.toLowerCase().replaceAll("[^a-z0-9-]", "-");
        return cleaned.length() > 50 ? cleaned.substring(0, 50) : cleaned;
    }

    private String toJson(Object body) throws LaunchException {
        try {
            return mapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new LaunchException("请求体序列化失败：" + e.getMessage());
        }
    }

    /** 从 JSON 响应里取一层字符串字段（避免为 Docker 响应建整套 DTO） */
    private String jsonField(String json, String field) throws LaunchException {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(json).path(field).asText(null);
        } catch (Exception e) {
            throw new LaunchException("响应解析失败：" + e.getMessage());
        }
    }

    private String brief(String body) {
        if (body == null) {
            return "";
        }
        String single = body.replaceAll("\\s+", " ");
        return single.length() > 300 ? single.substring(0, 300) + "…" : single;
    }

    /** 读取响应体里的整数字段（如 exec inspect 的 ExitCode），缺失或解析失败取兜底值 */
    private int intField(String json, String field, int fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            return mapper.readTree(json).path(field).asInt(fallback);
        } catch (Exception e) {
            return fallback;
        }
    }

    /** 输出截断：保留头部，明确标注已截断 */
    private String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > MAX_OUTPUT_CHARS ? text.substring(0, MAX_OUTPUT_CHARS) + "\n…（输出已截断）" : text;
    }

    /**
     * HTTP 客户端：K8s 为集群内自签证书，需放行校验（集群网络内部访问）；
     * Docker 走普通 HTTP。客户端复用，避免每次分配都新建连接池。
     */
    private HttpClient client(boolean insecure) {
        if (insecure) {
            if (k8sClient == null) {
                synchronized (this) {
                    if (k8sClient == null) {
                        try {
                            javax.net.ssl.SSLContext context = javax.net.ssl.SSLContext.getInstance("TLS");
                            context.init(null, new javax.net.ssl.TrustManager[]{
                                    new javax.net.ssl.X509TrustManager() {
                                        @Override
                                        public void checkClientTrusted(java.security.cert.X509Certificate[] chain,
                                                                       String authType) {
                                        }

                                        @Override
                                        public void checkServerTrusted(java.security.cert.X509Certificate[] chain,
                                                                       String authType) {
                                        }

                                        @Override
                                        public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                                            return new java.security.cert.X509Certificate[0];
                                        }
                                    }}, new java.security.SecureRandom());
                            k8sClient = HttpClient.newBuilder()
                                    .sslContext(context)
                                    .connectTimeout(Duration.ofMillis(
                                            Math.max(1000, properties.getSandbox().getLaunchTimeoutMs())))
                                    .build();
                        } catch (Exception e) {
                            k8sClient = HttpClient.newHttpClient();
                        }
                    }
                }
            }
            return k8sClient;
        }
        if (dockerClient == null) {
            synchronized (this) {
                if (dockerClient == null) {
                    dockerClient = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofMillis(
                                    Math.max(1000, properties.getSandbox().getLaunchTimeoutMs())))
                            .build();
                }
            }
        }
        return dockerClient;
    }

    private boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    /** 载体创建结果：名称 + 落点 */
    public record LaunchOutcome(String handle, String endpoint) {
    }

    /** 载体内执行结果：退出码、是否超时、合并输出 */
    public record ExecOutcome(int exitCode, boolean timeout, String output) {
    }

    /** Docker 原始响应体：exec start 是流式多路复用帧，需保留字节 */
    private record RawBody(byte[] bytes, boolean timeout) {
    }

    /** 载体创建失败：带可读原因，由服务层决定降级或置失败 */
    public static class LaunchException extends Exception {
        public LaunchException(String message) {
            super(message);
        }
    }
}
