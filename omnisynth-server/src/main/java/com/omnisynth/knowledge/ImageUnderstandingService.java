package com.omnisynth.knowledge;

import com.omnisynth.chat.MultimodalComposer;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.knowledge.parse.OcrFallback;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.List;

/**
 * 图片理解（T-KB-13）：生成图片描述与 OCR 文本。
 *
 * <p>路线选择：服务器无 GPU、可用内存有限，无法部署图片向量模型，
 * 因此不做图片向量，而是「图片 → 描述 + OCR → 文本向量」，与正文共享同一向量空间。</p>
 *
 * <p>降级顺序（任何一步失败都不阻断入库）：</p>
 * <ol>
 *   <li>视觉模型（{@code omnisynth.knowledge.vision-model}）生成描述；</li>
 *   <li>OCR 服务（可选）识别图中文字；</li>
 *   <li>都不可用时用「文档名 + 页码 + 文件名」作为描述，保证图片仍可被文字检索到。</li>
 * </ol>
 */
@Service
public class ImageUnderstandingService {

    private static final Logger log = LoggerFactory.getLogger(ImageUnderstandingService.class);

    /** 图片理解提示词：同时要求描述与 OCR，避免两次模型调用 */
    private static final String PROMPT = """
            请理解这张来自企业文档的图片，用中文输出两行：
            第一行以【描述】开头，用 50~120 字概括图片内容（如图表主题、截图界面、流程图含义）；
            第二行以【文字】开头，原样提取图片中出现的全部文字（没有文字则写「无」）。
            不要编造图中不存在的信息。""";

    private final ModelRouterService modelRouter;
    private final OcrFallback ocrFallback;
    private final OmniProperties properties;

    public ImageUnderstandingService(ModelRouterService modelRouter,
                                     OcrFallback ocrFallback,
                                     OmniProperties properties) {
        this.modelRouter = modelRouter;
        this.ocrFallback = ocrFallback;
        this.properties = properties;
    }

    /** 图片理解结果：描述与 OCR 文本均可能为空 */
    public record Understanding(String description, String ocrText, boolean visionUsed) {
    }

    /**
     * 理解一张图片。
     *
     * @param bytes    图片二进制
     * @param mimeType MIME 类型
     * @param fileName 图片文件名（降级描述使用）
     * @param docName  所属文档名（降级描述使用）
     * @param page     所在页码，0 表示未知
     */
    public Understanding understand(byte[] bytes, String mimeType, String fileName,
                                    String docName, int page) {
        // OCR 优先走独立服务：扫描件里文字量大，专用 OCR 比视觉模型更稳定
        String ocrText = null;
        try {
            ocrText = ocrFallback.recognize(bytes);
        } catch (Exception e) {
            log.debug("图片 OCR 失败：{}", e.getMessage());
        }

        String visionModel = properties.getKnowledge().getVisionModel();
        if (visionModel != null && !visionModel.isBlank() && bytes != null && bytes.length > 0) {
            try {
                String dataUrl = "data:" + mimeType + ";base64,"
                        + Base64.getEncoder().encodeToString(bytes);
                ModelDtos.ChatMessage message = new ModelDtos.ChatMessage("user",
                        PROMPT + "\n" + MultimodalComposer.IMAGE_MARKER + dataUrl);
                ModelDtos.ChatResult result = modelRouter.chatMessages(visionModel,
                        "你是企业文档图片理解助手，只输出客观描述与图片原文，不臆测。",
                        List.of(message), PROMPT, null, 0, 0.2);
                String content = result == null || result.content() == null ? "" : result.content().trim();
                if (!content.isBlank()) {
                    String description = section(content, "【描述】");
                    String text = section(content, "【文字】");
                    if (text != null && !text.isBlank() && !"无".equals(text.trim())) {
                        ocrText = ocrText == null || ocrText.isBlank() ? text.trim() : ocrText;
                    }
                    return new Understanding(description == null || description.isBlank()
                            ? content : description, ocrText, true);
                }
            } catch (Exception e) {
                // 视觉模型未配置 / 不可用 / 不支持图片输入：降级为文件名描述，不阻断入库
                log.info("图片视觉理解不可用，降级为文件名描述：file={} 原因={}", fileName, e.getMessage());
            }
        }
        return new Understanding(fallbackDescription(fileName, docName, page), ocrText, false);
    }

    /** 从模型输出里截取指定小节的正文；找不到标记时返回 null */
    private String section(String content, String marker) {
        int start = content.indexOf(marker);
        if (start < 0) {
            return null;
        }
        int begin = start + marker.length();
        int end = content.indexOf("【", begin);
        return (end < 0 ? content.substring(begin) : content.substring(begin, end)).trim();
    }

    /** 降级描述：至少包含文档名与页码，让「按文档找图」的场景仍可检索 */
    private String fallbackDescription(String fileName, String docName, int page) {
        StringBuilder sb = new StringBuilder("文档图片：").append(fileName == null ? "未命名" : fileName);
        if (docName != null && !docName.isBlank()) {
            sb.append("，来自《").append(docName).append("》");
        }
        if (page > 0) {
            sb.append("第 ").append(page).append(" 页");
        }
        return sb.toString();
    }
}
