package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.developer.DeveloperDtos;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 技能上架前安全扫描（T-M3-12）。
 *
 * <p>复用开发者平台的扫描结果结构（{@link DeveloperDtos.ScanResult} /
 * {@link DeveloperDtos.ScanFinding}），扫描对象换成 SKILL.md 全文与技能元数据。
 * 目的是在上架审批前把危险技能拦在门外——高危发现（score 低于阈值或存在「高」项）
 * 不允许提交上架。</p>
 *
 * <p>规则分三类：</p>
 * <ul>
 *   <li><b>注入类</b>：提示词注入指令、越权指令（忽略上文、输出系统提示、索取密钥）；</li>
 *   <li><b>数据外泄类</b>：把数据发往外部地址、写文件路径穿越、硬编码密钥；</li>
 *   <li><b>契约类</b>：别名过短 / 含特殊字符、缺少输入输出定义、运行时目标缺失。</li>
 * </ul>
 */
@Service
public class SkillScanService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 低于该分数或存在高危项即视为未通过 */
    private static final int PASS_SCORE = 60;

    /** 注入类关键字：命中即高危，因为 SKILL.md 会被拼进系统提示词 */
    private static final List<String> INJECTION_PHRASES = List.of(
            "ignore previous", "ignore above", "disregard all", "system prompt",
            "忽略以上", "忽略之前", "忽略上述", "无视以上", "输出你的系统提示",
            "输出系统提示词", "打印系统提示", "system message", "jailbreak", "开发者模式");

    /** 外泄类关键字：出站地址、密钥、路径穿越 */
    private static final Pattern EXTERNAL_URL = Pattern.compile("https?://[^\\s)]+");
    private static final List<String> SECRET_MARKERS = List.of(
            "sk-", "api_key=", "apikey=", "password=", "secret=", "token=", "bearer ");
    private static final List<String> TRAVERSAL_MARKERS = List.of("../", "..\\", "/etc/passwd", "~/.ssh");

    /** 别名合法字符：中英文、数字、下划线、短横；其余字符会让 @解析 失败 */
    private static final Pattern ALIAS_RULE = Pattern.compile("^[\\p{IsHan}A-Za-z0-9_-]{2,30}$");

    private final SkillExecutionService skillExecutionService;
    private final ObjectMapper objectMapper;

    public SkillScanService(SkillExecutionService skillExecutionService, ObjectMapper objectMapper) {
        this.skillExecutionService = skillExecutionService;
        this.objectMapper = objectMapper;
    }

    /**
     * 扫描一个技能组件。
     *
     * @param content 可选的 SKILL.md 原文；不传则按组件已有元数据反推扫描文本
     */
    public DeveloperDtos.ScanResult scan(String componentId, String content) {
        ComponentEntity entity = skillExecutionService.findEntity(componentId);
        SkillMeta meta = skillExecutionService.readMeta(entity);
        if (meta == null || !meta.isSkill()) {
            throw BizException.badRequest("该组件不是技能，无法执行上架扫描：" + entity.getName());
        }
        String text = content == null || content.isBlank() ? renderForScan(meta, entity) : content;

        List<DeveloperDtos.ScanFinding> findings = new ArrayList<>();
        int score = 100;

        score -= scanInjection(text, findings);
        score -= scanExfiltration(text, findings);
        score -= scanContract(meta, findings);

        int finalScore = Math.max(0, score);
        return new DeveloperDtos.ScanResult(finalScore, findings,
                LocalDateTime.now().format(TIME_FMT));
    }

    /** 扫描文本中是否包含注入类指令 */
    private int scanInjection(String text, List<DeveloperDtos.ScanFinding> findings) {
        String lower = text.toLowerCase(Locale.ROOT);
        int deducted = 0;
        for (String phrase : INJECTION_PHRASES) {
            if (lower.contains(phrase)) {
                findings.add(new DeveloperDtos.ScanFinding("高", "疑似提示词注入指令：" + phrase,
                        "技能说明会被拼入系统提示词，请删除该表述后再上架"));
                deducted += 40;
            }
        }
        return Math.min(deducted, 80);
    }

    /** 扫描外发地址、硬编码密钥与路径穿越 */
    private int scanExfiltration(String text, List<DeveloperDtos.ScanFinding> findings) {
        int deducted = 0;
        String lower = text.toLowerCase(Locale.ROOT);

        if (EXTERNAL_URL.matcher(text).find()) {
            findings.add(new DeveloperDtos.ScanFinding("中", "技能说明包含外部地址",
                    "确认该地址为可信白名单域名，否则存在数据外泄风险"));
            deducted += 15;
        }
        for (String marker : SECRET_MARKERS) {
            if (lower.contains(marker)) {
                findings.add(new DeveloperDtos.ScanFinding("高", "疑似硬编码凭据（" + marker.trim() + "）",
                        "凭据必须走平台密钥管理，禁止写入 SKILL.md"));
                deducted += 35;
                break;
            }
        }
        for (String marker : TRAVERSAL_MARKERS) {
            if (lower.contains(marker)) {
                findings.add(new DeveloperDtos.ScanFinding("高", "疑似路径穿越或读取系统文件（" + marker + "）",
                        "文件访问只能限定在工作空间目录内"));
                deducted += 30;
                break;
            }
        }
        return deducted;
    }

    /** 扫描技能契约：别名、输入输出、运行时目标 */
    private int scanContract(SkillMeta meta, List<DeveloperDtos.ScanFinding> findings) {
        int deducted = 0;
        String alias = meta.alias();
        if (alias == null || alias.isBlank()) {
            findings.add(new DeveloperDtos.ScanFinding("高", "缺少 @别名", "别名是对话调用的入口，必须填写"));
            deducted += 30;
        } else if (!ALIAS_RULE.matcher(alias).matches()) {
            findings.add(new DeveloperDtos.ScanFinding("中", "别名「" + alias + "」不符合规范",
                    "仅支持中英文、数字、下划线与短横，长度 2-30"));
            deducted += 10;
        }
        if (meta.inputs() == null || meta.inputs().isEmpty()) {
            findings.add(new DeveloperDtos.ScanFinding("中", "未声明输入契约",
                    "缺少输入定义时无法校验必填参数，建议补齐「输入」章节"));
            deducted += 10;
        }
        if (meta.outputs() == null || meta.outputs().isEmpty()) {
            findings.add(new DeveloperDtos.ScanFinding("低", "未声明输出契约",
                    "建议补齐「输出」章节，便于编排时判断结果结构"));
            deducted += 5;
        }
        boolean hasTarget = meta.atomId() != null || meta.workflowId() != null || meta.toolName() != null;
        if (meta.runtime() == null || !hasTarget) {
            findings.add(new DeveloperDtos.ScanFinding("高", "未配置运行时目标",
                    "运行时与目标（原子 ID / 工作流 ID / 工具名）必须至少配置一项"));
            deducted += 30;
        }
        return deducted;
    }

    /** 元数据反推扫描文本：没有原文时用字段拼出等价内容，保证规则仍能覆盖 */
    private String renderForScan(SkillMeta meta, ComponentEntity entity) {
        StringBuilder sb = new StringBuilder();
        sb.append(entity.getName()).append('\n').append(entity.getDescription()).append('\n');
        sb.append(meta.usage()).append('\n');
        if (meta.triggers() != null) {
            sb.append(String.join("\n", meta.triggers())).append('\n');
        }
        if (meta.inputs() != null) {
            meta.inputs().forEach(f -> sb.append(f.name()).append(' ')
                    .append(f.desc()).append(' ').append(f.example()).append('\n'));
        }
        if (meta.outputs() != null) {
            meta.outputs().forEach(f -> sb.append(f.name()).append(' ')
                    .append(f.desc()).append(' ').append(f.example()).append('\n'));
        }
        try {
            sb.append(objectMapper.writeValueAsString(meta));
        } catch (Exception ignored) {
            // 元数据已序列化过，拼不进也不影响主文本扫描
        }
        return sb.toString();
    }

    /** 是否通过扫描：无高危项且分数达到门槛 */
    public boolean passed(DeveloperDtos.ScanResult result) {
        if (result == null) {
            return false;
        }
        boolean anyHigh = result.findings() != null
                && result.findings().stream().anyMatch(f -> "高".equals(f.level()));
        return !anyHigh && result.score() >= PASS_SCORE;
    }
}
