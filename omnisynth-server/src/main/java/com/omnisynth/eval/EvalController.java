package com.omnisynth.eval;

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
 * 评测运营接口（M9）。
 *
 * <p>用例管理 → 导入（MCP 评估集 / JSON）→ 执行评测 → 指标看板 → 回归门禁 → A/B 对比，
 * 全部围绕 os_eval_case / os_eval_result 两张表，不另建数据入口。</p>
 */
@RestController
@RequestMapping("/api/v1/eval")
public class EvalController {

    private final EvalCaseService caseService;
    private final EvalRunner runner;
    private final EvalMetrics metrics;
    private final RegressionGate gate;
    private final AbCompare abCompare;

    public EvalController(EvalCaseService caseService,
                          EvalRunner runner,
                          EvalMetrics metrics,
                          RegressionGate gate,
                          AbCompare abCompare) {
        this.caseService = caseService;
        this.runner = runner;
        this.metrics = metrics;
        this.gate = gate;
        this.abCompare = abCompare;
    }

    /* ---------------- 用例（T-M9-03） ---------------- */

    @GetMapping("/cases")
    public ApiResult<List<EvalDtos.CaseView>> cases(@RequestParam(required = false) String agentId,
                                                    @RequestParam(required = false) String status,
                                                    @RequestParam(required = false) String keyword) {
        return ApiResult.ok(caseService.cases(agentId, status, keyword));
    }

    @GetMapping("/cases/{id}")
    public ApiResult<EvalDtos.CaseView> caseDetail(@PathVariable String id) {
        return ApiResult.ok(caseService.detail(id));
    }

    @PostMapping("/cases")
    public ApiResult<EvalDtos.CaseView> createCase(@Valid @RequestBody EvalDtos.CaseRequest request) {
        return ApiResult.ok(caseService.create(request));
    }

    @PutMapping("/cases/{id}")
    public ApiResult<EvalDtos.CaseView> updateCase(@PathVariable String id,
                                                   @Valid @RequestBody EvalDtos.CaseRequest request) {
        return ApiResult.ok(caseService.update(id, request));
    }

    @DeleteMapping("/cases/{id}")
    public ApiResult<Void> deleteCase(@PathVariable String id) {
        caseService.delete(id);
        return ApiResult.ok();
    }

    /** 导出：返回 JSON 文本，前端直接下载为文件，可原样回读导入 */
    @PostMapping("/cases/export")
    public ApiResult<String> exportCases(@RequestBody(required = false) List<String> caseIds) {
        return ApiResult.ok(caseService.export(caseIds));
    }

    @PostMapping("/cases/import")
    public ApiResult<EvalDtos.ImportResult> importCases(
            @RequestBody String json,
            @RequestParam(required = false) String agentId) {
        return ApiResult.ok(caseService.importJson(json, agentId));
    }

    /** T-M9-02：从 MCP Builder 评估集导入，幂等可重复执行 */
    @PostMapping("/cases/import-mcp")
    public ApiResult<EvalDtos.ImportResult> importFromMcp(
            @Valid @RequestBody EvalDtos.ImportFromMcpRequest request) {
        return ApiResult.ok(caseService.importFromMcp(request));
    }

    /* ---------------- 执行（T-M9-04） ---------------- */

    @PostMapping("/runs")
    public ApiResult<EvalDtos.RunSummary> run(@Valid @RequestBody EvalDtos.RunRequest request) {
        return ApiResult.ok(runner.run(request));
    }

    @GetMapping("/runs/{runId}")
    public ApiResult<EvalDtos.RunSummary> runDetail(@PathVariable String runId) {
        return ApiResult.ok(runner.runDetail(runId));
    }

    @GetMapping("/results")
    public ApiResult<List<EvalDtos.ResultView>> results(@RequestParam(required = false) String agentId) {
        return ApiResult.ok(runner.results(agentId));
    }

    /* ---------------- 看板（T-M9-05） ---------------- */

    @GetMapping("/metrics")
    public ApiResult<EvalDtos.MetricsView> metrics(@RequestParam(required = false) String agentId,
                                                   @RequestParam(defaultValue = "30") int days) {
        return ApiResult.ok(metrics.metrics(agentId, days));
    }

    /* ---------------- 门禁（T-M9-06） ---------------- */

    @GetMapping("/gate/{agentId}")
    public ApiResult<EvalDtos.GateView> gate(@PathVariable String agentId) {
        return ApiResult.ok(gate.check(agentId));
    }

    /* ---------------- A/B（T-M9-07） ---------------- */

    @PostMapping("/ab")
    public ApiResult<EvalDtos.AbView> ab(@Valid @RequestBody EvalDtos.AbRequest request) {
        return ApiResult.ok(abCompare.compare(request));
    }

    @GetMapping("/ab/runs")
    public ApiResult<EvalDtos.AbView> abRuns(@RequestParam String leftRunId,
                                             @RequestParam String rightRunId,
                                             @RequestParam(required = false) String leftVersion,
                                             @RequestParam(required = false) String rightVersion) {
        return ApiResult.ok(abCompare.compareRuns(leftRunId, rightRunId, leftVersion, rightVersion));
    }
}
