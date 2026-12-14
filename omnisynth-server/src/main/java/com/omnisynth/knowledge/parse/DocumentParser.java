package com.omnisynth.knowledge.parse;

import com.omnisynth.knowledge.KnowledgeDtos;

/**
 * 文档解析器（T-M17-03）。
 *
 * <p>把「二进制 / 网页 / 数据源」统一转换为可切分的纯文本 + 页码区间：
 * 解析器只负责取文本，不关心切分策略与向量化，便于按格式独立演进。</p>
 *
 * <p>实现按 Spring 组件注册，命名统一以 {@code Parser} 结尾；
 * 调度由 {@link DocumentParserRegistry} 根据文件类型选择。</p>
 */
public interface DocumentParser {

    /** 解析器标识，例如 pdf / docx / xlsx / pptx / html / text */
    String code();

    /** 是否支持该类型（已小写、无点，例如 pdf） */
    boolean supports(String fileType);

    /**
     * 解析正文。
     *
     * @param fileName 原始文件名（部分格式需要从文件名判断）
     * @param fileType 归一化后的类型（pdf / docx / xlsx / pptx / html / txt）
     * @param content  原始字节
     * @return 解析结果：正文、页数、页码区间、表格、告警与标题
     */
    KnowledgeDtos.ParsedContent parse(String fileName, String fileType, byte[] content);
}
