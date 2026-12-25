package com.omnisynth.knowledge.parse;

import com.omnisynth.knowledge.KnowledgeDtos;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 图片文档解析器（T-KB-13）。
 *
 * <p>纯图片没有文本层，解析结果正文为空，交由上层：</p>
 * <ol>
 *   <li>{@link DocumentParserRegistry} 先尝试 OCR 兜底；</li>
 *   <li>{@code ImageExtractor} 把整份文件当作一张图片落盘；</li>
 *   <li>异步入库时由视觉模型生成描述，与 OCR 文本一起构成图片切片正文。</li>
 * </ol>
 *
 * <p>因此本解析器只负责「承认这是可入库的图片」，不在这里抛错阻断流程。</p>
 */
@Component
public class ImageParser implements DocumentParser {

    @Override
    public String code() {
        return "image";
    }

    @Override
    public boolean supports(String fileType) {
        return ImageExtractor.isImageType(fileType);
    }

    @Override
    public KnowledgeDtos.ParsedContent parse(String fileName, String fileType, byte[] content) {
        return new KnowledgeDtos.ParsedContent("", 1, List.of(), List.of(),
                List.of("图片文件：正文将由图片描述与 OCR 文本构成"),
                stripSuffix(fileName));
    }

    private String stripSuffix(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }
}
