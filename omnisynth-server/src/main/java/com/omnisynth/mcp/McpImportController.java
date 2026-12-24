package com.omnisynth.mcp;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * MCP 工具导入接口（工具导入功能）。
 *
 * <p>入口：粘贴 GitHub / Gitee / GitLab 等第三方仓库链接，
 * 大模型解析出候选工具清单，用户确认后走真实链路入库到 MCP 网关。</p>
 */
@RestController
@RequestMapping("/api/v1/mcp/import")
public class McpImportController {

    private final McpImportService importService;

    public McpImportController(McpImportService importService) {
        this.importService = importService;
    }

    /** 解析仓库：返回导入任务与候选工具清单 */
    @PostMapping("/parse")
    public ApiResult<McpImportDtos.ParseResult> parse(@Valid @RequestBody McpImportDtos.ParseRequest request) {
        return ApiResult.ok(importService.parse(request));
    }

    /** 扫描仓库中的 SKILL.md：技能导入用，不消耗模型调用 */
    @PostMapping("/skills/scan")
    public ApiResult<McpImportDtos.RepoSkillsResult> scanSkills(
            @Valid @RequestBody McpImportDtos.ParseRequest request) {
        return ApiResult.ok(importService.scanRepoSkills(request));
    }

    /** 批量导入仓库技能：后端统一做格式适配后入库 */
    @PostMapping("/skills/import")
    public ApiResult<McpImportDtos.RepoSkillImportResult> importSkills(
            @RequestBody McpImportDtos.RepoSkillImportRequest request) {
        return ApiResult.ok(importService.importRepoSkills(request));
    }

    /** 确认导入：注册 MCP 服务并登记工具 */
    @PostMapping("/confirm")
    public ApiResult<McpImportDtos.ConfirmResult> confirm(@Valid @RequestBody McpImportDtos.ConfirmRequest request) {
        return ApiResult.ok(importService.confirm(request));
    }

    /** 导入任务历史 */
    @GetMapping("/jobs")
    public ApiResult<List<McpImportDtos.JobView>> jobs() {
        return ApiResult.ok(importService.listJobs());
    }

    /** 任务详情：刷新候选工具清单 */
    @GetMapping("/jobs/{id}")
    public ApiResult<McpImportDtos.ParseResult> jobDetail(@org.springframework.web.bind.annotation.PathVariable String id) {
        return ApiResult.ok(importService.jobDetail(id));
    }
}
