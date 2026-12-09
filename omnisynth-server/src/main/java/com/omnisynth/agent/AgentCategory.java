package com.omnisynth.agent;

import java.util.List;

/**
 * 智能体业务分类口径：通用智能体 / 专业智能体。
 *
 * <p>分类依据是业务属性，而不是智能体形态（监测预警型、流程执行型等属于形态，与业务分类无关）：</p>
 * <ul>
 *     <li>通用智能体：合同管理、会议管理、财务管理、人力资源等企业职能类场景，以及知识问答、日常辅助等即点即用场景；</li>
 *     <li>专业智能体：面向细分行业领域的深度场景，如医疗、教育、制造、金融、政务、电商等，通常需要按量开通与系统集成。</li>
 * </ul>
 *
 * <p>创建时用户可显式选择；未选择、传入非法值或对话创建场景，统一按业务域 / 场景组 / 名称关键词推断，
 * 保证历史数据与新数据使用同一套口径。</p>
 */
public final class AgentCategory {

    /** 通用智能体：企业职能类与日常辅助类 */
    public static final String GENERAL = "通用智能体";
    /** 专业智能体：细分行业领域类 */
    public static final String PROFESSIONAL = "专业智能体";

    /** 细分行业领域关键词：命中即归为专业智能体（行业属性优先于通用职能词） */
    private static final List<String> INDUSTRY_KEYWORDS = List.of(
            "医疗", "医药", "医院", "教育", "学校", "制造", "工业", "零售", "电商", "跨境",
            "金融", "银行", "证券", "保险", "政务", "法律", "物流", "能源", "电力", "建筑",
            "农业", "餐饮", "文旅", "汽车", "房地产", "物业", "供应链", "半导体", "芯片");

    /** 企业职能与日常辅助关键词：命中即归为通用智能体 */
    private static final List<String> FUNCTION_KEYWORDS = List.of(
            "合同", "会议", "财务", "人力", "人事", "行政", "合规", "用印", "知识库", "问答",
            "文档", "客服", "工单", "周报", "月报", "培训", "总结", "通知", "催办", "项目留痕",
            "风控", "舆情", "数据分析", "办公", "考勤", "招聘", "报销");

    private AgentCategory() {
    }

    /** 归一化用户传入值；非法值返回 null，由调用方按推断结果兜底 */
    public static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        if (GENERAL.equals(text) || "通用".equals(text)) {
            return GENERAL;
        }
        // 兼容门户历史文案「专用智能体」，统一归入专业智能体口径
        if (PROFESSIONAL.equals(text) || "专用智能体".equals(text) || "专业".equals(text) || "专用".equals(text)) {
            return PROFESSIONAL;
        }
        return null;
    }

    /**
     * 按业务文本推断分类：细分行业领域归为专业智能体，职能类与日常辅助归为通用智能体。
     */
    public static String infer(String domain, String group, String name) {
        String text = (domain == null ? "" : domain) + " "
                + (group == null ? "" : group) + " " + (name == null ? "" : name);
        if (INDUSTRY_KEYWORDS.stream().anyMatch(text::contains)) {
            return PROFESSIONAL;
        }
        // 未命中行业关键词时默认按职能类处理：平台内绝大多数场景为企业通用职能
        if (FUNCTION_KEYWORDS.stream().anyMatch(text::contains)) {
            return GENERAL;
        }
        return GENERAL;
    }

    /** 显式选择优先；未选择或非法值时按业务文本推断 */
    public static String resolve(String value, String domain, String group, String name) {
        String normalized = normalize(value);
        return normalized != null ? normalized : infer(domain, group, name);
    }
}
