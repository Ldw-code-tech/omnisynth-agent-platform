package com.omnisynth.knowledge.parse;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 文档抽图（T-KB-13）。
 *
 * <p>支持四类来源：</p>
 * <ol>
 *   <li>PDF：PDFBox 遍历页面 XObject，位图统一转 PNG（兼容 DCT / Flate 等编码）；</li>
 *   <li>DOCX：OOXML zip 内的 {@code word/media/*}；</li>
 *   <li>PPTX：{@code ppt/media/*}；</li>
 *   <li>直接上传图片：整份文件即一张图片。</li>
 * </ol>
 *
 * <p>过滤口径：小于 80px 的图标、小于 2KB 的装饰图直接丢弃；
 * 单文档最多 {@value #MAX_IMAGES} 张，避免大图册撑爆切片与存储。</p>
 */
@Component
public class ImageExtractor {

    private static final Logger log = LoggerFactory.getLogger(ImageExtractor.class);

    /** 单文档最多抽取图片数 */
    private static final int MAX_IMAGES = 12;
    /** 过小的图片直接过滤（图标、分割线） */
    private static final int MIN_EDGE = 80;
    private static final int MIN_BYTES = 2048;

    /** 抽出的图片：二进制、扩展名、建议文件名与所在页码 */
    public record ExtractedImage(byte[] bytes, String ext, String name, int page) {
    }

    /** 直接上传即可入库的图片类型 */
    public static boolean isImageType(String fileType) {
        return switch (fileType == null ? "" : fileType.toLowerCase(Locale.ROOT)) {
            case "png", "jpg", "jpeg", "gif", "bmp", "webp" -> true;
            default -> false;
        };
    }

    /**
     * 按文件类型抽图。
     *
     * @return 抽出的图片列表；不支持的类型或抽图失败返回空列表（不阻断入库）
     */
    public List<ExtractedImage> extract(String fileName, String fileType, byte[] content) {
        if (content == null || content.length == 0) {
            return List.of();
        }
        String type = fileType == null ? "" : fileType.toLowerCase(Locale.ROOT);
        try {
            if (isImageType(type)) {
                return direct(fileName, type, content);
            }
            if ("pdf".equals(type)) {
                return fromPdf(content);
            }
            if ("docx".equals(type)) {
                return fromOffice(content, "word/media/");
            }
            if ("pptx".equals(type)) {
                return fromOffice(content, "ppt/media/");
            }
        } catch (Exception e) {
            log.warn("抽取文档图片失败（不影响文本入库）：file={} err={}", fileName, e.getMessage());
        }
        return List.of();
    }

    /* ============================================================
     * 直接上传图片
     * ============================================================ */

    private List<ExtractedImage> direct(String fileName, String type, byte[] content) {
        if (content.length < MIN_BYTES) {
            return List.of();
        }
        String ext = "jpeg".equals(type) ? "jpg" : type;
        return List.of(new ExtractedImage(content, ext, fileName, 1));
    }

    /* ============================================================
     * PDF：PDFBox 遍历页面图片对象
     * ============================================================ */

    private List<ExtractedImage> fromPdf(byte[] content) throws Exception {
        List<ExtractedImage> images = new ArrayList<>();
        try (PDDocument doc = PDDocument.load(content)) {
            int pages = doc.getNumberOfPages();
            for (int index = 0; index < pages && images.size() < MAX_IMAGES; index++) {
                PDResources resources = doc.getPage(index).getResources();
                if (resources == null) {
                    continue;
                }
                for (COSName name : resources.getXObjectNames()) {
                    if (images.size() >= MAX_IMAGES) {
                        break;
                    }
                    PDXObject xObject = resources.getXObject(name);
                    if (!(xObject instanceof PDImageXObject image)) {
                        continue;
                    }
                    ExtractedImage extracted = toPng(image, index + 1);
                    if (extracted != null) {
                        images.add(extracted);
                    }
                }
            }
        }
        return images;
    }

    /** 位图统一转 PNG：PDF 内嵌 JPEG / JBIG2 等编码由 PDFBox 解码，前端无需额外解码器 */
    private ExtractedImage toPng(PDImageXObject image, int page) {
        try {
            BufferedImage buffered = image.getImage();
            if (buffered == null
                    || buffered.getWidth() < MIN_EDGE || buffered.getHeight() < MIN_EDGE) {
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(buffered, "png", out);
            byte[] bytes = out.toByteArray();
            if (bytes.length < MIN_BYTES) {
                return null;
            }
            String name = "page-" + page + "-" + buffered.getWidth() + "x" + buffered.getHeight() + ".png";
            return new ExtractedImage(bytes, "png", name, page);
        } catch (Exception e) {
            log.debug("PDF 图片解码失败，跳过：page={} err={}", page, e.getMessage());
            return null;
        }
    }

    /* ============================================================
     * OOXML：zip media 目录
     * ============================================================ */

    private List<ExtractedImage> fromOffice(byte[] content, String prefix) throws Exception {
        List<ExtractedImage> images = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null && images.size() < MAX_IMAGES) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (!name.startsWith(prefix) || !isImageType(extOf(name))) {
                    continue;
                }
                byte[] bytes = zip.readAllBytes();
                if (bytes.length < MIN_BYTES) {
                    continue;
                }
                String ext = extOf(name);
                images.add(new ExtractedImage(bytes, "jpeg".equals(ext) ? "jpg" : ext,
                        fileNameOf(entry.getName()), 1));
            }
        }
        return images;
    }

    private static String extOf(String path) {
        int dot = path.lastIndexOf('.');
        return dot < 0 ? "" : path.substring(dot + 1);
    }

    private static String fileNameOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }
}
