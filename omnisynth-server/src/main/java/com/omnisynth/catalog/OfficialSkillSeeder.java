package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

import com.omnisynth.catalog.SkillMeta.RuntimeType;

/**
 * 官方预置技能（T-M3-16）。
 *
 * <p>冷启动时技能广场必须有内容，否则用户第一次进入看到空广场，无法判断技能形态能做什么。
 * 这里按「复用组件中心」的约束，直接往 {@code os_component} 写带 {@code skillMetaJson} 的记录，
 * 不新建技能表。</p>
 *
 * <p>与 {@link CatalogSeeder} 的差异：官方技能只在「一个技能都没有」时写入，
 * 且不覆盖运营后续编辑或下架的技能（按别名判重），保证重启幂等。</p>
 */
@Component
@Order(20)
public class OfficialSkillSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OfficialSkillSeeder.class);

    private final ComponentRepository componentRepository;
    private final AtomRepository atomRepository;
    private final ObjectMapper objectMapper;

    public OfficialSkillSeeder(ComponentRepository componentRepository, AtomRepository atomRepository,
                               ObjectMapper objectMapper) {
        this.componentRepository = componentRepository;
        this.atomRepository = atomRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        // 已有任何技能就跳过：避免把运营下架/改过的技能又灌回来
        if (hasAnySkill()) {
            return;
        }
        String atomId = firstAtomId();
        int created = 0;
        created += seed("图表生成", "多模态", "图表", "已上架",
                "根据一句话描述或数据表生成柱状图、折线图、饼图，输出可直接嵌入的图表配置",
                List.of("画个图", "生成图表", "做个饼图", "柱状图"),
                List.of(field("data", "string", true, "数据来源或一句话描述", "近半年销售额"),
                        field("chartType", "string", false, "图表类型", "bar"),
                        field("title", "string", false, "图表标题", "销售额趋势")),
                field("chartOption", "object", true, "图表配置", null),
                RuntimeType.ATOM, atomId, null, null);
        created += seed("文档生成", "工具适配", "文档", "已上架",
                "按模板把要点扩写为结构化文档，支持标题层级、表格与要点列表",
                List.of("写个文档", "生成报告", "整理成文档"),
                List.of(field("outline", "string", true, "大纲或要点", "季度总结：目标、进展、风险"),
                        field("template", "string", false, "模板名称", "季度总结")),
                field("document", "string", true, "文档正文（Markdown）", null),
                RuntimeType.ATOM, atomId, null, null);
        created += seed("网页抓取", "工具适配", "抓取", "已上架",
                "抓取指定网页正文并转为 Markdown，自动去除导航与广告",
                List.of("抓取网页", "打开链接", "获取网页内容"),
                List.of(field("url", "string", true, "目标网址", "https://example.com"),
                        field("maxChars", "number", false, "正文截断长度", "8000")),
                field("markdown", "string", true, "网页正文", null),
                RuntimeType.TOOL, null, null, "web_fetch");
        created += seed("数据汇总", "工具适配", "汇总", "已上架",
                "把多份表格或明细数据按维度分组汇总，输出统计指标与合计行",
                List.of("汇总一下", "统计合计", "按维度汇总"),
                List.of(field("rows", "array", true, "明细数据", "[]"),
                        field("groupBy", "string", false, "分组字段", "部门")),
                field("summary", "object", true, "汇总结果", null),
                RuntimeType.ATOM, atomId, null, null);
        created += seed("代码执行", "工具适配", "执行", "已上架",
                "在隔离沙箱中执行 Python 片段，用于数据处理与算法验证",
                List.of("跑一下代码", "执行脚本", "算一下"),
                List.of(field("code", "string", true, "待执行代码", "print(sum(range(10)))")),
                field("stdout", "string", true, "标准输出", null),
                RuntimeType.TOOL, null, null, "code_run");
        created += seed("表格解析", "多模态", "表格", "已上架",
                "解析 Excel / CSV 文件结构，返回表头与样例行，便于下游分析",
                List.of("解析表格", "读取excel", "看看这个表"),
                List.of(field("file", "file", true, "表格文件", null),
                        field("sheet", "string", false, "工作表名", "Sheet1")),
                field("headers", "array", true, "表头", null),
                RuntimeType.ATOM, atomId, null, null);
        created += seed("会议纪要", "工具适配", "纪要", "已上架",
                "把转写文本整理为结构化会议纪要，抽取决议与待办",
                List.of("整理会议纪要", "会议总结", "抽取待办"),
                List.of(field("transcript", "string", true, "会议转写文本", null)),
                field("minutes", "object", true, "纪要（决议+待办）", null),
                RuntimeType.ATOM, atomId, null, null);
        created += seed("合规审核", "留痕审计", "合规", "待上架",
                "检测文本中的绝对化用语、敏感词与合规风险，返回命中位置与建议",
                List.of("合规检查", "敏感词检测", "审核一下"),
                List.of(field("text", "string", true, "待审核文本", null)),
                field("findings", "array", true, "风险项列表", null),
                RuntimeType.ATOM, atomId, null, null);
        created += seed("知识检索", "RAG", "检索", "已上架",
                "基于企业知识库做混合检索，返回带引用出处的片段",
                List.of("查知识库", "检索资料", "找一下制度"),
                List.of(field("query", "string", true, "检索问题", "差旅报销标准"),
                        field("topK", "number", false, "返回条数", "5")),
                field("citations", "array", true, "命中片段与出处", null),
                RuntimeType.ATOM, atomId, null, null);
        created += seed("翻译润色", "工具适配", "翻译", "已上架",
                "中英互译并对译文做母语级润色，保留术语与格式",
                List.of("翻译一下", "润色这段", "中译英"),
                List.of(field("text", "string", true, "原文", null),
                        field("targetLang", "string", false, "目标语言", "en")),
                field("translated", "string", true, "译文", null),
                RuntimeType.ATOM, atomId, null, null);
        created += seed("PPT 大纲", "工具适配", "大纲", "待上架",
                "把主题或文档转为演示大纲，输出每页标题与要点",
                List.of("写个ppt大纲", "生成演示大纲"),
                List.of(field("topic", "string", true, "主题或素材", "二期平台汇报")),
                field("slides", "array", true, "每页标题与要点", null),
                RuntimeType.ATOM, atomId, null, null);
        created += seed("邮件撰写", "工具适配", "邮件", "已上架",
                "按收件人与意图撰写正式商务邮件，支持语气调整",
                List.of("写封邮件", "起草邮件"),
                List.of(field("intent", "string", true, "邮件目的", "申请延期交付"),
                        field("tone", "string", false, "语气", "正式")),
                field("email", "string", true, "邮件正文", null),
                RuntimeType.ATOM, atomId, null, null);
        log.info("官方预置技能写入 {} 条，技能广场冷启动非空", created);
    }

    private boolean hasAnySkill() {
        for (ComponentEntity entity : componentRepository.findAll()) {
            SkillMeta meta = readMeta(entity);
            if (meta != null && meta.isSkill()) {
                return true;
            }
        }
        return false;
    }

    private SkillMeta readMeta(ComponentEntity entity) {
        if (entity.getSkillMetaJson() == null || entity.getSkillMetaJson().isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(entity.getSkillMetaJson(), SkillMeta.class);
        } catch (Exception e) {
            return null;
        }
    }

    /** 原子技能需要一个真实原子兜底，没有原子时降级为工具技能，避免指向不存在的原子 */
    private String firstAtomId() {
        return atomRepository.findAll().stream().findFirst().map(AtomEntity::getId).orElse(null);
    }

    private static SkillMeta.SkillField field(String name, String type, boolean required,
                                              String desc, String example) {
        return new SkillMeta.SkillField(name, type, required, desc, example);
    }

    private int seed(String name, String category, String alias, String status, String description,
                     List<String> triggers, List<SkillMeta.SkillField> inputs, SkillMeta.SkillField output,
                     SkillMeta.RuntimeType runtime, String atomId, String workflowId, String toolName) {
        if (runtime == SkillMeta.RuntimeType.ATOM && atomId == null) {
            // 无原子可用时退化为工具技能，保证技能可被解析但不指向悬空原子
            runtime = SkillMeta.RuntimeType.TOOL;
            toolName = "web_fetch";
        }
        SkillMeta meta = new SkillMeta(true, alias, triggers, null, inputs, List.of(output), runtime,
                atomId, workflowId, toolName, null);

        ComponentEntity entity = new ComponentEntity();
        entity.setId(Ids.next("comp"));
        entity.setName(name);
        entity.setCategory(category);
        entity.setVersion("v1.0");
        entity.setDescription(description);
        entity.setDependenciesJson("[]");
        entity.setStatus(status);
        entity.setCalls(0);
        entity.setSuccessRate(0);
        entity.setSkillMetaJson(write(meta));
        entity.setUpdatedAt(LocalDateTime.now());
        componentRepository.save(entity);
        return 1;
    }

    private String write(SkillMeta meta) {
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (Exception e) {
            throw new IllegalStateException("官方技能元数据序列化失败：" + meta.alias(), e);
        }
    }
}
