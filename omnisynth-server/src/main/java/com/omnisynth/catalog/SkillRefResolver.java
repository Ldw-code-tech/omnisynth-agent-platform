package com.omnisynth.catalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code @技能} 引用解析器（T-M3-08）。
 *
 * <p>用户在对话里用 {@code @别名} 指定技能时，应优先命中该技能；没写 {@code @} 时，
 * 按技能声明的触发条件自动挑一个。本类只负责「解析 + 挑选」，不执行技能——
 * 执行仍走 {@link SkillExecutionService}，避免解析层和运行时耦合。</p>
 *
 * <p>解析规则：</p>
 * <ul>
 *   <li>{@code @} 后紧跟的连续非空白字符作为候选别名，尾部标点会被剥离
 *       （中文输入法常把 {@code @图表，} 的逗号一起带进来）；</li>
 *   <li>别名精确匹配优先，其次做前缀 / 包含匹配，避免用户少打一个字的场景直接失配；</li>
 *   <li>未写 {@code @} 时按「触发条件命中数」排序，最多命中一个，歧义时给出候选清单不瞎猜；</li>
 *   <li>已下架技能不参与自动匹配，明确点名时也返回下架状态由调用方提示。</li>
 * </ul>
 */
@Component
public class SkillRefResolver {

    private static final Logger log = LoggerFactory.getLogger(SkillRefResolver.class);

    /** 别名尾部常被带上的标点，匹配前统一剥掉 */
    private static final String TRAILING_PUNCTUATION = ",，.。;；:：!！?？、)）]】」』\"'“”";

    private final SkillExecutionService skillExecutionService;

    public SkillRefResolver(SkillExecutionService skillExecutionService) {
        this.skillExecutionService = skillExecutionService;
    }

    /**
     * 解析结果。
     *
     * @param matched   命中的技能组件，未命中为 null
     * @param cleaned   去掉 {@code @别名} 标记后的文本，可直接送模型
     * @param explicit  是否为用户显式 {@code @} 指定
     * @param alias     命中的别名（未命中为 null）
     * @param warnings  需要透出的提示（未找到、已下架、存在歧义等）
     */
    public record ResolveResult(ComponentEntity matched, String cleaned, boolean explicit,
                                String alias, List<String> warnings) {

        public boolean hit() {
            return matched != null;
        }
    }

