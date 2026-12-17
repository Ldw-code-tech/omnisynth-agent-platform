package com.omnisynth.document;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PPT（.pptx）导出：直接拼装最小可用的 OOXML 包（zip + XML），不引入 Apache POI。
 * 按 Markdown 标题拆分幻灯片：首个一级标题生成封面页，其余标题各自成页，
 * 段落 / 列表 / 表格行进入页面正文，内容过多自动拆分为「续页」。
 */
final class PptxExporter {

    private static final int MAX_LINES_PER_SLIDE = 10;
    private static final int MAX_SLIDES = 60;

    private PptxExporter() {
    }

    private record Slide(String title, List<String> lines) {
    }

    static byte[] export(String markdown, String docTitle) {
        List<Slide> slides = buildSlides(MarkdownBlocks.parse(markdown), docTitle);
        Map<String, String> parts = new LinkedHashMap<>();
        StringBuilder types = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
                <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
                <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
                <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
                <Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
                <Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>
                """);
        StringBuilder presRels = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
                """);
        StringBuilder presIds = new StringBuilder();
        for (int i = 0; i < slides.size(); i++) {
            int n = i + 1;
            types.append("<Override PartName=\"/ppt/slides/slide").append(n)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>\n");
            presRels.append("<Relationship Id=\"rId").append(n + 1)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide")
                    .append(n).append(".xml\"/>\n");
            presIds.append("<p:sldId id=\"").append(255 + n).append("\" r:id=\"rId").append(n + 1).append("\"/>");
            parts.put("ppt/slides/slide" + n + ".xml", slideXml(slides.get(i)));
            parts.put("ppt/slides/_rels/slide" + n + ".xml.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
                    </Relationships>
                    """);
        }
        types.append("</Types>\n");
        presRels.append("</Relationships>\n");
        parts.put("[Content_Types].xml", types.toString());
        parts.put("_rels/.rels", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
                <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
                <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>
                </Relationships>
                """);
        parts.put("ppt/presentation.xml", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" saveSubsetFonts="1">
                <p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst>
                <p:sldIdLst>%s</p:sldIdLst>
                <p:sldSz cx="12192000" cy="6858000" type="screen16x9"/>
                <p:notesSz cx="6858000" cy="9144000"/>
                </p:presentation>
                """.formatted(presIds));
        parts.put("ppt/_rels/presentation.xml.rels", presRels.toString());
        parts.put("ppt/slideMasters/slideMaster1.xml", MASTER_XML);
        parts.put("ppt/slideMasters/_rels/slideMaster1.xml.rels", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
                <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
                </Relationships>
                """);
        parts.put("ppt/slideLayouts/slideLayout1.xml", LAYOUT_XML);
        parts.put("ppt/slideLayouts/_rels/slideLayout1.xml.rels", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
                </Relationships>
                """);
        parts.put("ppt/theme/theme1.xml", THEME_XML);
        parts.put("docProps/core.xml", OoxmlSupport.coreXml(docTitle));
        parts.put("docProps/app.xml", OoxmlSupport.appXml());
        return OoxmlSupport.zip(parts);
    }

    private static List<Slide> buildSlides(List<MarkdownBlocks.Block> blocks, String docTitle) {
        String fallbackTitle = docTitle == null || docTitle.isBlank() ? "演示文稿" : docTitle.strip();
        List<Slide> slides = new ArrayList<>();
        String currentTitle = null;
        List<String> lines = new ArrayList<>();
        boolean coverDone = false;
        for (MarkdownBlocks.Block block : blocks) {
            if (block.kind() == MarkdownBlocks.Kind.HEADING && block.level() <= 2) {
                if (!coverDone) {
                    coverDone = true;
                    // 首个标题作为封面页标题，后续正文归入下一张幻灯片
                    slides.add(new Slide(block.text(), new ArrayList<>()));
                    currentTitle = null;
                    lines = new ArrayList<>();
                    continue;
                }
                if (currentTitle != null) {
                    slides.addAll(splitContent(currentTitle, lines));
                }
                currentTitle = block.text();
                lines = new ArrayList<>();
                continue;
            }
            if (currentTitle == null && coverDone && slides.size() == 1) {
                // 封面标题之后、下一个标题之前的内容：作为副标题放进封面
                String text = lineOf(block);
                if (!text.isBlank() && slides.get(0).lines().size() < 2) {
                    slides.get(0).lines().add(text);
                }
                continue;
            }
            if (currentTitle == null) {
                currentTitle = fallbackTitle;
            }
            if (block.kind() == MarkdownBlocks.Kind.TABLE) {
                for (List<String> row : block.rows()) {
                    lines.add(String.join("  |  ", row));
                }
            } else {
                String text = lineOf(block);
                if (!text.isBlank()) {
                    lines.add(text);
                }
            }
        }
        if (!coverDone && currentTitle == null && lines.isEmpty()) {
            slides.add(new Slide(fallbackTitle, List.of("（无正文内容）")));
        } else if (currentTitle != null) {
            slides.addAll(splitContent(currentTitle, lines));
        } else if (slides.isEmpty()) {
            slides.add(new Slide(fallbackTitle, lines.isEmpty() ? List.of("（无正文内容）") : lines));
        }
        if (slides.size() > MAX_SLIDES) {
            slides = new ArrayList<>(slides.subList(0, MAX_SLIDES));
        }
        return slides;
    }

    private static String lineOf(MarkdownBlocks.Block block) {
        return switch (block.kind()) {
            case BULLET -> "• " + block.text();
            case HEADING -> "■ " + block.text();
            default -> block.text();
        };
    }

    private static List<Slide> splitContent(String title, List<String> lines) {
        List<Slide> result = new ArrayList<>();
        if (lines.isEmpty()) {
            result.add(new Slide(title, List.of()));
            return result;
        }
        for (int i = 0; i < lines.size(); i += MAX_LINES_PER_SLIDE) {
            int end = Math.min(lines.size(), i + MAX_LINES_PER_SLIDE);
            String t = i == 0 ? title : title + "（续）";
            result.add(new Slide(t, new ArrayList<>(lines.subList(i, end))));
        }
        return result;
    }

    private static String slideXml(Slide slide) {
        int size = slide.lines().size() > 12 ? 1400 : (slide.lines().size() > 8 ? 1600 : 1800);
        StringBuilder body = new StringBuilder();
        if (slide.lines().isEmpty()) {
            body.append("<a:p><a:endParaRPr lang=\"zh-CN\" sz=\"").append(size).append("\"/></a:p>");
        } else {
            for (String line : slide.lines()) {
                body.append("<a:p><a:r><a:rPr lang=\"zh-CN\" sz=\"").append(size).append("\" dirty=\"0\"/><a:t>")
                        .append(MarkdownBlocks.escapeXml(line)).append("</a:t></a:r></a:p>");
            }
        }
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                <p:cSld><p:spTree>
                <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
                <p:sp><p:nvSpPr><p:cNvPr id="2" name="Title"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
                <p:spPr><a:xfrm><a:off x="609600" y="457200"/><a:ext cx="10972800" cy="914400"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>
                <p:txBody><a:bodyPr wrap="square"/><a:lstStyle/><a:p><a:r><a:rPr lang="zh-CN" sz="3000" b="1" dirty="0"/><a:t>%s</a:t></a:r></a:p></p:txBody>
                </p:sp>
                <p:sp><p:nvSpPr><p:cNvPr id="3" name="Content"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
                <p:spPr><a:xfrm><a:off x="609600" y="1600200"/><a:ext cx="10972800" cy="4572000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>
                <p:txBody><a:bodyPr wrap="square"/><a:lstStyle/>%s</p:txBody>
                </p:sp>
                </p:spTree></p:cSld>
                <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
                </p:sld>
                """.formatted(MarkdownBlocks.escapeXml(slide.title()), body);
    }

    private static final String MASTER_XML = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
            <p:cSld>
            <p:bg><p:bgRef idx="1001"><a:schemeClr val="bg1"/></p:bgRef></p:bg>
            <p:spTree>
            <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
            <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
            </p:spTree>
            </p:cSld>
            <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
            <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
            <p:txStyles>
            <p:titleStyle><a:lvl1pPr algn="l"><a:defRPr sz="4400" b="1"/></a:lvl1pPr></p:titleStyle>
            <p:bodyStyle><a:lvl1pPr><a:defRPr sz="2400"/></a:lvl1pPr></p:bodyStyle>
            <p:otherStyle><a:lvl1pPr><a:defRPr sz="1800"/></a:lvl1pPr></p:otherStyle>
            </p:txStyles>
            </p:sldMaster>
            """;

    private static final String LAYOUT_XML = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank" preserve="1">
            <p:cSld name="Blank"><p:spTree>
            <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
            <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
            </p:spTree></p:cSld>
            <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
            </p:sldLayout>
            """;

    private static final String THEME_XML = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Office Theme">
            <a:themeElements>
            <a:clrScheme name="Office">
            <a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1>
            <a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1>
            <a:dk2><a:srgbClr val="44546A"/></a:dk2>
            <a:lt2><a:srgbClr val="E7E6E6"/></a:lt2>
            <a:accent1><a:srgbClr val="4472C4"/></a:accent1>
            <a:accent2><a:srgbClr val="ED7D31"/></a:accent2>
            <a:accent3><a:srgbClr val="A5A5A5"/></a:accent3>
            <a:accent4><a:srgbClr val="FFC000"/></a:accent4>
            <a:accent5><a:srgbClr val="5B9BD5"/></a:accent5>
            <a:accent6><a:srgbClr val="70AD47"/></a:accent6>
            <a:hlink><a:srgbClr val="0563C1"/></a:hlink>
            <a:folHlink><a:srgbClr val="954F72"/></a:folHlink>
            </a:clrScheme>
            <a:fontScheme name="Office">
            <a:majorFont><a:latin typeface="Calibri Light"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont>
            <a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont>
            </a:fontScheme>
            <a:fmtScheme name="Office">
            <a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst>
            <a:lnStyleLst>
            <a:ln w="6350" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln>
            <a:ln w="12700" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln>
            <a:ln w="19050" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln>
            </a:lnStyleLst>
            <a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>
            <a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst>
            </a:fmtScheme>
            </a:themeElements>
            </a:theme>
            """;
}
