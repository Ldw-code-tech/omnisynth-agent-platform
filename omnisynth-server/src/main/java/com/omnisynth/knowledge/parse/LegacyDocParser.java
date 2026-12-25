package com.omnisynth.knowledge.parse;

import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 旧版 Word 文档解析器（.doc，Word 97-2003 二进制格式）。
 *
 * <p>不引入 Apache POI，按微软公开的复合文档（OLE2）与 Word 二进制格式规范直接读取：</p>
 * <ol>
 *   <li>解析 OLE2 复合文件，取出 {@code WordDocument} 流与 {@code 0Table}/{@code 1Table} 表流；</li>
 *   <li>读取 FIB 文件信息块拿到正文片段表（CLX / PlcPcd）的偏移；</li>
 *   <li>按片段表把正文拼出（压缩片段为单字节 CP1252，非压缩片段为 UTF-16LE），
 *       控制符还原为换行 / 制表符（{@code \\r} 段落、{@code \\x07} 单元格、{@code \\x07\\x07} 行结束）；</li>
 *   <li>连续含制表符的行归并为表格文本块，供 table 切分策略使用。</li>
 * </ol>
 *
 * <p>现实中大量「.doc」其实是别的格式改的后缀，这里按文件头识别并兜底：
 * RTF（{@code {\\rtf}}）、OOXML（PK 压缩包，实为 .docx）、HTML（OA 系统导出），
 * 都无法识别时再按纯文本尝试，确实损坏或加密则给出可读原因。</p>
 */
@Component
public class LegacyDocParser implements DocumentParser {

    /** OLE2 复合文档文件头前 8 字节 */
    private static final byte[] OLE2_MAGIC = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
    /** Word 97-2003 与 Word 6.0（含 95）的 FIB 魔数 */
    private static final int W_IDENT_97 = 0xA5EC;
    private static final int W_IDENT_95 = 0xA5DC;
    /** FAT 链结束标记（0xFFFFFFFA 起为链尾 / 空闲 / 特殊扇区，Java int 下为负数） */
    private static final int END_OF_CHAIN = 0xFFFFFFFA;
    /** 合法扇区号上限：0xFFFFFFFA 起的标记值在 int 里是负数，用正数上限做范围判断 */
    private static final int SECTOR_LIMIT = 0x7FFFFFF0;
    private static final Charset CP1252 = Charset.forName("windows-1252");
    private static final Charset GBK = Charset.forName("GBK");

    @Override
    public String code() {
        return "doc";
    }

    @Override
    public boolean supports(String fileType) {
        return "doc".equals(fileType);
    }

    @Override
    public KnowledgeDtos.ParsedContent parse(String fileName, String fileType, byte[] content) {
        if (content == null || content.length == 0) {
            throw BizException.badRequest("文档内容不能为空");
        }
        if (startsWith(content, OLE2_MAGIC)) {
            return parseOleDoc(fileName, content);
        }
        if (isRtf(content)) {
            String text = cleanWordText(stripRtf(new String(content, StandardCharsets.ISO_8859_1)));
            return build(fileName, text, List.of("该文件扩展名为 .doc，实际为 RTF 格式，已按 RTF 解析"));
        }
        if (content.length >= 4 && content[0] == 'P' && content[1] == 'K'
                && content[2] == 0x03 && content[3] == 0x04) {
            String text = extractDisguisedDocx(content);
            return build(fileName, text, List.of("该文件扩展名为 .doc，实际为 DOCX 格式，已按 DOCX 解析"));
        }
        String decoded = decodeText(head(content));
        if (looksLikeHtml(decoded)) {
            return build(fileName, cleanWordText(stripHtml(decoded)), List.of());
        }
        String text = cleanWordText(decoded);
        if (text.isBlank() || looksBinary(text)) {
            throw new BizException(422, "无法识别的 .doc 文件（可能已损坏或加密），"
                    + "请用 Word / WPS 另存为 .docx 后重新上传");
        }
        return build(fileName, text, List.of("该文件扩展名为 .doc，实际为纯文本内容，已按文本解析"));
    }

    /* ============================================================
     * OLE2 复合文档读取
     * ============================================================ */

