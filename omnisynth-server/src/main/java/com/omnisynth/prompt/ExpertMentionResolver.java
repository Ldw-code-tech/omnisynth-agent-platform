package com.omnisynth.prompt;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code @专家} 解析（T-M6-06）。
 *
 * <p>与 {@code @技能} 保持同一套文本规则（技能侧在 {@code SkillRefResolver}）：
 * 从文本里剥出 {@code @xxx}，命中专家则替换为专家提示词片段，未命中则原样保留，
 * 以免把 {@code @文件} 之类的语法误伤。</p>
 *
 * <p>本类只做纯文本处理，不落库、不调用模型，方便单测覆盖边界。</p>
 */
@Component
public class ExpertMentionResolver {

    /** 需要从别名尾部剥离的标点（中文输入法常把标点带进别名） */
    private static final String TRAILING_PUNCTUATION = ",，.。;；:：!！?？、)）]】」』\"'“”";

    /**
     * 解析结果。
     *
     * @param expert      命中的专家；未命中为 null
     * @param cleaned     去掉 {@code @别名} 后的正文
     * @param explicit    是否显式写了 @
     * @param alias       命中的别名
     * @param warnings    告警（如专家已下架）
     */
    public record ResolveResult(ExpertEntity expert, String cleaned, boolean explicit,
                                String alias, List<String> warnings) {
        public boolean hit() {
            return expert != null;
        }
    }

    private final ExpertService expertService;

    public ExpertMentionResolver(ExpertService expertService) {
        this.expertService = expertService;
    }

    /** 扫描文本中的 {@code @专家} */
    public ResolveResult resolve(String text) {
        String raw = text == null ? "" : text;
        List<String> warnings = new ArrayList<>();
        if (!raw.contains("@")) {
            return new ResolveResult(null, raw.trim(), false, null, warnings);
        }
        StringBuilder cleaned = new StringBuilder();
        ExpertEntity matched = null;
        String matchedAlias = null;
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (c == '@' && i + 1 < raw.length() && !Character.isWhitespace(raw.charAt(i + 1))) {
                int start = i + 1;
                int end = start;
                while (end < raw.length() && !Character.isWhitespace(raw.charAt(end))) {
                    end++;
                }
                String token = stripTrailing(raw.substring(start, end));
                ExpertEntity candidate = expertService.findByAlias(token);
                if (candidate != null) {
                    if (matched == null) {
                        matched = candidate;
                        matchedAlias = candidate.getAlias();
                    }
                    // 命中：只移除 @别名 本身，别名后紧跟的标点与正文保留，避免吃掉用户问题
                    i = start + token.length();
                    continue;
                }
                // 未命中：原样保留，可能是 @文件引用
                cleaned.append(c);
                i++;
                continue;
            }
            cleaned.append(c);
            i++;
        }
        String cleanedText = cleaned.toString().trim();
        if (matched == null) {
            return new ResolveResult(null, cleanedText, true, null, warnings);
        }
        if ("已下架".equals(matched.getStatus()) || "待审批".equals(matched.getStatus())) {
            warnings.add("专家「" + matchedAlias + "」当前状态为" + matched.getStatus() + "，本次未按专家执行");
            return new ResolveResult(null, cleanedText, true, matchedAlias, warnings);
        }
        return new ResolveResult(matched, cleanedText, true, matchedAlias, warnings);
    }

    /** 从尾部剥离标点，并按标点切开只取第一段（处理「@财务，帮我看下」这类连写） */
    static String stripTrailing(String token) {
        String value = token == null ? "" : token;
        int cut = value.length();
        for (int i = 0; i < value.length(); i++) {
            if (TRAILING_PUNCTUATION.indexOf(value.charAt(i)) >= 0) {
                cut = i;
                break;
            }
        }
        return value.substring(0, cut).trim();
    }
}
