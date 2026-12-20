package com.omnisynth.prompt;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 提示词模板变量插值（T-M6-02）。
 *
 * <p>语法：{@code {{变量名}}}，变量名允许中英文、数字、下划线与短横线。
 * 插值错误不做静默替换，而是返回结构化结果，让前端能精确标红出问题位置：</p>
 * <ul>
 *   <li>{@code missing}：正文里用到、但调用方没给值的变量；</li>
 *   <li>{@code undeclared}：正文里用到、但模板变量清单没声明的变量（模板作者疏漏）；</li>
 *   <li>{@code unused}：模板声明了、正文里没用的变量（提示冗余）。</li>
 * </ul>
 *
 * <p>缺值时保留原占位符而不是替换成空串，避免「提示词少了一段」这种难排查的问题。</p>
 */
public final class PromptInterpolator {

    /** 占位符：{{name}}，name 允许中英文/数字/下划线/短横线 */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([\\p{L}\\p{N}_-]{1,40})\\s*}}");

    private PromptInterpolator() {
    }

    /**
     * 插值结果。
     *
     * @param text       插值后的正文
     * @param used       正文里出现的变量（按出现顺序去重）
     * @param missing    缺值的变量
     * @param undeclared 未声明的变量
     * @param unused     声明了但没用的变量
     */
    public record Result(String text, List<String> used, List<String> missing,
                         List<String> undeclared, List<String> unused) {

        public boolean ok() {
            return missing.isEmpty() && undeclared.isEmpty();
        }
    }

    /** 扫描正文里用到的变量名（按出现顺序去重） */
    public static List<String> scan(String template) {
        Set<String> names = new LinkedHashSet<>();
        if (template != null) {
            Matcher matcher = PLACEHOLDER.matcher(template);
            while (matcher.find()) {
                names.add(matcher.group(1));
            }
        }
        return new ArrayList<>(names);
    }

    /**
     * 插值。
     *
     * @param template   模板正文
     * @param values     变量值；null 视为空表
     * @param declared   模板声明的变量清单；null 或空表示不做「声明校验」
     */
    public static Result render(String template, Map<String, ?> values, List<String> declared) {
        String source = template == null ? "" : template;
        Map<String, ?> safeValues = values == null ? Map.of() : values;
        List<String> used = scan(source);
        List<String> missing = new ArrayList<>();
        List<String> undeclared = new ArrayList<>();
        boolean checkDeclared = declared != null && !declared.isEmpty();

        Matcher matcher = PLACEHOLDER.matcher(source);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            Object value = safeValues.get(name);
            String replacement = value == null ? null : String.valueOf(value);
            if (replacement == null || replacement.isBlank()) {
                if (!missing.contains(name)) {
                    missing.add(name);
                }
                // 缺值保留原占位符：让使用者一眼看出哪一段没填
                matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);

        if (checkDeclared) {
            for (String name : used) {
                if (!declared.contains(name) && !undeclared.contains(name)) {
                    undeclared.add(name);
                }
            }
        }
        List<String> unused = new ArrayList<>();
        if (checkDeclared) {
            for (String name : declared) {
                if (name != null && !name.isBlank() && !used.contains(name.trim())) {
                    unused.add(name.trim());
                }
            }
        }
        return new Result(out.toString(), used, missing, undeclared, unused);
    }

    /** 把逗号/换行分隔的变量清单归一化为去重列表 */
    public static List<String> parseDeclared(String raw) {
        List<String> result = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        for (String part : raw.split("[,，\\n\\r;；]")) {
            String name = part.trim();
            if (!name.isEmpty() && !result.contains(name)) {
                result.add(name);
            }
        }
        return result;
    }
}
