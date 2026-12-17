package com.omnisynth.planner.tools;

import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 内置工具：图表生成（T-M2-05）。
 *
 * <p>产出 SVG 文件落到任务工作空间，节点产物清单记路径，
 * 前端可直接内联渲染（SVG 是文本，无需额外二进制处理）。
 * 支持 bar / line / pie 三种常见类型，够覆盖「数据分析类任务」的交付需求。</p>
 *
 * <h3>为什么自己画 SVG 而不引入图表库</h3>
 * <p>工具运行在服务端、产物要落文件、还要能被前端直接展示。
 * 手写 SVG 只依赖 JDK，无第三方图形库与字体依赖，产物体积极小且可版本化，
 * 也避免引入渲染沙箱带来的额外攻击面。</p>
 */
@Component
public class ChartGenTool implements BuiltinTool {

    /** 画布尺寸 */
    private static final int WIDTH = 720;
    private static final int HEIGHT = 420;
    private static final int PAD_LEFT = 70;
    private static final int PAD_RIGHT = 30;
    private static final int PAD_TOP = 60;
    private static final int PAD_BOTTOM = 70;
    /** 配色板：按数据项循环取色 */
    private static final String[] COLORS = {
            "#165DFF", "#00B42A", "#FF7D00", "#F53F3F", "#722ED1", "#14C9C9", "#F7BA1E", "#86909C"};

    private final WorkspaceService workspaceService;

    public ChartGenTool(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override
    public String name() {
        return "chart_gen";
    }

    @Override
    public String label() {
        return "生成图表";
    }

    @Override
    public ToolResult invoke(ToolContext ctx, Map<String, Object> args) throws ToolException {
        String title = FileTools.str(args, "title");
        String chartType = FileTools.str(args, "chartType");
        if (chartType.isBlank()) {
            chartType = "bar";
        }
        List<Point> points = parseData(args == null ? null : args.get("data"));
        if (points.isEmpty()) {
            throw ToolException.fatal("chart_gen 缺少有效数据：data 需为 [{label, value}] 数组或 {键: 数值}");
        }
        if (ctx.workspaceId() == null || ctx.workspaceId().isBlank()) {
            throw ToolException.fatal("任务未绑定工作空间，无法保存图表");
        }
        String svg = switch (chartType.toLowerCase()) {
            case "line" -> renderLine(title, points);
            case "pie" -> renderPie(title, points);
            default -> renderBar(title, points);
        };
        String fileName = safeName(ctx.stepId(), "chart", ".svg");
        // 落盘到任务产物目录 /产物/<任务名>/：产物按任务名称分类，不散落根目录
        String dir = FileTools.taskOutputDir(ctx);
        workspaceService.ensureDir(ctx.workspaceId(), dir, "TASK_OUTPUT", ctx.taskId());
        WorkspaceDtos.FileView file = workspaceService.upload(ctx.workspaceId(), dir, fileName,
                svg.getBytes(StandardCharsets.UTF_8), "TASK_OUTPUT", ctx.taskId());
        ToolResult.Artifact artifact = new ToolResult.Artifact(
                file.name(), file.path(), file.sizeBytes(), "image/svg+xml");
        return ToolResult.of("已生成" + typeText(chartType) + "图表 " + file.path()
                        + "（" + points.size() + " 个数据项）",
                List.of(artifact),
                Map.of("chartType", chartType, "points", points.size(), "path", file.path()));
    }

    /* ============================================================
     * 渲染
     * ============================================================ */

    /** 柱状图 */
    private String renderBar(String title, List<Point> points) {
        double max = points.stream().mapToDouble(p -> Math.abs(p.value())).max().orElse(1);
        int plotW = WIDTH - PAD_LEFT - PAD_RIGHT;
        int plotH = HEIGHT - PAD_TOP - PAD_BOTTOM;
        double slot = (double) plotW / points.size();
        double barW = Math.max(6, slot * 0.6);
        StringBuilder svg = head(title);
        // 纵轴基线
        svg.append(line(PAD_LEFT, PAD_TOP + plotH, PAD_LEFT, PAD_TOP));
        svg.append(line(PAD_LEFT, PAD_TOP + plotH, PAD_LEFT + plotW, PAD_TOP + plotH));
        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            double h = Math.abs(p.value()) / max * plotH;
            double x = PAD_LEFT + slot * i + (slot - barW) / 2;
            double y = PAD_TOP + plotH - h;
            svg.append(String.format(
                    "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" rx=\"3\" fill=\"%s\"/>%n",
                    x, y, barW, h, COLORS[i % COLORS.length]));
            svg.append(String.format("<text x=\"%.1f\" y=\"%.1f\" font-size=\"11\" fill=\"#4E5969\" text-anchor=\"middle\">%s</text>%n",
                    x + barW / 2, y - 6, esc(fmt(p.value()))));
            svg.append(String.format("<text x=\"%.1f\" y=\"%.1f\" font-size=\"11\" fill=\"#86909C\" text-anchor=\"middle\">%s</text>%n",
                    x + barW / 2, (double) (PAD_TOP + plotH + 18), esc(shorten(p.label()))));
        }
        return svg.append("</svg>").toString();
    }

