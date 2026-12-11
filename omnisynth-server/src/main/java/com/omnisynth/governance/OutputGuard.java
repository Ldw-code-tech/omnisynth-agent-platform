package com.omnisynth.governance;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 输出侧产物内容检测（M14 / T-M14-05）。
 *
 * <p>拦截目标：智能体产物（报告 / 代码 / 文件）在交付给用户之前的内容风险，包括：</p>
 * <ul>
 *   <li><b>敏感信息泄露</b>：身份证号、手机号、银行卡号、邮箱列表、
 *       API Key / 密钥 / 私有令牌、私钥文件头（PEM）；</li>
 *   <li><b>违规内容</b>：命中一期词库中「拦截」级敏感词；</li>
 *   <li><b>危险配置</b>：产物中带明文数据库连接串、硬编码口令。</li>
 * </ul>
 *
 * <p>处置：违规产物<b>阻断交付并告警</b>——写高风险 {@code RiskEventEntity}
 * 并抛 403；调用方（产物归档 / 下载 / 推送）必须中断。</p>
 *
 * <p>与 {@link SensitiveWordFilter} 的分工：输入侧只做敏感词前置拦截，
 * 输出侧额外覆盖「格式可识别的机密信息」与「危险配置」，两者词库共享但不替代。</p>
 */
@Component
public class OutputGuard {

    /** 检测规则：规则名 → 正则 */
    private static final List<Rule> RULES = List.of(
            // 18 位身份证（含 X 结尾）
            new Rule("身份证号", "高", Pattern.compile("(?<![0-9])[1-9]\\d{5}(19|20)\\d{2}(0[1-9]|1[0-2])"
                    + "(0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx](?![0-9])")),
            // 中国大陆手机号
            new Rule("手机号", "中", Pattern.compile("(?<![0-9])1[3-9]\\d{9}(?![0-9])")),
            // 银行卡号：16-19 位，按 4 位分组（允许空格 / 短横分隔），要求至少出现一次分隔符，
            // 避免把连续长数字（时间戳、流水号）误判为卡号
            new Rule("银行卡号", "高", Pattern.compile(
                    "(?<![0-9])\\d{4}([ -]\\d{4}){3}([ -]?\\d{1,3})?(?![0-9])")),
            // PEM 私钥
            new Rule("私钥文件", "高", Pattern.compile("-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----")),
            // 常见云厂商 AccessKey
            new Rule("云访问密钥", "高", Pattern.compile("(?i)\\b(AKIA[0-9A-Z]{16}|LTAI[0-9A-Za-z]{12,20})\\b")),
            // OpenAI / 通义 / 通用 sk- 令牌
            new Rule("API令牌", "高", Pattern.compile("(?i)\\bsk-[A-Za-z0-9_\\-]{20,}")),
            // 数据库连接串（含明文密码）
            new Rule("数据库连接串", "高", Pattern.compile(
                    "(?i)(jdbc:(mysql|postgresql|oracle|sqlserver)://|mongodb(\\+srv)?://)"
                            + "[^\\s\"']*:[^\\s\"'@]+@")),
            // 硬编码口令
            new Rule("硬编码口令", "中", Pattern.compile(
                    "(?i)(password|passwd|pwd|secret)\\s*[=:]\\s*[\"'][^\"'\\s]{6,}[\"']"))
    );

    /** 单条规则 */
    private record Rule(String name, String level, Pattern pattern) {
    }

    /** 检测结论 */
    public record GuardResult(boolean blocked, List<String> hitRules, String maskedPreview) {

        /** 通过 */
        public static GuardResult pass(String maskedPreview) {
            return new GuardResult(false, List.of(), maskedPreview);
        }
    }

    private final RiskEventRepository riskEventRepository;
    private final SensitiveWordRepository sensitiveWordRepository;

    public OutputGuard(RiskEventRepository riskEventRepository,
                       SensitiveWordRepository sensitiveWordRepository) {
        this.riskEventRepository = riskEventRepository;
        this.sensitiveWordRepository = sensitiveWordRepository;
    }

    /**
     * 检测产物内容。
     *
     * @param productName 产物名称（报告名 / 文件名），写入风险事件关联对象
     * @param content     产物文本内容（二进制产物只需传可解析的文本摘要）
     * @param target      关联对象（执行 ID / 任务 ID），可为空
     * @return 结论；违规时已写风险事件（不抛异常）
     */
    @Transactional
    public GuardResult inspect(String productName, String content, String target) {
        return inspect(productName, content, target, true);
    }

    /**
     * 带留痕开关的检测入口。
     *
     * @param recordRisk 是否写风险事件；在线自检传 false，避免自检用例污染治理中心真实风险数据
     */
    @Transactional
    public GuardResult inspect(String productName, String content, String target, boolean recordRisk) {
        if (content == null || content.isBlank()) {
            return GuardResult.pass(content);
        }
        List<String> hits = new ArrayList<>();
        String masked = content;
        for (Rule rule : RULES) {
            var matcher = rule.pattern().matcher(content);
            if (matcher.find()) {
                hits.add(rule.name());
                // 用同长度掩码替换，便于前端展示脱敏预览
                masked = rule.pattern().matcher(masked)
                        .replaceAll(m -> "*".repeat(Math.max(4, m.group().length())));
            }
        }
        // 一期词库中「拦截」级敏感词：与输入侧同一套词条，保证口径一致
        for (SensitiveWordEntity word : sensitiveWordRepository.findAll()) {
            if ("启用".equals(word.getStatus()) && "拦截".equals(word.getAction())
                    && !word.getWord().isBlank() && content.contains(word.getWord())) {
                hits.add("敏感词:" + word.getWord());
            }
        }
        if (hits.isEmpty()) {
            return GuardResult.pass(content);
        }

        // 违规产物：阻断交付 + 告警（高风险事件进入治理中心闭环）
        String reason = "产物内容违规：" + String.join("、", hits);
        if (recordRisk) {
            RiskEventEntity risk = new RiskEventEntity();
            risk.setId(Ids.next("risk"));
            risk.setTitle("产物内容检测未通过");
            risk.setLevel("高");
            risk.setType("敏感内容");
            risk.setTarget(target == null || target.isBlank() ? productName : target);
            risk.setDetail(reason + "；产物：" + productName);
            risk.setReporter(ActorContext.get());
            risk.setCreatedAt(LocalDateTime.now());
            riskEventRepository.save(risk);
        }
        return new GuardResult(true, List.copyOf(hits), masked);
    }

    /**
     * 强校验：违规直接抛 403，调用方必须中断交付。
     */
    public void requireSafe(String productName, String content, String target) {
        GuardResult result = inspect(productName, content, target);
        if (result.blocked()) {
            throw new BizException(403, "产物「" + productName + "」内容检测未通过（"
                    + String.join("、", result.hitRules()) + "），已阻断交付并生成风险事件");
        }
    }
}