    private KnowledgeDtos.ParsedContent parseOleDoc(String fileName, byte[] content) {
        Map<String, byte[]> streams = readOleStreams(content);
        byte[] word = streams.get("WordDocument");
        if (word == null || word.length < 0x1AA) {
            throw new BizException(422, "DOC 缺少 WordDocument 流，文件可能已损坏");
        }
        int ident = u16(word, 0);
        if (ident != W_IDENT_97 && ident != W_IDENT_95) {
            throw new BizException(422, "DOC 文件头异常，无法识别该文档");
        }
        int flags = u16(word, 0x0A);
        if ((flags & 0x0100) != 0) {
            throw new BizException(422, "文档已加密，无法解析，请去除密码后重新上传");
        }
        int nFib = u16(word, 2);
        List<String> warnings = new ArrayList<>();
        String raw;
        if (nFib >= 0x0065) {
            boolean use1Table = (flags & 0x0200) != 0;
            byte[] table = streams.get(use1Table ? "1Table" : "0Table");
            if (table == null) {
                throw new BizException(422, "DOC 缺少表流（0Table/1Table），文件可能已损坏");
            }
            raw = readWord97Text(word, table);
        } else {
            // Word 6.0 / 95：正文紧跟在 fcMin..fcMac 之间，按单字节读取
            int fcMin = u32(word, 0x18);
            int fcMac = u32(word, 0x1C);
            if (fcMin < 0 || fcMac <= fcMin || fcMac > word.length) {
                throw new BizException(422, "DOC 正文范围异常，文件可能已损坏");
            }
            raw = new String(word, fcMin, fcMac - fcMin, CP1252);
        }
        return build(fileName, cleanWordText(raw), warnings);
    }

    /** 读取 Word 97 及以上版本的正文：FIB → CLX → PlcPcd 片段表 → 逐片段解码 */
    private String readWord97Text(byte[] word, byte[] table) {
        int ccpText = u32(word, 0x4C);
        int fcClx = u32(word, 0x1A2);
        int lcbClx = u32(word, 0x1A6);
        if (fcClx < 0 || lcbClx <= 0 || fcClx + lcbClx > table.length) {
            throw new BizException(422, "DOC 段落索引异常，文件可能已损坏");
        }
        int pos = fcClx;
        int end = fcClx + lcbClx;
        // 跳过可选的分段属性块（Prc：0x01 + 2 字节长度 + 内容），定位文本片段表（Pcdt：0x02）
        while (pos + 3 <= end && (table[pos] & 0xFF) == 0x01) {
            pos += 3 + u16(table, pos + 1);
        }
        if (pos + 5 > end || (table[pos] & 0xFF) != 0x02) {
            throw new BizException(422, "DOC 未找到文本片段表，文件可能已损坏");
        }
        int lcb = u32(table, pos + 1);
        int plc = pos + 5;
        if (lcb < 16 || plc + lcb > table.length) {
            throw new BizException(422, "DOC 文本片段表不完整，文件可能已损坏");
        }
        int pieces = (lcb - 4) / 12;
        int pcdBase = plc + (pieces + 1) * 4;
        StringBuilder raw = new StringBuilder();
        int charsLeft = ccpText > 0 ? ccpText : Integer.MAX_VALUE;
        for (int i = 0; i < pieces && charsLeft > 0; i++) {
            int cpStart = u32(table, plc + i * 4);
            int cpEnd = u32(table, plc + (i + 1) * 4);
            int count = Math.min(cpEnd - cpStart, charsLeft);
            if (count <= 0) {
                continue;
            }
            int fc = u32(table, pcdBase + i * 8 + 2);
            boolean compressed = (fc & 0x40000000) != 0;
            int offset = compressed ? (fc & 0x3FFFFFFF) / 2 : (fc & 0x3FFFFFFF);
            int byteLen = compressed ? count : count * 2;
            if (offset < 0 || offset >= word.length) {
                continue;
            }
            byteLen = Math.min(byteLen, word.length - offset);
            if (compressed) {
                raw.append(new String(word, offset, byteLen, CP1252));
            } else {
                raw.append(new String(word, offset, byteLen - (byteLen % 2), StandardCharsets.UTF_16LE));
            }
            charsLeft -= count;
        }
        return raw.toString();
    }