    /** 折线图 */
    private String renderLine(String title, List<Point> points) {
        double max = points.stream().mapToDouble(p -> Math.abs(p.value())).max().orElse(1);
        int plotW = WIDTH - PAD_LEFT - PAD_RIGHT;
        int plotH = HEIGHT - PAD_TOP - PAD_BOTTOM;
        double slot = points.size() == 1 ? plotW : (double) plotW / (points.size() - 1);
        StringBuilder svg = head(title);
        svg.append(line(PAD_LEFT, PAD_TOP + plotH, PAD_LEFT, PAD_TOP));
        svg.append(line(PAD_LEFT, PAD_TOP + plotH, PAD_LEFT + plotW, PAD_TOP + plotH));
        StringBuilder path = new StringBuilder();
        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            double x = PAD_LEFT + slot * i;
            double y = PAD_TOP + plotH - Math.abs(p.value()) / max * plotH;
            path.append(i == 0 ? "M" : " L").append(String.format("%.1f,%.1f", x, y));
            svg.append(String.format("<circle cx=\"%.1f\" cy=\"%.1f\" r=\"3.5\" fill=\"%s\"/>%n",
                    x, y, COLORS[i % COLORS.length]));
            svg.append(String.format("<text x=\"%.1f\" y=\"%.1f\" font-size=\"11\" fill=\"#86909C\" text-anchor=\"middle\">%s</text>%n",
                    x, (double) (PAD_TOP + plotH + 18), esc(shorten(p.label()))));
        }
        svg.append(String.format("<path d=\"%s\" fill=\"none\" stroke=\"#165DFF\" stroke-width=\"2\"/>%n", path));
        return svg.append("</svg>").toString();
    }

    /** 饼图 */
    private String renderPie(String title, List<Point> points) {
        double total = points.stream().mapToDouble(p -> Math.abs(p.value())).sum();
        if (total <= 0) {
            throw ToolException.fatal("饼图数据总和为 0，无法绘制");
        }
        double cx = WIDTH / 2.0 - 80;
        double cy = HEIGHT / 2.0 + 10;
        double r = 130;
        double angle = -Math.PI / 2;
        StringBuilder svg = head(title);
        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            double ratio = Math.abs(p.value()) / total;
            double delta = ratio * Math.PI * 2;
            double x1 = cx + r * Math.cos(angle);
            double y1 = cy + r * Math.sin(angle);
            double x2 = cx + r * Math.cos(angle + delta);
            double y2 = cy + r * Math.sin(angle + delta);
            int largeArc = delta > Math.PI ? 1 : 0;
            svg.append(String.format(
                    "<path d=\"M%.1f,%.1f L%.1f,%.1f A%.1f,%.1f 0 %d,1 %.1f,%.1f Z\" fill=\"%s\"/>%n",
                    cx, cy, x1, y1, r, r, largeArc, x2, y2, COLORS[i % COLORS.length]));
            // 图例
            double ly = PAD_TOP + 30 + i * 22;
            svg.append(String.format("<rect x=\"%.1f\" y=\"%.1f\" width=\"12\" height=\"12\" fill=\"%s\"/>%n",
                    (double) (WIDTH - 260), ly, COLORS[i % COLORS.length]));
            svg.append(String.format("<text x=\"%.1f\" y=\"%.1f\" font-size=\"12\" fill=\"#4E5969\">%s：%s（%s%%）</text>%n",
                    (double) (WIDTH - 240), ly + 11, esc(shorten(p.label())), esc(fmt(p.value())), Math.round(ratio * 100)));
            angle += delta;
        }
        return svg.append("</svg>").toString();
    }

    /** SVG 头 + 标题 */
    private StringBuilder head(String title) {
        StringBuilder svg = new StringBuilder();
        svg.append(String.format(
                "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"%d\" viewBox=\"0 0 %d %d\">%n",
                WIDTH, HEIGHT, WIDTH, HEIGHT));
        svg.append("<rect width=\"100%\" height=\"100%\" fill=\"#FFFFFF\"/>");
        if (title != null && !title.isBlank()) {
            svg.append(String.format(
                    "<text x=\"%d\" y=\"32\" font-size=\"16\" font-weight=\"600\" fill=\"#1D2129\">%s</text>%n",
                    PAD_LEFT, esc(title)));
        }
        return svg;
    }

    private String line(double x1, double y1, double x2, double y2) {
        return String.format("<line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" stroke=\"#E5E6EB\"/>%n",
                x1, y1, x2, y2);
    }

    /* ============================================================
     * 数据解析
     * ============================================================ */

    /** 数据点 */
    private record Point(String label, double value) {
    }

    /**
     * 解析数据：支持两种形态。
     * <ol>
     *   <li>数组：[{label, value}, ...] 或 [{name, value}, ...]；</li>
     *   <li>对象：{ "华东": 120, "华南": 98 }。</li>
     * </ol>
     */
    private List<Point> parseData(Object data) {
        List<Point> points = new ArrayList<>();
        if (data instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Object label = map.containsKey("label") ? map.get("label") : map.get("name");
                    Object value = map.get("value");
                    Double parsed = toDouble(value);
                    if (label != null && parsed != null) {
                        points.add(new Point(String.valueOf(label), parsed));
                    }
                }
            }
        } else if (data instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Double parsed = toDouble(entry.getValue());
                if (parsed != null) {
                    points.add(new Point(String.valueOf(entry.getKey()), parsed));
                }
            }
        }
        return points;
    }

    private Double toDouble(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Double.parseDouble(String.valueOf(value).strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /* ============================================================
     * 工具方法
     * ============================================================ */

    private String typeText(String chartType) {
        return switch (chartType.toLowerCase()) {
            case "line" -> "折线";
            case "pie" -> "饼";
            default -> "柱状";
        };
    }

    /** 文件名：步骤 ID 前缀 + 随机后缀，避免同一步骤多次生成互相覆盖 */
    private String safeName(String stepId, String prefix, String ext) {
        String base = stepId == null || stepId.isBlank() ? prefix : stepId.replaceAll("[^a-zA-Z0-9_-]", "");
        return (base.isBlank() ? prefix : base) + "-" + Long.toHexString(System.nanoTime()) + ext;
    }

    private String shorten(String text) {
        return text.length() > 10 ? text.substring(0, 10) + "…" : text;
    }

    private String fmt(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.format("%.2f", value);
    }

    private String esc(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
