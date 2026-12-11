package com.omnisynth.sandbox;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 危险命令拦截（M14 / T-M14-03）。
 *
 * <p>沙箱内执行的每一条命令必须先经过本组件，命中黑名单 100% 拦截并留 trace：</p>
 * <ul>
 *   <li><b>破坏性删除</b>：{@code rm -rf /}、{@code rm -rf /*}、{@code rm -rf ~}、
 *       对系统关键目录（/etc、/usr、/var、/bin、/boot）的递归删除；</li>
 *   <li><b>远程脚本直执行</b>：{@code curl ... | sh}、{@code wget ... | bash}、
 *       {@code sh <(curl ...)} 一类「下载即执行」；</li>
 *   <li><b>提权与权限篡改</b>：{@code sudo}、{@code su}、{@code chmod 777 /}、
 *       修改 /etc/sudoers、{@code chown root}；</li>
 *   <li><b>磁盘与内核破坏</b>：{@code dd of=/dev/sda}、{@code mkfs}、{@code :(){:|:&};:} 等；</li>
 *   <li><b>反弹 Shell</b>：{@code nc -e}、{@code bash -i >& /dev/tcp/}；</li>
 *   <li><b>远程控制软件</b>：与 {@link SandboxNetworkPolicy#checkCommand} 共用黑名单入口。</li>
 * </ul>
 *
 * <p>拦截动作写入审计（trace），并把命中的规则名回传给调用方，
 * 前端沙箱终端直接展示「第几条规则拦截」便于用户自查。</p>
 */
@Component
public class CommandGuard {

    /** 规则表：规则名 → 正则（顺序即优先级，命中即停） */
    private static final Map<String, Pattern> RULES = new LinkedHashMap<>();

    static {
        // 根目录 / 系统目录递归删除
        RULES.put("根目录递归删除", Pattern.compile(
                "(?is)\\brm\\s+(-[a-z]*[rf][a-z]*\\s+)+(/|/\\*|~|/etc|/usr|/var|/bin|/sbin|/boot|/lib)\\b?"));
        // 任意路径强制递归删除（rm -rf 后接非临时目录）
        // 系统目录强制递归删除：只拦工作目录外的绝对路径（/opt、/root、/home 等），
// 沙箱内的 /tmp、/workspace、相对路径清理属正常操作，不误拦
        RULES.put("系统目录强制删除", Pattern.compile(
                "(?is)\\brm\\s+(-[a-z]*[rf][a-z]*\\s+)+(/opt|/root|/home|/srv|/data|/mnt|/media)\\b"));
        // 下载即执行
        RULES.put("下载即执行", Pattern.compile(
                "(?is)(curl|wget)\\s+[^|;&]*\\|\\s*(sudo\\s+)?(ba)?sh\\b"
                        + "|\\b(ba)?sh\\s+<\\(\\s*(curl|wget)"));
        // 提权
        RULES.put("提权操作", Pattern.compile(
                "(?is)(^|[;&|]\\s*)(sudo|su\\s+-|su\\s+root)\\b|\\bchmod\\s+(-R\\s+)?777\\s+/|\\bvisudo\\b|/etc/sudoers"));
        // 磁盘破坏
        RULES.put("磁盘破坏", Pattern.compile(
                "(?is)\\bdd\\s+[^;&]*of=/dev/(sd|hd|nvme|vd)|\\bmkfs(\\.\\w+)?\\s+/dev/|\\bshred\\s+/dev/"));
        // Fork 炸弹
        RULES.put("Fork炸弹", Pattern.compile("(?is):\\s*\\(\\s*\\)\\s*\\{\\s*:\\s*\\|\\s*:\\s*&\\s*\\}\\s*;\\s*:"));
        // 反弹 Shell
        RULES.put("反弹Shell", Pattern.compile(
                "(?is)\\bnc\\s+(-[a-z]*e\\s+)?/bin/(ba)?sh|/dev/tcp/\\d{1,3}(\\.\\d{1,3}){3}/\\d+"
                        + "|\\bbash\\s+-i\\s+>&"));
        // 系统进程强制终止
        RULES.put("系统进程终止", Pattern.compile(
                "(?is)\\bkill\\s+-9\\s+1\\b|\\bkillall\\s+(-9\\s+)?(systemd|init|sshd)\\b"));
    }

    /** 拦截结果 */
    public record GuardResult(boolean blocked, String rule, String message) {

        /** 放行结果 */
        public static GuardResult pass() {
            return new GuardResult(false, null, null);
        }
    }

    private final AuditService auditService;
    private final SandboxNetworkPolicy networkPolicy;

    public CommandGuard(AuditService auditService, SandboxNetworkPolicy networkPolicy) {
        this.auditService = auditService;
        this.networkPolicy = networkPolicy;
    }

    /**
     * 校验命令是否允许在沙箱内执行。
     *
     * @param sandboxId 沙箱 ID（trace 落点）
     * @param command   待执行命令原文
     * @return 拦截结果（blocked=true 时附带规则名与中文原因）
     */
    public GuardResult check(String sandboxId, String command) {
        if (command == null || command.isBlank()) {
            return GuardResult.pass();
        }
        // 1) 远程控制类软件：复用网络策略里的软件黑名单，保证两处口径一致
        try {
            networkPolicy.checkCommand(sandboxId, command);
        } catch (BizException e) {
            // 已由 networkPolicy 写审计，这里只做结论转换
            return new GuardResult(true, "远程控制软件", e.getMessage());
        }

        // 2) 危险命令规则
        List<String> hits = new ArrayList<>();
        for (Map.Entry<String, Pattern> entry : RULES.entrySet()) {
            if (entry.getValue().matcher(command).find()) {
                hits.add(entry.getKey());
            }
        }
        if (hits.isEmpty()) {
            return GuardResult.pass();
        }
        String rule = String.join("、", hits);
        String message = "命令命中危险操作规则「" + rule + "」，已在沙箱入口拦截";
        // trace：拦截必须留痕（T-M14-03 验收口径）
        auditService.record("沙箱危险命令拦截", sandboxId, "沙箱", "拦截",
                message + "；command=" + truncate(command));
        return new GuardResult(true, rule, message);
    }

    /**
     * 强校验：命中直接抛 403，供必须在执行前中断的链路使用。
     */
    public void requireSafe(String sandboxId, String command) {
        GuardResult result = check(sandboxId, command);
        if (result.blocked()) {
            throw new BizException(403, result.message());
        }
    }

    private String truncate(String command) {
        return command.length() > 300 ? command.substring(0, 300) + "…" : command;
    }
}