    /** 读取 OLE2 复合文档内的全部命名流（足够覆盖 .doc 的 WordDocument / 0Table / 1Table） */
    private Map<String, byte[]> readOleStreams(byte[] content) {
        if (content.length < 512) {
            throw new BizException(422, "DOC 文件结构不完整，文件可能已损坏");
        }
        int sectorSize = 1 << u16(content, 0x1E);
        int miniSize = 1 << u16(content, 0x20);
        int numFat = u32(content, 0x2C);
        int dirStart = u32(content, 0x30);
        int miniCutoff = u32(content, 0x38);
        int miniFatStart = u32(content, 0x3C);
        int difatStart = u32(content, 0x44);
        if ((sectorSize != 512 && sectorSize != 4096) || miniSize <= 0 || miniSize > sectorSize) {
            throw new BizException(422, "DOC 复合文档头异常，无法解析");
        }
        // 1. FAT 扇区号：头部 109 个 DIFAT 项 + DIFAT 扇区链
        List<Integer> fatSectors = new ArrayList<>();
        for (int i = 0; i < 109 && fatSectors.size() < numFat; i++) {
            int sec = u32(content, 0x4C + i * 4);
            if (sec < 0 || sec >= SECTOR_LIMIT) {
                break;
            }
            fatSectors.add(sec);
        }
        int next = difatStart;
        int guard = 0;
        while (next >= 0 && next < SECTOR_LIMIT && fatSectors.size() < numFat && guard++ < 1024) {
            int off = sectorOffset(next, sectorSize);
            if (off < 0 || off + sectorSize > content.length) {
                break;
            }
            int perSector = sectorSize / 4 - 1;
            for (int i = 0; i < perSector && fatSectors.size() < numFat; i++) {
                int sec = u32(content, off + i * 4);
                if (sec < 0 || sec >= SECTOR_LIMIT) {
                    break;
                }
                fatSectors.add(sec);
            }
            next = u32(content, off + sectorSize - 4);
        }
        // 2. 展开 FAT 表
        int perSector = sectorSize / 4;
        int[] fat = new int[fatSectors.size() * perSector];
        int cursor = 0;
        for (int sec : fatSectors) {
            int off = sectorOffset(sec, sectorSize);
            for (int i = 0; i < perSector; i++) {
                if (off >= 0 && off + i * 4 + 4 <= content.length) {
                    fat[cursor] = u32(content, off + i * 4);
                }
                cursor++;
            }
        }
        // 3. 目录项
        byte[] dir = readChain(content, fat, dirStart, sectorSize);
        List<OleEntry> entries = new ArrayList<>();
        int rootStart = -1;
        for (int i = 0; i + 128 <= dir.length; i += 128) {
            int type = dir[i + 66] & 0xFF;
            if (type == 0) {
                continue;
            }
            int nameLen = u16(dir, i + 64);
            int nameBytes = Math.max(0, Math.min(64, nameLen - 2));
            String name = new String(dir, i, nameBytes, StandardCharsets.UTF_16LE);
            int start = u32(dir, i + 116);
            int size = u32(dir, i + 120);
            if (type == 5) {
                rootStart = start;
            } else if (type == 2) {
                entries.add(new OleEntry(name, start, size));
            }
        }
        if (rootStart < 0) {
            throw new BizException(422, "DOC 复合文档目录异常，文件可能已损坏");
        }
        // 4. 迷你流（小于 miniCutoff 的流分组存放）与迷你 FAT
        byte[] miniStream = readChain(content, fat, rootStart, sectorSize);
        byte[] miniFatBytes = miniFatStart >= 0 && miniFatStart < SECTOR_LIMIT
                ? readChain(content, fat, miniFatStart, sectorSize) : new byte[0];
        int[] miniFat = new int[miniFatBytes.length / 4];
        for (int i = 0; i < miniFat.length; i++) {
            miniFat[i] = u32(miniFatBytes, i * 4);
        }
        Map<String, byte[]> streams = new LinkedHashMap<>();
        for (OleEntry entry : entries) {
            byte[] data;
            if (entry.size <= 0) {
                data = new byte[0];
            } else if (entry.size < miniCutoff) {
                data = readMiniChain(miniStream, miniFat, entry.start, miniSize, entry.size);
            } else {
                byte[] full = readChain(content, fat, entry.start, sectorSize);
                data = full.length > entry.size ? java.util.Arrays.copyOf(full, entry.size) : full;
            }
            streams.put(entry.name, data);
        }
        return streams;
    }

