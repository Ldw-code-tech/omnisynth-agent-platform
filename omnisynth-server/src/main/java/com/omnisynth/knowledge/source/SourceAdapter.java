package com.omnisynth.knowledge.source;

import com.omnisynth.knowledge.KnowledgeDtos;

import java.util.List;
import java.util.Map;

/**
 * 第三方数据源适配器（T-M17-08）。
 *
 * <p>把「飞书文档 / 企业微信微盘 / 内网 Wiki / 对象存储」等外部知识来源
 * 统一抽象为两个动作：列条目、取内容。新增数据源只需实现本接口并注册为 Spring 组件，
 * 知识库模块无需改动。</p>
 */
public interface SourceAdapter {

    /** 适配器编码，唯一，用于前端下拉与入库请求 */
    String code();

    /** 展示名称 */
    String name();

    /** 能力说明：数据源类型、鉴权方式、适用场景 */
    String description();

    /** 参数表单定义：前端据此渲染输入项 */
    List<KnowledgeDtos.SourceParam> params();

    /** 是否可用：未配置凭证时返回 false，前端置灰并提示联系管理员 */
    boolean available();

    /**
     * 列出数据源条目。
     *
     * @param params 前端提交的参数（与 {@link #params()} 的 key 对应）
     */
    List<KnowledgeDtos.SourceItem> list(Map<String, String> params);

    /**
     * 取条目正文。
     *
     * @param itemId 条目 ID（{@link KnowledgeDtos.SourceItem#id()}）
     * @param params 同 {@link #list(Map)}
     * @return 解析结果，正文可直接进入切分管线
     */
    KnowledgeDtos.ParsedContent fetch(String itemId, Map<String, String> params);

    /** 对外描述视图 */
    default KnowledgeDtos.SourceView view() {
        return new KnowledgeDtos.SourceView(code(), name(), description(), params(), available());
    }
}