    /** 扫描输入中的 {@code @xxx} 并匹配技能 */
    public ResolveResult resolve(String text) {
        String raw = text == null ? "" : text;
        List<String> warnings = new ArrayList<>();
        if (!raw.contains("@")) {
            return autoMatch(raw, warnings);
        }

        StringBuilder cleaned = new StringBuilder();
        ComponentEntity matched = null;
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
                ComponentEntity candidate = lookup(token);
                if (candidate != null) {
                    // 命中技能：标记整体从文本移除，交给外层按技能执行
                    matched = candidate;
                    matchedAlias = readAlias(candidate);
                    i = end;
                    continue;
                }
                // 不是技能，可能是 @文件 引用：原样保留，避免误伤 FileRefParser 的语法
                cleaned.append(c);
                i++;
                continue;
            }
            cleaned.append(c);
            i++;
        }

        String cleanedText = cleaned.toString().trim();
        if (matched == null) {
            warnings.add("未找到技能：" + firstToken(raw));
            return autoMatch(raw, warnings);
        }
        if ("已下架".equals(matched.getStatus())) {
            warnings.add("技能「" + matchedAlias + "」已下架，本次未按技能执行");
            return new ResolveResult(null, cleanedText, true, matchedAlias, warnings);
        }
        return new ResolveResult(matched, cleanedText, true, matchedAlias, warnings);
    }

    /** 未显式指定时：按触发条件命中挑选；无命中或歧义都返回 null，不瞎猜 */
    private ResolveResult autoMatch(String text, List<String> warnings) {
        List<ComponentEntity> skills = availableSkills();
        String lower = text.toLowerCase();
        List<ComponentEntity> hits = new ArrayList<>();
        for (ComponentEntity skill : skills) {
            if (containsTrigger(skill, lower)) {
                hits.add(skill);
            }
        }
        if (hits.size() == 1) {
            ComponentEntity only = hits.get(0);
            return new ResolveResult(only, text.trim(), false, readAlias(only), warnings);
        }
        if (hits.size() > 1) {
            List<String> aliases = hits.stream().map(this::readAlias).toList();
            warnings.add("检测到多个技能可能匹配，请用 @别名 明确指定：" + String.join("、", aliases));
        }
        return new ResolveResult(null, text.trim(), false, null, warnings);
    }

    /** 别名查技能：精确优先，其次前缀 / 包含，保证「@图」也能命中「图表」 */
    private ComponentEntity lookup(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        // 中文输入常写成「@图表画个饼图」：看到标点先按标点切一刀，逐段尝试
        for (String part : splitCandidates(token)) {
            ComponentEntity hit = matchAlias(part);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    /** 切候选：按标点分段，再把整段本身（含标点前内容）作为候选保留最左优先 */
    private List<String> splitCandidates(String token) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (char c : token.toCharArray()) {
            if (TRAILING_PUNCTUATION.indexOf(c) >= 0) {
                if (current.length() > 0) {
                    parts.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) {
            parts.add(current.toString());
        }
        // 无标点时必须整体匹配，避免「图表生成」被拆成「图表」误命中
        return parts.size() > 1 ? parts : List.of(token);
    }

    private ComponentEntity matchAlias(String token) {
        String target = token.toLowerCase();
        ComponentEntity prefix = null;
        ComponentEntity fuzzy = null;
        for (ComponentEntity entity : componentSkills()) {
            String alias = readAlias(entity);
            if (alias == null) {
                continue;
            }
            String lowerAlias = alias.toLowerCase();
            if (lowerAlias.equals(target)) {
                return entity;
            }
            if (prefix == null && lowerAlias.startsWith(target)) {
                prefix = entity;
            }
            if (fuzzy == null && lowerAlias.contains(target)) {
                fuzzy = entity;
            }
        }
        return prefix != null ? prefix : fuzzy;
    }

    private List<ComponentEntity> availableSkills() {
        return componentSkills().stream().filter(e -> !"已下架".equals(e.getStatus())).toList();
    }

    /** 全部技能形态组件；脏元数据在 SkillExecutionService 侧已降级为非技能，这里同样跳过 */
    private List<ComponentEntity> componentSkills() {
        List<ComponentEntity> result = new ArrayList<>();
        for (ComponentEntity entity : skillExecutionService.findAllSkillEntities()) {
            if (readAlias(entity) != null) {
                result.add(entity);
            }
        }
        return result;
    }

    private boolean containsTrigger(ComponentEntity entity, String lowerText) {
        SkillMeta meta = skillExecutionService.readMeta(entity);
        if (meta == null || meta.triggers() == null) {
            return false;
        }
        return meta.triggers().stream()
                .filter(t -> t != null && !t.isBlank())
                .anyMatch(t -> lowerText.contains(t.toLowerCase()));
    }

    private String readAlias(ComponentEntity entity) {
        SkillMeta meta = skillExecutionService.readMeta(entity);
        return meta == null ? null : meta.alias();
    }

    private String stripTrailing(String token) {
        int end = token.length();
        while (end > 0 && TRAILING_PUNCTUATION.indexOf(token.charAt(end - 1)) >= 0) {
            end--;
        }
        return token.substring(0, end);
    }

    private String firstToken(String raw) {
        int at = raw.indexOf('@');
        int end = at + 1;
        while (end < raw.length() && !Character.isWhitespace(raw.charAt(end))) {
            end++;
        }
        return stripTrailing(raw.substring(at + 1, end));
    }
}