    private static final class OleEntry {
        final String name;
        final int start;
        final int size;

        OleEntry(String name, int start, int size) {
            this.name = name;
            this.start = start;
            this.size = size;
        }
    }

    private int sectorOffset(int sector, int sectorSize) {
        long offset = ((long) sector + 1) * sectorSize;
        return offset > Integer.MAX_VALUE ? -1 : (int) offset;
    }

    /** 沿着 FAT 链读取一个普通流 */
    private byte[] readChain(byte[] content, int[] fat, int start, int sectorSize) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int cur = start;
        int steps = 0;
        while (cur >= 0 && cur < SECTOR_LIMIT && steps++ <= fat.length) {
            int off = sectorOffset(cur, sectorSize);
            if (off < 0 || off >= content.length) {
                break;
            }
            int len = Math.min(sectorSize, content.length - off);
            out.write(content, off, len);
            cur = cur < fat.length ? fat[cur] : END_OF_CHAIN;
        }
        return out.toByteArray();
    }

    /** 沿着迷你 FAT 链从迷你流里读取小流 */
    private byte[] readMiniChain(byte[] miniStream, int[] miniFat, int start, int miniSize, int size) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int cur = start;
        int steps = 0;
        while (cur >= 0 && cur < SECTOR_LIMIT && steps++ <= miniFat.length) {
            int off = cur * miniSize;
            if (off < 0 || off >= miniStream.length) {
                break;
            }
            out.write(miniStream, off, Math.min(miniSize, miniStream.length - off));
            cur = cur < miniFat.length ? miniFat[cur] : END_OF_CHAIN;
        }
        byte[] full = out.toByteArray();
        return full.length > size ? java.util.Arrays.copyOf(full, size) : full;
    }

    /* ============================================================
     * Word 二进制控制符 → 可读正文
     * ============================================================ */

    /**
     * 控制符还原：去掉域指令（0x13..0x14 之间），段落符与软换行转换行，
     * 单元格结束符 0x07 转制表符，连续两个 0x07（行结束）转换行。
     */
    private String cleanWordText(String raw) {
        StringBuilder out = new StringBuilder(raw.length());
        boolean inFieldInstr = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u0013') {
                inFieldInstr = true;
                continue;
            }
            if (c == '\u0014') {
                inFieldInstr = false;
                continue;
            }
            if (c == '\u0015' || inFieldInstr) {
                continue;
            }
            switch (c) {
                case '\u0007' -> out.append('\u0007');
                case '\r', '\u000B', '\u000C' -> out.append('\n');
                case '\t' -> out.append('\t');
                case '\u001E' -> out.append('-');
                case '\u001F', '\u0000', '\u0001', '\u0002', '\u0003', '\u0004', '\u0005',
                     '\u0006', '\u0008', '\u000E', '\u000F' -> {
                    // 图片 / 脚注等占位控制符，直接丢弃
                }
                default -> {
                    if (c >= 0x20 || c == '\n') {
                        out.append(c);
                    }
                }
            }
        }
        String text = out.toString()
                .replace("\u0007\u0007", "\n")
                .replace('\u0007', '\t')
                .replace('\u00A0', ' ');
        return text.replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    /** 连续含制表符的行组合成表格文本块 */
    private List<String> extractTables(String text) {
        List<String> tables = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : text.split("\n")) {
            if (line.indexOf('\t') >= 0) {
                current.append(line.trim()).append('\n');
            } else if (current.length() > 0) {
                if (tables.size() < 20) {
                    tables.add(current.toString().trim());
                }
                current.setLength(0);
            }
        }
        if (current.length() > 0 && tables.size() < 20) {
            tables.add(current.toString().trim());
        }
        return tables;
    }

    private KnowledgeDtos.ParsedContent build(String fileName, String text, List<String> warnings) {
        List<String> all = new ArrayList<>(warnings);
        if (text == null || text.isBlank()) {
            text = "";
            all.add("DOC 未解析出文本，文档可能只包含图片或受保护内容");
        }
        int pages = Math.max(1, (text.length() + 2499) / 2500);
        return new KnowledgeDtos.ParsedContent(text, pages, LinePageSpans.of(text, pages),
                extractTables(text), all, stripSuffix(fileName));
    }

    /* ============================================================
     * 伪装格式兜底：RTF / 改名 DOCX / HTML / 纯文本
     * ============================================================ */

    private boolean isRtf(byte[] content) {
        String head = new String(head(content), StandardCharsets.ISO_8859_1).trim();
        return head.startsWith("{\\rtf");
    }

    private boolean looksLikeHtml(String text) {
        String head = text.stripLeading().toLowerCase();
        return head.startsWith("<!doctype html") || head.startsWith("<html")
                || (head.startsWith("<") && head.contains("<body"));
    }

    private boolean looksBinary(String text) {
        int sample = Math.min(text.length(), 512);
        int controls = 0;
        for (int i = 0; i < sample; i++) {
            char c = text.charAt(i);
            if (c == '\uFFFD' || (c < 0x09 && c != 0)) {
                controls++;
            }
        }
        return sample > 0 && controls * 10 > sample;
    }

    private String decodeText(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        return text;
    }

    /** RTF 去标记：处理分组跳过、控制字、\\uN 与 \\'hh 转义 */
    private String stripRtf(String rtf) {
        StringBuilder out = new StringBuilder();
        Deque<Boolean> skipStack = new ArrayDeque<>();
        ByteArrayOutputStream hexBuf = new ByteArrayOutputStream();
        boolean skip = false;
        int i = 0;
        int len = rtf.length();
        while (i < len) {
            char c = rtf.charAt(i);
            if (c == '{') {
                flushHex(hexBuf, out);
                skipStack.push(skip);
                // {\* 开头的组为可选目的地，整组跳过
                if (i + 1 < len && rtf.charAt(i + 1) == '\\' && i + 2 < len && rtf.charAt(i + 2) == '*') {
                    skip = true;
                    i += 3;
                    continue;
                }
                i++;
            } else if (c == '}') {
                flushHex(hexBuf, out);
                skip = skipStack.isEmpty() ? false : skipStack.pop();
                i++;
            } else if (c == '\\') {
                if (i + 1 >= len) {
                    break;
                }
                char next = rtf.charAt(i + 1);
                if (Character.isLetter(next)) {
                    int start = i + 1;
                    int j = start;
                    while (j < len && Character.isLetter(rtf.charAt(j))) {
                        j++;
                    }
                    String word = rtf.substring(start, j);
                    int numStart = j;
                    if (j < len && (rtf.charAt(j) == '-' || Character.isDigit(rtf.charAt(j)))) {
                        j++;
                        while (j < len && Character.isDigit(rtf.charAt(j))) {
                            j++;
                        }
                    }
                    int param = numStart == j ? 0 : parseIntSafe(rtf.substring(numStart, j));
                    if (j < len && rtf.charAt(j) == ' ') {
                        j++;
                    }
                    i = j;
                    if (RTF_SKIP_DEST.contains(word)) {
                        skip = true;
                    } else if (!skip) {
                        flushHex(hexBuf, out);
                        switch (word) {
                            case "par", "line", "row", "sect", "page" -> out.append('\n');
                            case "tab", "cell" -> out.append('\t');
                            case "emdash" -> out.append('—');
                            case "endash" -> out.append('–');
                            case "bullet" -> out.append('·');
                            case "ldblquote", "rdblquote" -> out.append('"');
                            case "lquote", "rquote" -> out.append('\'');
                            case "u" -> {
                                int code = param < 0 ? param + 65536 : param;
                                out.append((char) code);
                                // 跳过 Unicode 控制字后面的 ANSI 兜底字符（? 或十六进制转义）
                                if (i < len && rtf.charAt(i) == '?') {
                                    i++;
                                } else if (i + 3 < len && rtf.charAt(i) == '\\' && rtf.charAt(i + 1) == '\'') {
                                    i += 4;
                                }
                            }
                            default -> {
                                // 其余格式控制字忽略
                            }
                        }
                    }
                } else if (next == '\'') {
                    if (!skip && i + 3 < len) {
                        int value = parseHex(rtf.substring(i + 2, i + 4));
                        if (value >= 0) {
                            hexBuf.write(value);
                        }
                    }
                    i += 4;
                } else {
                    if (!skip) {
                        flushHex(hexBuf, out);
                        switch (next) {
                            case '\\', '{', '}' -> out.append(next);
                            case '~' -> out.append(' ');
                            case '_' -> out.append('-');
                            default -> {
                                // 其他转义忽略
                            }
                        }
                    }
                    i += 2;
                }
            } else {
                if (c != '\r' && c != '\n') {
                    if (!skip) {
                        flushHex(hexBuf, out);
                        out.append(c);
                    }
                }
                i++;
            }
        }
        flushHex(hexBuf, out);
        return out.toString();
    }

    /** RTF 常见非正文目的地：字体表、样式表、图片、页眉页脚等 */
    private static final Set<String> RTF_SKIP_DEST = Set.of(
            "fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "header", "headerl",
            "headerr", "headerf", "footer", "footerl", "footerr", "footerf", "footnote",
            "listtable", "listoverridetable", "revtbl", "rsidtbl", "generator", "themedata",
            "colorschememapping", "latentstyles", "datastore", "xmlnstbl", "fldinst", "fldpriv",
            "filetbl", "pn", "pntext", "nonshppict", "shprslt", "bkmkstart", "atnid", "atnauthor");

    /** 把累积的 \'hh 字节解成文本：含高位字节时按 GBK（中文文档常见），否则按 CP1252 */
    private void flushHex(ByteArrayOutputStream hexBuf, StringBuilder out) {
        if (hexBuf.size() == 0) {
            return;
        }
        byte[] bytes = hexBuf.toByteArray();
        hexBuf.reset();
        boolean high = false;
        for (byte b : bytes) {
            if ((b & 0xFF) >= 0x80) {
                high = true;
                break;
            }
        }
        out.append(new String(bytes, high ? GBK : CP1252));
    }

    /** 改名的 DOCX：解压 word/document.xml 段落转行、单元格转制表符 */
    private String extractDisguisedDocx(byte[] content) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!"word/document.xml".equals(entry.getName())) {
                    continue;
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                zip.transferTo(buffer);
                String xml = buffer.toString(StandardCharsets.UTF_8);
                xml = xml.replaceAll("</w:p>", "\n")
                        .replaceAll("</w:tc>", "\t")
                        .replaceAll("</w:tr>", "\n")
                        .replaceAll("<w:tab[^>]*/>", "\t")
                        .replaceAll("<w:br[^>]*/>", "\n")
                        .replaceAll("<[^>]+>", "")
                        .replace("&lt;", "<").replace("&gt;", ">")
                        .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
                return xml.replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").trim();
            }
        } catch (Exception e) {
            throw new BizException(422, "解析 .doc（实为 DOCX）失败：" + e.getMessage());
        }
        throw new BizException(422, "文件内容损坏：未找到 word/document.xml");
    }

    /** 改名的 HTML（OA 系统导出的 .doc 常见）：去标签、块级标签转换行、还原常见实体 */
    private String stripHtml(String html) {
        String body = html.replaceAll("(?is)<(script|style|head|xml)[^>]*>.*?</\\1>", " ");
        body = body.replaceAll("(?i)<br\\s*/?>|</p>|</div>|</tr>|</h[1-6]>", "\n")
                .replaceAll("(?i)</t[dh]>", "\t")
                .replaceAll("<[^>]+>", "");
        return body.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    /* ============================================================
     * 字节工具
     * ============================================================ */

    private static boolean startsWith(byte[] content, byte[] magic) {
        if (content.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (content[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private static byte[] head(byte[] content) {
        return content.length <= 64 ? content : java.util.Arrays.copyOf(content, 64);
    }

    private static int u16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int u32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    private static int parseIntSafe(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int parseHex(String value) {
        try {
            return Integer.parseInt(value.trim(), 16);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private String stripSuffix(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }
}
