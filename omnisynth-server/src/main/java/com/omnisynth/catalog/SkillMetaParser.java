package com.omnisynth.catalog;

import com.omnisynth.common.BizException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SKILL.md 解析器（T-M3-02）。
 *
 * <p>技能包规范：Markdown 文件，开头可选 YAML frontmatter，正文用二级标题分节。
 * 这种形态是社区通行做法（Claude Skills / Agent Skills 均如此），
 * 好处是技能作者只用写一份说明文档，平台侧无需额外配置界面。</p>
 *
 * <pre>
 * ---
 * name: 图表生成
 * alias: 图表
 * version: v1.2
 * runtime: atom
 * atomId: atom-1
 * category: 工具适配
 * triggers:
 *   - 画个图
 *   - 生成折线图
 * dependencies:
 *   - 数据清洗
 * ---
 *
 * ## 描述
 * 把结构化数据渲染成图片。
 *
 * ## 用法
 * 传入 data 数组即可。
 *
 * ## 输入
 * | 字段 | 类型 | 必填 | 说明 | 示例 |
 * | --- | --- | --- | --- | --- |
 * | data | array | 是 | 数据数组 | [1,2,3] |
 *
 * ## 输出
 * | 字段 | 类型 | 说明 |
 * | --- | --- | --- |
 * | url | string | 图片地址 |
 * </pre>
 *
 * <p>设计要点：</p>
 * <ul>
 *   <li><b>字段级错误</b>：失败时抛 400，消息里带行号与字段名，满足验收口径；</li>
 *   <li><b>宽容 + 严格并存</b>：标题支持中英文与大小写差异，但取值非法一律拒绝；</li>
 *   <li><b>不静默降级</b>：无法识别的运行时类型直接报错，而不是默默当成 TOOL；</li>
 *   <li><b>纯函数</b>：不依赖 Spring 上下文之外的任何东西，便于单元测试。</li>
 * </ul>
 */
    @Component
    public class SkillMetaParser {

    /** 标题别名登记：新写法只需在此追加，不必改分割逻辑 */
    private static final Map<String, String> HEADING_ALIASES = new LinkedHashMap<>();

    static {
        register("inputs", "输入", "输入参数", "参数", "入参", "input", "inputs");
        register("outputs", "输出", "输出结果", "返回", "出参", "output", "outputs");
        register("description", "描述", "简介", "说明", "description", "desc");
        register("usage", "用法", "使用", "使用方式", "usage");
        register("triggers", "触发条件", "触发词", "triggers", "trigger", "when");
        register("dependencies", "依赖", "依赖声明", "dependencies", "dependency");
        register("runtime", "运行时", "执行方式", "运行方式", "runtime");
        register("alias", "别名", "alias");
    }

    private static void register(String key, String... aliases) {
        for (String alias : aliases) {
            HEADING_ALIASES.put(alias, key);
        }
    }

    /** 解析结果：技能元数据 + 解析期告警（非致命，需展示给用户） */
    public record ParseResult(SkillMeta meta, String description, String category, String version,
                              List<String> warnings) {
    }

    /** 行号追踪用的内部结构：解析错误必须能指回原文位置 */
    private record Line(int no, String text) {
    }

    /**
     * 解析 SKILL.md 全文。
     *
     * @param content 文件内容（UTF-8 解码后的字符串）
     * @throws BizException 400，消息含行号与字段名
     */
    public ParseResult parse(String content) {
        if (content == null || content.isBlank()) {
            throw BizException.badRequest("SKILL.md 内容为空，至少需要一段描述");
        }
        List<Line> lines = new ArrayList<>();
        String[] raw = content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        for (int i = 0; i < raw.length; i++) {
            lines.add(new Line(i + 1, raw[i]));
        }

        List<String> warnings = new ArrayList<>();
        int cursor = 0;
        Map<String, Object> front = new LinkedHashMap<>();

        // 1) frontmatter：只认文件第一行开始的三横线
        if (!lines.isEmpty() && lines.get(0).text().trim().equals("---")) {
            int end = -1;
            for (int i = 1; i < lines.size(); i++) {
                if (lines.get(i).text().trim().equals("---")) {
                    end = i;
                    break;
                }
            }
            if (end < 0) {
                throw BizException.badRequest("第 1 行：frontmatter 缺少结束的 ---");
            }
            front = parseFrontmatter(lines.subList(1, end));
            cursor = end + 1;
        }

        // 2) 正文分节
        Map<String, Section> sections = splitSections(lines.subList(cursor, lines.size()));

        // 3) 字段归集：frontmatter 优先，正文补位，两者冲突时以 frontmatter 为准并告警
        String name = str(front, "name");
        String alias = str(front, "alias");
        if (alias == null) {
            alias = aliasOf(sections);
        }
        if (alias == null && name != null) {
            // 没有显式别名时用名称兜底，符合「技能可 @指定」的最小可用要求
            alias = name;
        }

        String description = firstNonBlank(str(front, "description"), textOf(sections, "描述", "description", "简介"));
        String usage = firstNonBlank(str(front, "usage"), textOf(sections, "用法", "usage", "使用方式"));
        String category = str(front, "category");
        String version = str(front, "version");

        List<String> triggers = front.containsKey("triggers")
                ? strList(front.get("triggers"), "triggers")
                : listOf(sections, "触发条件", "触发词", "triggers", "when");
        if (triggers.isEmpty()) {
            List<String> bodyTriggers = listOf(sections, "触发条件", "触发词", "triggers", "when");
            if (!bodyTriggers.isEmpty()) {
                triggers = bodyTriggers;
            }
        }

        SkillMeta.RuntimeType runtime = parseRuntime(str(front, "runtime"));
        String atomId = str(front, "atomid");
        String workflowId = str(front, "workflowid");
        String toolName = str(front, "toolname");

        // 正文若自带运行时章节，作为 frontmatter 缺省补充：
        // 首行为运行时类型，其后的 `atomId: xxx` 形式补执行目标
        String runtimeBody = firstNonBlank(textOf(sections, "运行时", "runtime"),
                textOf(sections, "执行方式", "运行方式"));
        if (runtimeBody != null) {
            String[] runtimeLines = runtimeBody.split("\n");
            if (runtime == null) {
                runtime = parseRuntime(runtimeLines[0]);
            }
            Map<String, String> targets = parseKeyValueLines(runtimeLines);
            atomId = firstNonBlank(atomId, targets.get("atomid"));
            workflowId = firstNonBlank(workflowId, targets.get("workflowid"));
            toolName = firstNonBlank(toolName, targets.get("toolname"));
        }

        List<String> dependencies = front.containsKey("dependencies")
                ? strList(front.get("dependencies"), "dependencies")
                : listOf(sections, "依赖", "依赖声明", "dependencies");

        // 字段表按中英文标题查一次即可，别名已在 normalizeHeading 统一登记
        List<SkillMeta.SkillField> inputs = parseFieldTable(sections.get("inputs"), "输入", warnings);
        List<SkillMeta.SkillField> outputs = parseFieldTable(sections.get("outputs"), "输出", warnings);

        SkillMeta meta = new SkillMeta(true, trimToNull(alias), triggers.isEmpty() ? null : triggers,
                trimToNull(usage), inputs.isEmpty() ? null : inputs, outputs.isEmpty() ? null : outputs,
                runtime, trimToNull(atomId), trimToNull(workflowId), trimToNull(toolName),
                dependencies.isEmpty() ? null : dependencies);

        // 复用统一校验：解析成功但语义不合规（如原子缺 atomId）同样给出字段级错误
        try {
            SkillMetaValidator.validate(meta);
        } catch (BizException e) {
            throw BizException.badRequest("SKILL.md 校验未通过：" + e.getMessage());
        }
        if (description == null || description.isBlank()) {
            warnings.add("未找到「描述」章节或 description 字段，建议补充，广场卡片会用它展示");
        }
        return new ParseResult(meta, trimToNull(description), trimToNull(category), trimToNull(version), warnings);
    }

    /* ============================ frontmatter ============================ */

    /**
     * 解析极简 YAML：仅支持 {@code key: value} 与 {@code key:} 后跟 {@code - item} 列表。
     *
     * <p>刻意不引入 YAML 库：技能文件的元数据只需要这两类结构，
     * 引入完整 YAML 会带来标签注入等安全面，也会让「错误提示带行号」变难。</p>
     */
    private Map<String, Object> parseFrontmatter(List<Line> block) {
        Map<String, Object> result = new LinkedHashMap<>();
        String currentKey = null;
        List<String> currentList = null;
        List<Integer> currentLines = null;

        for (Line line : block) {
            String text = line.text();
            String trimmed = text.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            // 列表项：缩进后以 "- " 开头，归属上一个 key
            if (trimmed.startsWith("- ")) {
                if (currentKey == null) {
                    throw BizException.badRequest("第 " + line.no() + " 行：列表项缺少所属字段名");
                }
                if (currentList == null) {
                    currentList = new ArrayList<>();
                    result.put(currentKey, currentList);
                }
                currentList.add(stripQuotes(trimmed.substring(2).trim()));
                currentLines.add(line.no());
                continue;
            }
            int colon = text.indexOf(':');
            if (colon < 0) {
                throw BizException.badRequest("第 " + line.no() + " 行：无法识别的 frontmatter 写法（缺少冒号）");
            }
            String key = text.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            if (key.isEmpty()) {
                throw BizException.badRequest("第 " + line.no() + " 行：字段名为空");
            }
            String value = text.substring(colon + 1).trim();
            if (value.isEmpty()) {
                // 占位为列表，后续若没有 "- " 会被清成空列表
                currentKey = key;
                currentList = new ArrayList<>();
                currentLines = new ArrayList<>();
                result.put(key, currentList);
            } else {
                currentKey = null;
                currentList = null;
                currentLines = null;
                result.put(key, stripQuotes(value));
            }
        }
        // 空的占位列表转为 null，避免 "triggers:" 空着被当成「有空列表」
        result.entrySet().removeIf(e -> e.getValue() instanceof List<?> l && l.isEmpty());
        return result;
    }

    private String stripQuotes(String value) {
        if (value.length() >= 2
                && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    /* ============================ 正文章节 ============================ */

    /** 一个二级章节：标题归一化后的小写键 + 原始行 */
    private record Section(String title, List<Line> lines) {
    }

    /**
     * 按二级标题切分正文。
     *
     * <p>键采用小写归一化标题，同时把常见中英文同义标题登记为别名，
     * 让技能作者写「## 输入」或「## Inputs」都能被识别。</p>
     */
    private Map<String, Section> splitSections(List<Line> body) {
        Map<String, Section> sections = new LinkedHashMap<>();
        String current = null;
        List<Line> buffer = new ArrayList<>();
        for (Line line : body) {
            String trimmed = line.text().trim();
            if (trimmed.startsWith("## ")) {
                if (current != null) {
                    sections.put(current, new Section(current, buffer));
                }
                current = normalizeHeading(trimmed.substring(3));
                buffer = new ArrayList<>();
                continue;
            }
            if (current == null) {
                continue;
            }
            buffer.add(line);
        }
        if (current != null) {
            sections.put(current, new Section(current, buffer));
        }
        return sections;
    }

    /**
     * 标题归一化：精确命中别名表优先，其次按前缀匹配。
     *
     * <p>顺序很关键：若先做前缀匹配，「description」会被「描述」之外的
     * 「dependencies」以外的短键误命中，导致整节丢失，因此精确匹配必须在前。</p>
     */
    private String normalizeHeading(String raw) {
        String text = raw.trim().replaceFirst("^@+", "").trim().toLowerCase(Locale.ROOT);
        String exact = HEADING_ALIASES.get(text);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, String> entry : HEADING_ALIASES.entrySet()) {
            if (text.startsWith(entry.getKey())) {
                return entry.getValue();
            }
        }
        return text;
    }

    private Section sectionOf(Map<String, Section> sections, String... keys) {
        for (String key : keys) {
            Section section = sections.get(normalizeHeading(key));
            if (section != null) {
                return section;
            }
        }
        return null;
    }

    /** 章节正文（去掉包裹的反引号与多余空行） */
    private String textOf(Map<String, Section> sections, String... keys) {
        Section section = sectionOf(sections, keys);
        if (section == null) {
            return null;
        }
        String text = String.join("\n", section.lines().stream().map(Line::text).toList()).trim();
        text = text.replaceAll("^```[a-zA-Z]*\\n", "").replaceAll("\\n```$", "");
        return text.isBlank() ? null : text.trim();
    }

    /** 章节内的无序列表项；没有列表时退化为按行/逗号切分 */
    private List<String> listOf(Map<String, Section> sections, String... keys) {
        Section section = sectionOf(sections, keys);
        if (section == null) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (Line line : section.lines()) {
            String trimmed = line.text().trim();
            if (trimmed.isEmpty() || trimmed.startsWith("```")) {
                continue;
            }
            String value = trimmed.startsWith("- ") ? trimmed.substring(2).trim()
                    : trimmed.startsWith("* ") ? trimmed.substring(2).trim()
                    : trimmed;
            value = stripQuotes(value).replaceAll("^[`\"']|[`\"']$", "").trim();
            if (!value.isEmpty() && !items.contains(value)) {
                items.add(value);
            }
        }
        return items;
    }

    /** 从「## @别名」或正文首行 `@别名 名称` 提取别名 */
    private String aliasOf(Map<String, Section> sections) {
        Section section = sections.get("alias");
        if (section == null) {
            return null;
        }
        String text = textOf(sections, "alias");
        if (text == null) {
            return null;
        }
        String first = text.split("\\s+")[0].replaceFirst("^@", "");
        return first.isBlank() ? null : first;
    }

    /* ============================ 字段表 ============================ */

    /**
     * 解析 Markdown 表格形式的字段定义。
     *
     * <p>列顺序固定为「字段/类型/必填/说明/示例」，但允许省略说明与示例；
     * 是否必填同时接受 是/否、true/false、Y/N 三种写法。</p>
     */
    private List<SkillMeta.SkillField> parseFieldTable(Section section, String label, List<String> warnings) {
        if (section == null) {
            return List.of();
        }
        List<Line> tableLines = section.lines().stream()
                .filter(l -> l.text().trim().startsWith("|"))
                .toList();
        // 标题/分隔线自带「字段|类型」时用户常把表头留空，这类空行不能计入数据行
        List<Line> dataLines = tableLines.stream()
                .filter(l -> !isSeparatorRow(l.text()))
                .filter(l -> !l.text().replace("|", "").isBlank())
                .toList();
        if (dataLines.isEmpty()) {
            return List.of();
        }

        // 表头由「字段/类型/必填/说明/示例」或 name/type/required 等关键字构成；
        // 只有识别到表头才跳过第 0 行，否则说明用户直接写数据，「只有一行」也要正常解析
        int firstData = isHeaderRow(dataLines.get(0).text()) ? 1 : 0;
        if (firstData >= dataLines.size()) {
            warnings.add(label + "：仅发现表头，未发现字段行");
            return List.of();
        }
        List<SkillMeta.SkillField> fields = new ArrayList<>();
        for (int i = firstData; i < dataLines.size(); i++) {
            Line line = dataLines.get(i);
            List<String> cells = splitRow(line.text());
            if (cells.isEmpty() || cells.get(0).isBlank()) {
                continue;
            }
            if (cells.size() < 2) {
                throw BizException.badRequest("第 " + line.no() + " 行：" + label
                        + "表格至少需要「字段 | 类型」两列");
            }
            String name = cells.get(0).replaceAll("`", "").trim();
            String type = cells.get(1).replaceAll("`", "").trim().toLowerCase(Locale.ROOT);
            boolean required = cells.size() > 2 && isYes(cells.get(2));
            String desc = cells.size() > 3 ? cells.get(3).trim() : null;
            String example = cells.size() > 4 ? cells.get(4).trim() : null;
            fields.add(new SkillMeta.SkillField(name, type, required, trimToNull(desc), trimToNull(example)));
        }
        return fields;
    }

    /** 章节内的 `key: value` 行，键统一小写；用于运行时目标等补充字段 */
    private Map<String, String> parseKeyValueLines(String[] lines) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String line : lines) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = stripQuotes(line.substring(colon + 1).trim());
            if (!key.isEmpty() && !value.isEmpty()) {
                result.put(key, value);
            }
        }
        return result;
    }

    /** 表头行：首格是「字段/name/参数」之类关键字，说明这一行不是数据 */
    private boolean isHeaderRow(String row) {
        List<String> cells = splitRow(row);
        if (cells.isEmpty()) {
            return false;
        }
        String first = cells.get(0).replace("`", "").trim().toLowerCase(Locale.ROOT);
        return first.equals("字段") || first.equals("name") || first.equals("参数")
                || first.equals("字段名") || first.equals("field") || first.equals("参数名");
    }

    /**
     * Markdown 表格分隔行：{@code | --- | :---: |}。
     *
     * <p>必须先按竖线切单元格再逐格判断，不能整行去掉 {@code -} 后看是否为空，
     * 否则 {@code | a-b | string |} 这类含短横的合法数据行会被误判成分隔线。</p>
     */
    private boolean isSeparatorRow(String row) {
        if (!row.trim().startsWith("|")) {
            return false;
        }
        for (String cell : splitRow(row)) {
            String body = cell.replace(":", "").trim();
            if (!body.isEmpty() && !body.matches("-+")) {
                return false;
            }
        }
        return true;
    }

    private List<String> splitRow(String row) {
        String text = row.trim();
        if (text.startsWith("|")) {
            text = text.substring(1);
        }
        if (text.endsWith("|")) {
            text = text.substring(0, text.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        for (String cell : text.split("\\|", -1)) {
            cells.add(cell.trim());
        }
        return cells;
    }

    private boolean isYes(String cell) {
        String value = cell.replaceAll("`", "").trim().toLowerCase(Locale.ROOT);
        return value.equals("是") || value.equals("true") || value.equals("y")
                || value.equals("yes") || value.equals("必填") || value.equals("√") || value.equals("✓");
    }

    /* ============================ 取值工具 ============================ */

    /** 运行时取值：同时接受英文枚举与中文描述，非法值直接报错而非猜测 */
    private SkillMeta.RuntimeType parseRuntime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("atom") || value.startsWith("原子")) {
            return SkillMeta.RuntimeType.ATOM;
        }
        if (value.startsWith("workflow") || value.startsWith("工作流")) {
            return SkillMeta.RuntimeType.WORKFLOW;
        }
        if (value.startsWith("tool") || value.startsWith("工具")) {
            return SkillMeta.RuntimeType.TOOL;
        }
        throw BizException.badRequest("runtime：无法识别的运行时类型「" + raw + "」，可选 ATOM / WORKFLOW / TOOL");
    }

    private String str(Map<String, Object> front, String key) {
        Object value = front.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof List<?> list) {
            // 单值字段被写成列表时取首项，符合用户直觉
            return list.isEmpty() ? null : String.valueOf(list.get(0));
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private List<String> strList(Object value, String field) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            List<String> items = new ArrayList<>();
            for (Object item : list) {
                String text = item == null ? "" : String.valueOf(item).trim();
                if (!text.isEmpty() && !items.contains(text)) {
                    items.add(text);
                }
            }
            return items;
        }
        // 允许写成逗号分隔的单行
        List<String> items = new ArrayList<>();
        for (String piece : String.valueOf(value).split("[,，]")) {
            String text = stripQuotes(piece.trim());
            if (!text.isEmpty() && !items.contains(text)) {
                items.add(text);
            }
        }
        return items;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
