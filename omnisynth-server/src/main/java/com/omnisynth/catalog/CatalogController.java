package com.omnisynth.catalog;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 组件中心与原子库接口。
 */
@RestController
@RequestMapping("/api/v1")
public class CatalogController {

    private final CatalogService catalogService;
    private final AtomRuntime atomRuntime;
    private final SkillExecutionService skillExecutionService;
    private final SkillScanService skillScanService;

    public CatalogController(CatalogService catalogService, AtomRuntime atomRuntime,
                             SkillExecutionService skillExecutionService, SkillScanService skillScanService) {
        this.catalogService = catalogService;
        this.atomRuntime = atomRuntime;
        this.skillExecutionService = skillExecutionService;
        this.skillScanService = skillScanService;
    }

    /* ============================ 组件 ============================ */

    @GetMapping("/components")
    public ApiResult<List<CatalogDtos.ComponentView>> components(@RequestParam(required = false) String category) {
        return ApiResult.ok(catalogService.listComponents(category));
    }

    @PostMapping("/components")
    public ApiResult<CatalogDtos.ComponentView> createComponent(
            @Valid @RequestBody CatalogDtos.ComponentRequest request) {
        return ApiResult.ok(catalogService.createComponent(request));
    }

    @PutMapping("/components/{id}")
    public ApiResult<CatalogDtos.ComponentView> updateComponent(
            @PathVariable String id, @Valid @RequestBody CatalogDtos.ComponentRequest request) {
        return ApiResult.ok(catalogService.updateComponent(id, request));
    }

    @DeleteMapping("/components/{id}")
    public ApiResult<Void> deleteComponent(@PathVariable String id) {
        catalogService.deleteComponent(id);
        return ApiResult.ok();
    }

    /**
     * 导入 SKILL.md 创建技能（T-M3-02）。
     *
     * <p>解析失败返回 400，消息内带行号与字段名，前端可直接定位到原文。</p>
     */
    @PostMapping("/skills/import")
    public ApiResult<CatalogDtos.SkillImportResult> importSkill(
            @Valid @RequestBody CatalogDtos.SkillImportRequest request) {
        return ApiResult.ok(catalogService.importSkillMarkdown(null, request.content(),
                Boolean.TRUE.equals(request.overwrite())));
    }

    /**
     * 把指定组件升为技能（T-M3-03）：同一组件补 skillMeta，不新建技能记录。
     */
    @PostMapping("/components/{id}/skill")
    public ApiResult<CatalogDtos.SkillImportResult> upgradeComponentToSkill(
            @PathVariable String id,
            @Valid @RequestBody CatalogDtos.SkillImportRequest request) {
        return ApiResult.ok(catalogService.importSkillMarkdown(id, request.content(),
                Boolean.TRUE.equals(request.overwrite())));
    }

    /* ============================ 原子 ============================ */

    @GetMapping("/atoms")
    public ApiResult<List<CatalogDtos.AtomView>> atoms(@RequestParam(required = false) String category) {
        return ApiResult.ok(catalogService.listAtoms(category));
    }

    @PostMapping("/atoms")
    public ApiResult<CatalogDtos.AtomView> createAtom(@Valid @RequestBody CatalogDtos.AtomRequest request) {
        return ApiResult.ok(catalogService.createAtom(request));
    }

    @PutMapping("/atoms/{id}")
    public ApiResult<CatalogDtos.AtomView> updateAtom(@PathVariable String id,
                                                      @Valid @RequestBody CatalogDtos.AtomRequest request) {
        return ApiResult.ok(catalogService.updateAtom(id, request));
    }

    @DeleteMapping("/atoms/{id}")
    public ApiResult<Void> deleteAtom(@PathVariable String id) {
        catalogService.deleteAtom(id);
        return ApiResult.ok();
    }

    /**
     * 真实执行原子能力（T-M3-04）。
     *
     * <p>一期此处是前端造演示响应，现改为真实链路：知识问答走知识库 + 模型，
     * 其余分类走模型路由。模型未配置时直接报错，不返回伪造结果。</p>
     */
    @PostMapping("/atoms/run")
    public ApiResult<CatalogDtos.AtomRunResult> runAtom(@Valid @RequestBody CatalogDtos.AtomRunRequest request) {
        AtomRuntime.ExecutionResult result = atomRuntime.execute(request.atomId(), request.input());
        return ApiResult.ok(new CatalogDtos.AtomRunResult(result.atomId(), result.atomName(),
                result.category(), result.output(), result.costMs(), result.modelRef(), result.hitCount()));
    }

    /**
     * 技能广场列表（T-M3-06）：支持关键字与分类筛选，数据来自组件中心，与组件广场同口径。
     */
    @GetMapping("/skills")
    public ApiResult<CatalogDtos.SkillSquareView> skills(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String category) {
        return ApiResult.ok(catalogService.listSkills(keyword, category));
    }

    /**
     * 按技能执行（T-M3-05）：按 runtime 分派到原子 / 工作流 / 工具，
     * 输入契约在分派前校验，缺必填字段直接 400。
     */
    @PostMapping("/skills/run")
    public ApiResult<CatalogDtos.SkillRunResultView> runSkill(
            @Valid @RequestBody CatalogDtos.SkillRunRequest request) {
        SkillExecutionService.SkillRunResult result = request.componentId() != null && !request.componentId().isBlank()
                ? skillExecutionService.execute(request.componentId(), request.input())
                : skillExecutionService.executeByAlias(request.alias(), request.input());
        return ApiResult.ok(CatalogDtos.SkillRunResultView.of(result));
    }

    /**
     * 提交技能上架审核（T-M3-11）。
     *
     * <p>技能复用发布审批链路：生成 {@code SKILL} 类型审批单，审批通过后
     * 由 {@link com.omnisynth.approval.ApprovalService} 把组件状态写回「已上架」，
     * 不新建技能审核表。</p>
     */
    @PostMapping("/skills/{id}/submit")
    public ApiResult<CatalogDtos.SkillSubmitView> submitSkill(@PathVariable String id) {
        return ApiResult.ok(catalogService.submitSkillForApproval(id));
    }

    /**
     * 技能上架前安全扫描（T-M3-12）：复用开发者平台的扫描结果结构，
     * 高危项直接阻断上架，报告随响应返回给前端展示。
     */
    @PostMapping("/skills/{id}/scan")
    public ApiResult<com.omnisynth.developer.DeveloperDtos.ScanResult> scanSkill(
            @PathVariable String id,
            @RequestBody(required = false) CatalogDtos.SkillScanRequest request) {
        String content = request == null ? null : request.content();
        return ApiResult.ok(skillScanService.scan(id, content));
    }

    /**
     * 技能上下架（T-M3-15）：已上架的技能必须先下架才能删除；
     * 下架后可退回「待上架」重新走审批，不能在这里直接上架。
     */
    @PostMapping("/skills/{id}/status")
    public ApiResult<CatalogDtos.SkillCardView> changeSkillStatus(
            @PathVariable String id,
            @RequestBody CatalogDtos.SkillStatusRequest request) {
        return ApiResult.ok(catalogService.changeSkillStatus(id, request.status()));
    }

    @GetMapping("/catalog/stats")
    public ApiResult<CatalogDtos.StatsView> stats() {
        return ApiResult.ok(catalogService.stats());
    }
}
