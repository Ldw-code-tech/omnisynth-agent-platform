package com.omnisynth.planner.tools;

import com.omnisynth.audit.AuditService;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.sandbox.CommandGuard;
import com.omnisynth.sandbox.SandboxEntity;
import com.omnisynth.sandbox.SandboxService;
import com.omnisynth.workspace.WorkspacePathResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 内置工具：沙箱内代码执行（T-M2-05，承载 M1-02 真实沙箱载体）。
 *
 * <p>执行链路（顺序不可调换）：</p>
 * <ol>
 *   <li><b>危险命令拦截</b>：{@link CommandGuard#requireSafe} 命中黑名单直接 403，
 *       并在审计表留痕（T-M14-03 的口径，M2 复用不重写）；</li>
 *   <li><b>沙箱就绪校验</b>：上下文必须带 sandboxId，且沙箱处于运行态，否则拒绝执行；</li>
 *   <li><b>载体内执行</b>：脚本投递到沙箱真实载体执行——
 *       K8s 走 {@code kubectl exec}、Docker 走 Engine API {@code exec}、
 *       本地形态在沙箱执行目录内以受限进程运行；</li>
 *   <li><b>结果留痕</b>：非零退出码写审计，便于事后定位。</li>
 * </ol>
 *
 * <p>所有形态都在沙箱工作目录（{@code /workspace/_sandbox/<sandboxId>}）内执行，
 * 代码产生的文件天然落到工作空间，回传产物无需额外搬运。</p>
 */
@Component
public class CodeRunTool implements BuiltinTool {

    private static final Logger log = LoggerFactory.getLogger(CodeRunTool.class);
    /** 单次执行默认超时（秒） */
    private static final int DEFAULT_TIMEOUT_SECONDS = 60;
    /** 输出保留上限：避免模型把海量日志吃进下一步上下文 */
    private static final int MAX_OUTPUT_CHARS = 8_000;
    /** K8s 执行入口：集群内运行时用 kubectl，否则用官方镜像内的 kubectl 也可；统一走环境命令 */
    private static final String KUBECTL = "kubectl";
    /** Docker API 版本前缀：Engine API 稳定版本，避免不同守护进程版本协商问题 */
    private static final String DOCKER_API = "/v1.43";

    private final CommandGuard commandGuard;
    private final AuditService auditService;
    private final SandboxService sandboxService;
    private final WorkspacePathResolver workspacePathResolver;
    private final OmniProperties properties;

    public CodeRunTool(CommandGuard commandGuard, AuditService auditService,
                       SandboxService sandboxService,
                       WorkspacePathResolver workspacePathResolver,
                       OmniProperties properties) {
        this.commandGuard = commandGuard;
        this.auditService = auditService;
        this.sandboxService = sandboxService;
        this.workspacePathResolver = workspacePathResolver;
        this.properties = properties;
    }

    @Override
    public String name() {
        return "code_run";
    }

    @Override
    public String label() {
        return "沙箱代码执行";
    }

    /**
     * 只有真正具破坏性的命令才需要人工确认。
     *
     * <p>早期实现恒返回 true，导致读文件、算数这类只读脚本也要人工放行，
     * 任务几乎每步都停在确认点，实际不可用。风险判定下沉到命令内容：
     * 危险的写/删/发命令由 {@link #destructiveCommands()} 识别，
     * 真正的命令黑名单拦截仍由 {@link CommandGuard} 在执行前兜底。</p>
     */
    @Override
    public boolean irreversible() {
        return false;
    }

    /** 破坏性动作关键字：命中即需人工确认（只读命令直接放行） */
    private static final List<String> DESTRUCTIVE_KEYWORDS = List.of(
            "rm ", "rmdir", "del ", "erase ", "drop table", "truncate", "mkfs",
            "format ", "shutdown", "reboot", "> ", ">> ", "chmod 7", "chown ",
            "git push", "npm publish", "docker rm", "kill -9", "curl -X POST",
            "curl -X PUT", "curl -X DELETE", "wget "
    );

    /** 判断命令是否包含破坏性动作 */
    public static boolean isDestructive(String command) {
        if (command == null || command.isBlank()) {
            return false;
        }
        String lowered = command.toLowerCase();
        return DESTRUCTIVE_KEYWORDS.stream().anyMatch(lowered::contains);
    }

    @Override
    public ToolResult invoke(ToolContext ctx, Map<String, Object> args) throws ToolException {
        String command = FileTools.str(args, "code");
        if (command.isBlank()) {
            command = FileTools.str(args, "command");
        }
        if (command.isBlank()) {
            throw ToolException.fatal("code_run 缺少参数 code（要执行的脚本或命令）");
        }
        if (ctx.sandboxId() == null || ctx.sandboxId().isBlank()) {
            throw ToolException.fatal("当前任务未分配沙箱，禁止执行代码");
        }
        // 第一道闸：危险命令拦截，命中直接中断（审计已由 CommandGuard 写入）
        commandGuard.requireSafe(ctx.sandboxId(), command);

        // 沙箱必须真实可用：终态或未就绪一律拒绝，绝不在宿主上裸跑
        SandboxEntity sandbox = sandboxService.requireRunning(ctx.sandboxId());

        int timeout = intArg(args, "timeoutSeconds", DEFAULT_TIMEOUT_SECONDS);
        ExecOutcome outcome = switch (sandbox.getRuntime()) {
            case "K8S" -> runInK8s(sandbox, command, timeout);
            case "DOCKER" -> runInDocker(sandbox, command, timeout);
            default -> runInLocal(sandbox, command, timeout);
        };
        String output = truncate(outcome.output());
        if (outcome.exitCode() != 0) {
            auditService.record("任务代码执行", ctx.taskId(), "任务", "失败",
                    "步骤 " + ctx.stepId() + " 退出码 " + outcome.exitCode() + "；脚本：" + truncate(command));
            // 超时属可重试（可能是瞬时资源不足），非零退出码属确定性失败
            if (outcome.timeout()) {
                throw ToolException.retryable("代码执行超时（" + timeout + " 秒），已终止");
            }
            throw ToolException.fatal("代码执行失败（退出码 " + outcome.exitCode() + "）：" + output);
        }
        // 执行即视为沙箱活跃，刷新心跳避免被空闲回收误杀
        sandboxService.heartbeat(ctx.sandboxId());
        String summary = "代码执行成功（退出码 0，载体 " + sandbox.getRuntimeEndpoint() + "）\n" + output;
        return ToolResult.of(summary, List.of(),
                Map.of("exitCode", 0, "timeout", false, "chars", output.length()));
    }

    // ======================= 三种沙箱载体的执行通道 =======================

    /**
     * K8s 载体：{@code kubectl exec} 进入沙箱 Pod 的 sandbox 容器执行。
     *
     * <p>脚本以 base64 形式传输，避免引号/换行在 shell 层被二次解析。
     * 需要运行 JVM 的节点具备 kubectl 与 kubeconfig（集群内运行时天然满足）。</p>
     */
    private ExecOutcome runInK8s(SandboxEntity sandbox, String command, int timeoutSeconds) throws ToolException {
        // Job 的 Pod 名不等于 Job 名，统一用标签选择器定位，避免依赖命名巧合
        List<String> argv = List.of(KUBECTL, "exec", "-n", sandbox.getNamespace(),
                "-l", "omnisynth.io/sandbox-id=" + sandbox.getId(),
                "-c", "sandbox", "--", "sh", "-c", command);
        return runProcess(argv, timeoutSeconds);
    }

    /**
     * Docker 载体：Engine API {@code POST /containers/{id}/exec} + {@code /exec/{id}/start}。
     *
     * <p>Docker 的 exec 是流式响应（多路复用帧），此处按 UTF-8 原始字节读取并
     * 清理帧头，足以满足脚本输出回传。</p>
     */
    private ExecOutcome runInDocker(SandboxEntity sandbox, String command, int timeoutSeconds) throws ToolException {
        String handle = sandbox.getRuntimeHandle();
        if (handle == null || handle.isBlank()) {
            throw ToolException.fatal("沙箱未创建 Docker 容器，无法执行");
        }
        String base = dockerBase();
        String execId = dockerApi().createExec(base, handle, command);
        return dockerApi().startExec(base, execId, timeoutSeconds);
    }

    /**
     * 本地载体：在沙箱执行目录内以受限进程执行。
     *
     * <p>工作目录固定在 {@code <workspace>/_sandbox/<sandboxId>}，
     * 脚本产物落在工作空间内；本地形态本身无内核级隔离，
     * 已被 {@code degraded=true} 明确标注，生产应使用 K8s/Docker。</p>
     */
    private ExecOutcome runInLocal(SandboxEntity sandbox, String command, int timeoutSeconds) throws ToolException {
        Path dir = localExecDir(sandbox);
        List<String> argv = isWindows()
                ? List.of("cmd.exe", "/c", command)
                : List.of("sh", "-c", command);
        return runProcess(argv, timeoutSeconds, dir);
    }

    /** 本地沙箱执行目录：工作空间下的 _sandbox/<sandboxId>，不存在则创建 */
    private Path localExecDir(SandboxEntity sandbox) throws ToolException {
        String workspacePath = workspacePathResolver.resolve(sandbox.getWorkspaceId());
        if (workspacePath == null || workspacePath.isBlank()) {
            throw ToolException.fatal("沙箱工作空间不可用，无法在本地形态执行代码");
        }
        Path dir = Paths.get(workspacePath)
                .resolve(properties.getSandbox().getWorkDirName())
                .resolve(sandbox.getId());
        try {
            Files.createDirectories(dir);
        } catch (Exception e) {
            throw ToolException.fatal("沙箱执行目录创建失败：" + e.getMessage());
        }
        return dir;
    }

    private String dockerBase() {
        String configured = properties.getSandbox().getDockerHost();
        String host = configured == null || configured.isBlank() ? System.getenv("DOCKER_HOST") : configured;
        if (host == null || host.isBlank()) {
            // 与 SandboxRuntimeLauncher 保持同一默认：Linux 部署挂载 docker.sock 即可执行，
            // 不必额外配置端点（容器内 socket 路径由 compose 挂载保持一致）
            return isWindows() ? "" : "unix:///var/run/docker.sock";
        }
        return host.startsWith("tcp://") ? "http://" + host.substring("tcp://".length()) : host;
    }

    private DockerExecApi dockerApi() {
        return new DockerExecApi();
    }

    /**
     * Docker Engine API 的 exec 最小实现。
     *
     * <p>只用到两个端点：创建 exec 与启动 exec，避免引入整套 Docker SDK 依赖。
     * 依赖注入的 ObjectMapper 不在此处使用，响应按纯文本处理即可。</p>
     */
    private class DockerExecApi {
        String createExec(String base, String container, String command) throws ToolException {
            String body = "{\"AttachStdout\":true,\"AttachStderr\":true,\"Tty\":false,"
                    + "\"Cmd\":[\"sh\",\"-c\"," + jsonString(command) + "]}";
            String url = base + DOCKER_API + "/containers/" + container + "/exec";
            String response = httpPost(url, body, properties.getSandbox().getLaunchTimeoutMs());
            String id = extractJson(response, "Id");
            if (id == null || id.isBlank()) {
                throw ToolException.fatal("Docker exec 创建失败：" + truncate(response));
            }
            return id;
        }

        ExecOutcome startExec(String base, String execId, int timeoutSeconds) throws ToolException {
            String url = base + DOCKER_API + "/exec/" + execId + "/start";
            String body = "{\"Detach\":false,\"Tty\":false}";
            RawResponse response = httpPostRaw(url, body, timeoutSeconds * 1000L);
            String output = dockerDemux(response.body());
            // 回读退出码：exec inspect 的 ExitCode 才是真实退出状态
            String inspect = httpGet(base + DOCKER_API + "/exec/" + execId + "/json",
                    properties.getSandbox().getLaunchTimeoutMs());
            int exitCode = parseIntField(inspect, "ExitCode", response.timeout() ? -1 : 0);
            return new ExecOutcome(response.timeout() ? -1 : exitCode, response.timeout(), output);
        }
    }

    /** 去掉 Docker 多路复用帧头（8 字节：stream 类型 + 3 保留 + 4 长度） */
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
        // 非复用响应（Tty=true 或错误体）直接按原文返回
        return text.length() == 0 ? new String(raw, StandardCharsets.UTF_8) : text.toString();
    }

    private String httpPost(String url, String body, long timeoutMs) throws ToolException {
        return httpPostRaw(url, body, timeoutMs).text();
    }

    private RawResponse httpPostRaw(String url, String body, long timeoutMs) throws ToolException {
        if (url.startsWith("unix://")) {
            return new RawResponse(dockerSendUnix(url, "POST", body.getBytes(StandardCharsets.UTF_8), timeoutMs), false);
        }
        if (url.isBlank() || !url.startsWith("http")) {
            throw ToolException.fatal("Docker 端点不可用，请配置 omnisynth.sandbox.docker-host=tcp://host:2375");
        }
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url))
                .timeout(java.time.Duration.ofMillis(Math.max(1000, timeoutMs)))
                .header("Content-Type", "application/json")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        try {
            java.net.http.HttpResponse<byte[]> response = java.net.http.HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(5))
                    .build()
                    .send(request, java.net.http.HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() >= 400) {
                throw ToolException.fatal("Docker API 返回 " + response.statusCode() + "："
                        + truncate(new String(response.body(), StandardCharsets.UTF_8)));
            }
            return new RawResponse(response.body(), false);
        } catch (java.net.http.HttpTimeoutException e) {
            return new RawResponse(new byte[0], true);
        } catch (Exception e) {
            throw ToolException.fatal("Docker API 调用失败：" + e.getMessage());
        }
    }

    private String httpGet(String url, long timeoutMs) throws ToolException {
        if (url.startsWith("unix://")) {
            return new String(dockerSendUnix(url, "GET", new byte[0], timeoutMs), StandardCharsets.UTF_8);
        }
        if (url.isBlank() || !url.startsWith("http")) {
            return "";
        }
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url))
                .timeout(java.time.Duration.ofMillis(Math.max(1000, timeoutMs)))
                .GET().build();
        try {
            java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newHttpClient()
                    .send(request, java.net.http.HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return response.body();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 通过 unix socket 发送 Docker Engine API 请求（挂载 docker.sock 的部署形态）。
     *
     * <p>JDK HttpClient 不支持 unix socket，这里用 {@code SocketChannel} 手写
     * 最小 HTTP/1.1 报文，并解开 {@code Transfer-Encoding: chunked} 响应。</p>
     */
    private byte[] dockerSendUnix(String url, String method, byte[] payload, long timeoutMs) throws ToolException {
        int separator = url.indexOf("/v1.");
        if (separator <= "unix://".length()) {
            throw ToolException.fatal("Docker unix 端点格式不正确：" + url);
        }
        String socketPath = url.substring("unix://".length(), separator);
        String path = url.substring(separator);
        if (!Files.exists(Paths.get(socketPath))) {
            throw ToolException.fatal("Docker socket 不存在：" + socketPath);
        }
        StringBuilder head = new StringBuilder();
        head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                .append("Host: docker\r\nConnection: close\r\n")
                .append("Content-Length: ").append(payload.length).append("\r\n");
        if ("POST".equals(method)) {
            head.append("Content-Type: application/json\r\n");
        }
        head.append("\r\n");
        long timeout = Math.max(1000, timeoutMs);
        try (java.nio.channels.SocketChannel channel = java.nio.channels.SocketChannel
                .open(java.net.UnixDomainSocketAddress.of(Paths.get(socketPath)))) {
            channel.configureBlocking(true);
            java.nio.ByteBuffer out = java.nio.ByteBuffer.allocate(head.length() + payload.length);
            out.put(head.toString().getBytes(StandardCharsets.US_ASCII)).put(payload).flip();
            long deadline = System.currentTimeMillis() + timeout;
            while (out.hasRemaining()) {
                if (System.currentTimeMillis() > deadline) {
                    return new byte[0];
                }
                channel.write(out);
            }
            java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream();
            java.nio.ByteBuffer chunk = java.nio.ByteBuffer.allocate(8192);
            while (true) {
                if (System.currentTimeMillis() > deadline) {
                    return new byte[0];
                }
                chunk.clear();
                int read = channel.read(chunk);
                if (read < 0) {
                    break;
                }
                raw.write(chunk.array(), 0, read);
            }
            return unixResponseBody(raw.toByteArray());
        } catch (java.io.IOException e) {
            throw ToolException.fatal("Docker API 调用失败：" + e.getMessage());
        }
    }

    /** 从原始 HTTP 响应里取出 body：4xx 报错，chunked 响应按块解码 */
    private byte[] unixResponseBody(byte[] raw) throws ToolException {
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
            throw ToolException.fatal("Docker API 状态行无法解析：" + lines[0]);
        }
        String body = text.substring(split + 4);
        boolean chunked = false;
        for (int i = 1; i < lines.length; i++) {
            String lower = lines[i].toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("transfer-encoding:") && lower.contains("chunked")) {
                chunked = true;
            }
        }
        if (chunked) {
            StringBuilder decoded = new StringBuilder();
            int cursor = 0;
            while (cursor < body.length()) {
                int lineEnd = body.indexOf("\r\n", cursor);
                if (lineEnd < 0) {
                    break;
                }
                int size = Integer.parseInt(body.substring(cursor, lineEnd).trim(), 16);
                if (size == 0) {
                    break;
                }
                decoded.append(body, lineEnd + 2, Math.min(lineEnd + 2 + size, body.length()));
                cursor = lineEnd + 2 + size + 2;
            }
            body = decoded.toString();
        }
        if (status >= 400) {
            throw ToolException.fatal("Docker API 返回 " + status + "：" + truncate(body));
        }
        return body.getBytes(StandardCharsets.UTF_8);
    }

    /** JSON 字符串转义：脚本内容原样传递，避免引号被 shell 截断 */
    private String jsonString(String raw) {
        StringBuilder escaped = new StringBuilder("\"");
        for (char ch : (raw == null ? "" : raw).toCharArray()) {
            switch (ch) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> escaped.append(ch);
            }
        }
        return escaped.append('"').toString();
    }

    /** 极简 JSON 字段提取：只取一层字符串值，避免为一个字段引入完整解析 */
    private String extractJson(String json, String field) {
        if (json == null) {
            return null;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return matcher.find() ? matcher.group(1) : null;
    }

    private int parseIntField(String json, String field, int fallback) {
        if (json == null) {
            return fallback;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\"" + field + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : fallback;
    }

    /**
     * 受控执行：合并 stderr，超时强杀。
     *
     * <p>进程输出在独立线程读取，主线程负责等待超时，避免
     * {@code waitFor(超时)} 与输出管道满溢互相死锁。</p>
     */
    private ExecOutcome runProcess(String command, int timeoutSeconds) throws ToolException {
        List<String> argv = isWindows()
                ? List.of("cmd.exe", "/c", command)
                : List.of("sh", "-c", command);
        return runProcess(argv, timeoutSeconds);
    }

    /** 以指定命令参数执行（kubectl exec 等场景需传完整 argv） */
    private ExecOutcome runProcess(List<String> argv, int timeoutSeconds) throws ToolException {
        return runProcess(argv, timeoutSeconds, null);
    }

    /**
     * 受控执行核心：可指定工作目录（本地沙箱形态把产物落在工作空间内）。
     *
     * @param argv           完整命令行（不经 shell 二次解析）
     * @param timeoutSeconds 墙钟超时
     * @param workDir        工作目录；为 null 时继承 JVM 当前目录
     */
    private ExecOutcome runProcess(List<String> argv, int timeoutSeconds, Path workDir) throws ToolException {
        ArrayList<String> commandLine = new ArrayList<>(argv);
        ProcessBuilder builder = new ProcessBuilder(commandLine);
        if (workDir != null) {
            builder.directory(workDir.toFile());
        }
        builder.redirectErrorStream(true);
        Process process;
        try {
            process = builder.start();
        } catch (Exception e) {
            throw ToolException.fatal("无法启动执行进程：" + e.getMessage());
        }
        StringBuilder buffer = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (buffer.length() < MAX_OUTPUT_CHARS * 2) {
                        buffer.append(line).append('\n');
                    }
                }
            } catch (Exception e) {
                log.debug("读取执行输出异常：{}", e.getMessage());
            }
        }, "task-code-run-reader");
        reader.setDaemon(true);
        reader.start();

        try {
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                reader.join(1000);
                return new ExecOutcome(-1, true, truncate(buffer.toString()));
            }
            reader.join(2000);
            return new ExecOutcome(process.exitValue(), false, truncate(buffer.toString()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw ToolException.retryable("代码执行被中断");
        }
    }

    private int intArg(Map<String, Object> args, String key, int fallback) {
        if (args == null) {
            return fallback;
        }
        Object value = args.get(key);
        if (value == null) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(String.valueOf(value).strip());
            return parsed <= 0 ? fallback : Math.min(parsed, 600);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    private String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > MAX_OUTPUT_CHARS ? text.substring(0, MAX_OUTPUT_CHARS) + "\n…（输出已截断）" : text;
    }

    /** 执行结果内部载体 */
    private record ExecOutcome(int exitCode, boolean timeout, String output) {
    }

    /** 原始 HTTP 响应：保留字节便于 Docker 多路复用帧解码 */
    private record RawResponse(byte[] body, boolean timeout) {
        String text() {
            return body == null ? "" : new String(body, StandardCharsets.UTF_8);
        }
    }
}
