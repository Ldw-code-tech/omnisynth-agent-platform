package com.omnisynth.planner;

import com.fasterxml.jackson.databind.JsonNode;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.document.DocumentExporter;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import com.omnisynth.planner.tools.FileTools;
import com.omnisynth.planner.tools.ToolResult;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 任务产物服务（T-M2-10）。
 *
 * <h3>职责边界</h3>
 * <p>任务执行过程中的每一个文件产物都落在任务工作空间里（由 {@code file_write} /
 * {@code code_run} 等工具落盘）。本服务只解决「交付」这一层的问题：</p>
 * <ol>
 *   <li><b>产物汇总</b>：把每个步骤节点行里的 {@code artifacts_json} 还原成可下载清单；</li>
 *   <li><b>命名规范</b>：统一为「任务标题_步骤标题_时间戳.扩展名」，同名不覆盖、天然去重，
 *       让用户下载后一眼看出产物来自哪个任务的哪一步；</li>
 *   <li><b>一键交付</b>：把指定内容（通常是最终结论）按规范命名写入工作空间，
 *       并立即回传下载地址，前端无需再跳文件中心。</li>
 * </ol>
 *
 * <h3>为什么交付要单独命名而不是原地覆盖</h3>
 * <p>重跑（T-M2-11）会产生新版本内容，若原地覆盖，用户就失去了「上一版长什么样」的对照。
 * 因此产物一律「追加新文件 + 规范命名」，由文件中心的版本历史承担回溯能力。</p>
 */
@Service
public class TaskArtifactService {

    private static final Logger log = LoggerFactory.getLogger(TaskArtifactService.class);

    /** 交付目录：与临时产物分离，方便用户在工作空间里只看最终成果 */
    private static final String DELIVER_DIR = "/交付物";
    /** 文件名里的时间戳格式：精确到分钟即可，秒级重名由去重逻辑兜底 */
    private static final DateTimeFormatter NAME_FMT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");
    /** 文件名最大长度（工作空间路径限制 255 字节，留出目录与扩展名的余量） */
    private static final int MAX_NAME_CHARS = 80;

    private final TaskStore taskStore;
    private final WorkspaceService workspaceService;
    private final AuditService auditService;

    public TaskArtifactService(TaskStore taskStore, WorkspaceService workspaceService, AuditService auditService) {
        this.taskStore = taskStore;
        this.workspaceService = workspaceService;
        this.auditService = auditService;
    }

    /* ============================================================
     * 产物汇总
     * ============================================================ */

    /** 任务全部产物（按步骤顺序汇总，同一路径只保留一条） */
    public List<TaskDtos.ArtifactView> list(String taskId) {
        ExecutionEntity task = taskStore.require(taskId);
        List<TaskDtos.ArtifactView> views = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (ExecutionNodeEntity row : taskStore.nodes(taskId)) {
            JsonNode node = taskStore.parse(row.getArtifactsJson());
            if (node == null || !node.isArray()) {
                continue;
            }
            for (JsonNode item : node) {
                String path = item.path("path").asText("");
                if (path.isBlank() || !seen.add(path)) {
                    continue;
                }
                views.add(new TaskDtos.ArtifactView(
                        row.getNodeId(),
                        row.getNodeLabel(),
                        item.path("fileName").asText(baseName(path)),
                        path,
                        item.path("size").asLong(0),
                        downloadUrl(task.getId(), path)));
            }
        }
        return views;
    }

