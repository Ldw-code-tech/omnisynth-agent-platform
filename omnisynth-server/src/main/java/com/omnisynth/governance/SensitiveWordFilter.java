package com.omnisynth.governance;

import com.omnisynth.common.BizException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 敏感词前置拦截（M14 / T-M14-02）。
 *
 * <p>设计要点：</p>
 * <ul>
 *   <li><b>复用一期词库</b>：直接读 {@code os_sensitive_word}，不新建表、不另存副本，
 *       治理中心增删改词条后立即对下一次调用生效（每次校验都实时查库）；</li>
 *   <li><b>只拦「拦截」处置</b>：词条处置动作分「拦截 / 脱敏 / 告警」三类，
 *       本组件只负责前置阻断「拦截」类；脱敏与告警不阻断，交由
 *       {@link GovernanceService#checkText} 做脱敏与风险留痕；</li>
 *   <li><b>命中即可定位</b>：返回值携带命中词与等级，调用方包装成 403 中文原因透出。</li>
 * </ul>
 *
 * <p>与聊天的关系：{@code ChatService} 入口调用本组件做前置拦截，
 * 再调用 {@code PromptInjectionDetector} 做注入检测，两道闸独立生效。</p>
 */
@Component
public class SensitiveWordFilter {

    /** 前置拦截结果 */
    public record FilterResult(boolean blocked, List<String> words, String message) {

        /** 放行结果 */
        public static FilterResult pass() {
            return new FilterResult(false, List.of(), null);
        }
    }

    private final SensitiveWordRepository sensitiveWordRepository;

    public SensitiveWordFilter(SensitiveWordRepository sensitiveWordRepository) {
        this.sensitiveWordRepository = sensitiveWordRepository;
    }

    /**
     * 前置校验：命中任一「拦截」级敏感词即返回 blocked=true（不抛异常，
     * 由调用方决定提示方式；需要直接中断时用 {@link #requireClean}）。
     *
     * @param text 待校验文本（用户输入 / 智能体指令 / 工具参数）
     */
    @Transactional(readOnly = true)
    public FilterResult check(String text) {
        if (text == null || text.isBlank()) {
            return FilterResult.pass();
        }
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> blocked = sensitiveWordRepository.findAll().stream()
                // 词库变更即时生效：每次实时读取，不做本地缓存
                .filter(word -> "启用".equals(word.getStatus()) && "拦截".equals(word.getAction()))
                .filter(word -> !word.getWord().isBlank())
                .filter(word -> lower.contains(word.getWord().toLowerCase(Locale.ROOT)))
                .map(SensitiveWordEntity::getWord)
                .distinct()
                .toList();
        if (blocked.isEmpty()) {
            return FilterResult.pass();
        }
        return new FilterResult(true, blocked,
                "输入命中敏感词「" + String.join("、", blocked) + "」，已被前置拦截，请修改后重试");
    }

    /**
     * 强校验：命中直接抛 403，供必须在入口阻断的链路使用。
     */
    @Transactional(readOnly = true)
    public void requireClean(String text) {
        FilterResult result = check(text);
        if (result.blocked()) {
            throw new BizException(403, result.message());
        }
    }

    /**
     * 脱敏：把命中「脱敏」处置的敏感词替换为词条指定值（未指定则 ***）。
     * 用于输出侧对产物 / 回复文本做合规处理。
     */
    public String sanitize(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String result = text;
        for (SensitiveWordEntity word : sensitiveWordRepository.findAll()) {
            if (!"启用".equals(word.getStatus()) || !"脱敏".equals(word.getAction())
                    || word.getWord().isBlank()) {
                continue;
            }
            String replacement = word.getReplacement() == null || word.getReplacement().isBlank()
                    ? "***" : word.getReplacement();
            result = result.replaceAll("(?i)" + Pattern.quote(word.getWord()), replacement);
        }
        return result;
    }
}