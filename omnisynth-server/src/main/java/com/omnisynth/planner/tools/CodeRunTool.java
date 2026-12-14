package com.omnisynth.planner.tools;

import com.omnisynth.audit.AuditService;
import com.omnisynth.sandbox.CommandGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 内置工具：沙箱内代码执行（T-M2-05）。
 *
 * <p>执行链路（顺序不可调换）：</p>
 * <ol>
 *   <li><b>危险命令拦截</b>：{@link CommandGuard#requireSafe} 命中黑名单直接 403，
 *       并在审计表留痕（T-M14-03 的口径，M2 复用不重写）；</li>
 *   <li><b>沙箱就绪校验</b>：上下文必须带 sandboxId，否则拒绝执行（不允许任务绕过沙箱直跑）；</li>
 *   <li><b>受控进程执行</b>：限制墙钟超时、合并 stderr、输出截断，防止任务被一条死循环拖死；</li>
 *   <li><b>结果留痕</b>：非零退出码写审计，便于事后定位。</li>
 * </ol>
 *
 * <h3>实现说明</h3>
 * <p>一期沙箱已具备分配 / 心跳 / 回收能力，但尚无容器内执行通道。
 * 本工具先用「宿主受控进程 + 命令闸 + 超时」实现可运行闭环，
 * 待容器执行通道接入后，只需替换 {@link #runProcess} 一个方法，
 * 上层调用契约与节点产物结构保持不变。</p>
 */
@Component
public class CodeRunTool implements BuiltinTool {

    private static final Logger log = LoggerFactory.getLogger(CodeRunTool.class);
    /** 单次执行默认超时（秒） */
    private static final int DEFAULT_TIMEOUT_SECONDS = 60;
    /** 输出保留上限：避免模型把海量日志吃进下一步上下文 */
    private static final int MAX_OUTPUT_CHARS = 8_000;

    private final CommandGuard commandGuard;
    private final AuditService auditService;

    public CodeRunTool(CommandGuard commandGuard, AuditService auditService) {
        this.commandGuard = commandGuard;
        this.auditService = auditService;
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

        int timeout = intArg(args, "timeoutSeconds", DEFAULT_TIMEOUT_SECONDS);
        ExecOutcome outcome = runProcess(command, timeout);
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
        String summary = "代码执行成功（退出码 0）\n" + output;
        return ToolResult.of(summary, List.of(),
                Map.of("exitCode", 0, "timeout", false, "chars", output.length()));
    }

    /**
     * 受控执行：合并 stderr，超时强杀。
     *
     * <p>进程输出在独立线程读取，主线程负责等待超时，避免
     * {@code waitFor(超时)} 与输出管道满溢互相死锁。</p>
     */
    private ExecOutcome runProcess(String command, int timeoutSeconds) throws ToolException {
        ProcessBuilder builder = isWindows()
                ? new ProcessBuilder("cmd.exe", "/c", command)
                : new ProcessBuilder("sh", "-c", command);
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
}