    /** 产物下载地址：统一走后端代理下载接口，前端可直接 window.open */
    public String downloadUrl(String taskId, String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        return "/api/v1/tasks/" + taskId + "/artifacts/download?path="
                + java.net.URLEncoder.encode(path, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * 读取产物内容（预览用）：只允许读本任务工作空间内的文件，
     * 路径越界由 {@link WorkspaceService#read} 归一化拦截。
     */
    public WorkspaceDtos.FileContent readArtifact(ExecutionEntity task, String path) {
        if (path == null || path.isBlank()) {
            throw BizException.badRequest("请指定产物路径");
        }
        String workspaceId = task.getWorkspaceId();
        if (workspaceId == null || workspaceId.isBlank()) {
            throw BizException.conflict("任务未绑定工作空间，无法读取产物");
        }
        return workspaceService.read(workspaceId, path);
    }

    /* ============================================================
     * 一键交付
     * ============================================================ */

    /**
     * 一键交付：把指定内容按命名规范写入工作空间「/交付物」目录。
     *
     * <p>内容来源优先级：请求显式内容 → 任务最后一步的有效输出。
     * 后者覆盖「执行跑完、用户点一下交付」这一最常见路径 —— 前端不必先把
     * 长文本回传，服务端直接从步骤产物里取最终结论。</p>
     *
     * @param fileName 期望文件名（可含扩展名；为空时按规范自动生成）
     * @param content  交付内容（为空时取最后一步输出）
     * @return 落盘后的产物视图（含下载地址）
     */
    public TaskDtos.ArtifactView deliver(ExecutionEntity task, TaskDtos.DeliverRequest request) {
        String content = request == null || request.content() == null ? "" : request.content();
        if (content.isBlank()) {
            content = lastSuccessOutput(task.getId());
        }
        if (content.isBlank()) {
            throw BizException.conflict("没有可交付的内容：请先执行任务，或显式提供交付内容");
        }
        String requested = request == null || request.fileName() == null ? "" : request.fileName().strip();
        // 目标格式：显式 contentFormat 优先，其次沿用新建任务时选定的产物格式；
        // 两者都未指定时保持原行为（沿用请求后缀，默认 .md，按纯文本落盘）
        String explicit = request == null || request.contentFormat() == null ? "" : request.contentFormat().strip();
        String format;
        if (!explicit.isEmpty()) {
            format = DocumentExporter.normalize(explicit);
            if (format.isEmpty()) {
                format = DocumentExporter.FMT_MD;
            }
        } else {
            format = DocumentExporter.normalize(taskStore.outputFormat(task));
        }
        String fileName = standardName(task, requested, format);
        String workspaceId = task.getWorkspaceId();
        if (workspaceId == null || workspaceId.isBlank()) {
            throw BizException.conflict("任务未绑定工作空间，无法交付产物");
        }
        // 交付目录按任务名称归档：/交付物/<任务名>/，文件中心里不同任务的交付物分组展示；
        // 目录按需创建并标记来源任务（首次交付无需用户先手动建目录）
        String deliverDir = FileTools.taskDirUnder(DELIVER_DIR, TaskStore.titleOf(task.getGoal()), task.getId());
        workspaceService.ensureDir(workspaceId, deliverDir, "TASK_OUTPUT", task.getId());

        byte[] bytes = format.isEmpty()
                ? content.getBytes(StandardCharsets.UTF_8)
                : DocumentExporter.export(content, format);
        // 来源标记为 TASK_OUTPUT 并带上任务 ID：交付物必须能追溯到产生它的任务，
        // 否则工作空间里自动产物与用户手动上传无法区分，审计链断裂
        WorkspaceDtos.FileView file = workspaceService.upload(workspaceId, deliverDir, fileName,
                bytes, "TASK_OUTPUT", task.getId());
        auditService.success("交付任务产物", task.getId(), "任务",
                "产物 " + file.path() + "（" + file.sizeBytes() + " 字节）");
        log.info("任务产物已交付：taskId={} path={} format={}", task.getId(), file.path(), format);
        return new TaskDtos.ArtifactView(null, "任务交付", file.name(), file.path(),
                file.sizeBytes(), downloadUrl(task.getId(), file.path()));
    }

    /** 最后一步的成功输出：交付内容的兜底来源 */
    private String lastSuccessOutput(String taskId) {
        List<ExecutionNodeEntity> rows = taskStore.nodes(taskId);
        for (int i = rows.size() - 1; i >= 0; i--) {
            ExecutionNodeEntity row = rows.get(i);
            if ("SUCCESS".equals(row.getStatus()) && row.getOutputJson() != null
                    && !row.getOutputJson().isBlank()) {
                return row.getOutputJson();
            }
        }
        return "";
    }

    /**
     * 命名规范（任务清单验收口径「命名规范统一」）：
     * {@code 任务标题_时间戳.扩展名}，用户指定文件名时保留其主名并补齐时间戳，
     * 保证同一任务多次交付不互相覆盖。
     */
    public String standardName(ExecutionEntity task, String requested, String contentFormat) {
        String title = safe(TaskStore.titleOf(task.getGoal()));
        String stamp = NAME_FMT.format(LocalDateTime.now());
        String extension = extensionOf(requested, contentFormat);
        String base = requested.isBlank() ? title : stripExtension(requested);
        String composed = safe(base) + "_" + stamp + extension;
        return composed.length() > MAX_NAME_CHARS ? composed.substring(0, MAX_NAME_CHARS) + extension : composed;
    }

    /** 扩展名推断：目标格式优先（含 docx/xlsx/pptx/pdf），未指定时沿用请求文件名，最后默认 .md */
    private String extensionOf(String requested, String format) {
        if (format != null && !format.isBlank()) {
            String ext = DocumentExporter.extensionOf(format);
            return ext.isEmpty() ? ".md" : ext;
        }
        String ext = requested == null ? "" : rawExtension(requested);
        return ext.isBlank() ? ".md" : ext;
    }

    /** 文件名非法字符替换：路径分隔符、通配符、冒号等在 Windows/Linux 上都不安全 */
    private String safe(String name) {
        String cleaned = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").strip();
        return cleaned.isBlank() ? "任务产物" : cleaned;
    }

    private String rawExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 || dot == name.length() - 1 ? "" : name.substring(dot);
    }

    private String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? name : name.substring(0, dot);
    }

    private String baseName(String path) {
        String normalized = path.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        return slash < 0 ? normalized : normalized.substring(slash + 1);
    }

    /** 把工具产物转为产物视图（执行器在交付步骤完成后调用，便于立即回传下载地址） */
    public List<TaskDtos.ArtifactView> toViews(String taskId, String stepId, String stepTitle,
                                               List<ToolResult.Artifact> artifacts) {
        if (artifacts == null || artifacts.isEmpty()) {
            return List.of();
        }
        List<TaskDtos.ArtifactView> views = new ArrayList<>();
        for (ToolResult.Artifact artifact : artifacts) {
            views.add(new TaskDtos.ArtifactView(stepId, stepTitle, artifact.fileName(), artifact.path(),
                    artifact.size(), downloadUrl(taskId, artifact.path())));
        }
        return views;
    }
}
