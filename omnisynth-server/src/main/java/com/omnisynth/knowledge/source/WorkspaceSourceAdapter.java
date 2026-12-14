package com.omnisynth.knowledge.source;

import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 工作空间数据源适配器（T-M17-07 / T-M17-25）。
 *
 * <p>把「我的工作空间」里的文件作为知识库来源：任务产物、智能体生成的报告
 * 可以直接一键入库，不必先下载再上传。与本地文件上传走同一条解析管线。</p>
 *
 * <p>参数约定：{@code path} 为相对根目录的子路径，为空表示根目录。</p>
 */
@Component
public class WorkspaceSourceAdapter implements SourceAdapter {

    private final WorkspaceService workspaceService;

    public WorkspaceSourceAdapter(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override
    public String code() {
        return "workspace";
    }

    @Override
    public String name() {
        return "工作空间";
    }

    @Override
    public String description() {
        return "从「我的工作空间」直接选择文件入库，任务产物与智能体生成的报告可一键接入知识库";
    }

    @Override
    public List<KnowledgeDtos.SourceParam> params() {
        return List.of(new KnowledgeDtos.SourceParam("path", "目录路径", false,
                "留空表示根目录，如：报告/2026", ""));
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public List<KnowledgeDtos.SourceItem> list(Map<String, String> params) {
        String dir = params == null ? "" : params.getOrDefault("path", "");
        try {
            String workspaceId = workspaceService.ensureDefaultWorkspace().id();
            List<KnowledgeDtos.SourceItem> items = new ArrayList<>();
            for (WorkspaceDtos.FileView file : workspaceService.list(workspaceId, dir).entries()) {
                // 目录不参与入库，只列文件，避免前端选到文件夹后解析失败
                if (!"file".equalsIgnoreCase(file.entryType())) {
                    continue;
                }
                items.add(new KnowledgeDtos.SourceItem(
                        file.path(), file.name(), file.path(), file.mimeType(), null));
            }
            return items;
        } catch (Exception e) {
            throw new BizException(422, "工作空间目录读取失败：" + e.getMessage());
        }
    }

    @Override
    public KnowledgeDtos.ParsedContent fetch(String itemId, Map<String, String> params) {
        if (itemId == null || itemId.isBlank()) {
            throw BizException.badRequest("请选择要入库的工作空间文件");
        }
        try {
            String workspaceId = workspaceService.ensureDefaultWorkspace().id();
            WorkspaceDtos.FileContent content = workspaceService.read(workspaceId, itemId);
            // 文本类文件直接解码；二进制文件由解析管线按扩展名处理
            String text = new String(content.data(), StandardCharsets.UTF_8);
            String name = content.name() == null ? itemId : content.name();
            int pages = Math.max(1, (text.length() + 2999) / 3000);
            return new KnowledgeDtos.ParsedContent(text.trim(), pages, List.of(),
                    List.of(), List.of(), name);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(422, "工作空间文件读取失败：" + e.getMessage());
        }
    }
}
