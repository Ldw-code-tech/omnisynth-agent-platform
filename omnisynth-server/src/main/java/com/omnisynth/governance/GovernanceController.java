package com.omnisynth.governance;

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
 * 治理中心接口：审计、敏感词、数据分级、风险事件与密钥台账。
 */
@RestController
@RequestMapping("/api/v1/governance")
public class GovernanceController {

    private final GovernanceService governanceService;
    /** M14 安全围栏总控（状态查询与在线自检） */
    private final SecurityFence securityFence;

    public GovernanceController(GovernanceService governanceService, SecurityFence securityFence) {
        this.governanceService = governanceService;
        this.securityFence = securityFence;
    }

    @GetMapping("/stats")
    public ApiResult<GovernanceDtos.StatsView> stats() {
        return ApiResult.ok(governanceService.stats());
    }

    @GetMapping("/audits")
    public ApiResult<List<GovernanceDtos.AuditView>> audits(
            @RequestParam(defaultValue = "200") int limit,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String result,
            @RequestParam(required = false) String keyword) {
        return ApiResult.ok(governanceService.listAudits(limit, actor, action, result, keyword));
    }

    @GetMapping("/sensitive-words")
    public ApiResult<List<GovernanceDtos.SensitiveWordView>> listSensitiveWords() {
        return ApiResult.ok(governanceService.listSensitiveWords());
    }

    @PostMapping("/sensitive-words")
    public ApiResult<GovernanceDtos.SensitiveWordView> createSensitiveWord(
            @Valid @RequestBody GovernanceDtos.SensitiveWordRequest request) {
        return ApiResult.ok(governanceService.createSensitiveWord(request));
    }

    @PutMapping("/sensitive-words/{id}")
    public ApiResult<GovernanceDtos.SensitiveWordView> updateSensitiveWord(
            @PathVariable String id, @Valid @RequestBody GovernanceDtos.SensitiveWordRequest request) {
        return ApiResult.ok(governanceService.updateSensitiveWord(id, request));
    }

    @DeleteMapping("/sensitive-words/{id}")
    public ApiResult<Void> deleteSensitiveWord(@PathVariable String id) {
        governanceService.deleteSensitiveWord(id);
        return ApiResult.ok();
    }

    @PostMapping("/sensitive-words/check")
    public ApiResult<GovernanceDtos.CheckResult> check(@Valid @RequestBody GovernanceDtos.CheckRequest request) {
        return ApiResult.ok(governanceService.checkText(request.text()));
    }

    @GetMapping("/policies")
    public ApiResult<List<GovernanceDtos.PolicyView>> listPolicies() {
        return ApiResult.ok(governanceService.listPolicies());
    }

    @PostMapping("/policies")
    public ApiResult<GovernanceDtos.PolicyView> createPolicy(
            @Valid @RequestBody GovernanceDtos.PolicyRequest request) {
        return ApiResult.ok(governanceService.createPolicy(request));
    }

    @PutMapping("/policies/{id}")
    public ApiResult<GovernanceDtos.PolicyView> updatePolicy(
            @PathVariable String id, @Valid @RequestBody GovernanceDtos.PolicyRequest request) {
        return ApiResult.ok(governanceService.updatePolicy(id, request));
    }

    @GetMapping("/risks")
    public ApiResult<List<GovernanceDtos.RiskView>> listRisks(@RequestParam(required = false) String status) {
        return ApiResult.ok(governanceService.listRisks(status));
    }

    @PostMapping("/risks")
    public ApiResult<GovernanceDtos.RiskView> createRisk(@Valid @RequestBody GovernanceDtos.RiskRequest request) {
        return ApiResult.ok(governanceService.createRisk(request));
    }

    @PostMapping("/risks/{id}/resolve")
    public ApiResult<GovernanceDtos.RiskView> resolveRisk(@PathVariable String id,
                                                          @Valid @RequestBody GovernanceDtos.ResolveRequest request) {
        return ApiResult.ok(governanceService.resolveRisk(id, request.resolution()));
    }

    @GetMapping("/secrets")
    public ApiResult<List<GovernanceDtos.SecretView>> listSecrets() {
        return ApiResult.ok(governanceService.listSecrets());
    }

    /** 策略裁决：内置引擎或远程 OPA */
    @PostMapping("/policies/evaluate")
    public ApiResult<GovernanceDtos.PolicyDecision> evaluate(
            @RequestBody GovernanceDtos.PolicyEvaluateRequest request) {
        return ApiResult.ok(governanceService.evaluate(request));
    }

    /** 轮换本地托管密钥：只写入受限文件并更新引用，不回显明文 */
    @PostMapping("/secrets/rotate")
    public ApiResult<GovernanceDtos.SecretView> rotateSecret(
            @Valid @RequestBody GovernanceDtos.RotateSecretRequest request) {
        return ApiResult.ok(governanceService.rotateSecret(request));
    }

    /** M14 围栏状态：五道闸的启用情况与词库 / 规则规模，供治理中心展示 */
    @GetMapping("/fence")
    public ApiResult<SecurityFence.FenceStatus> fenceStatus() {
        return ApiResult.ok(securityFence.status());
    }

    /**
     * M14 围栏在线自检：用内置用例逐条跑通五道闸，返回期望值与实际值。
     * 用于部署后验证拦截链路已生效（不需要在本机跑单测）。
     */
    @PostMapping("/fence/self-check")
    public ApiResult<SecurityFence.SelfCheckReport> selfCheck() {
        return ApiResult.ok(securityFence.selfCheck());
    }
}
