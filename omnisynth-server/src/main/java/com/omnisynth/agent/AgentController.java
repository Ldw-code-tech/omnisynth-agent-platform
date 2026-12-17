package com.omnisynth.agent;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

/**
 * 智能体管理接口。
 *
 * <p>提供列表、详情、创建、更新、删除与生命周期流转能力，状态严格按
 * 「草稿 → 待审核 → 灰度中 → 已上线 → 已下线」推进。</p>
 */
@RestController
@RequestMapping("/api/v1/agents")
public class AgentController {

    private final AgentService agentService;
    private final AgentDialogueService dialogueService;

    public AgentController(AgentService agentService, AgentDialogueService dialogueService) {
        this.agentService = agentService;
        this.dialogueService = dialogueService;
    }

    /** 对话创建：调用平台已接入模型理解需求，返回回复与智能体草稿 */
    @PostMapping("/dialogue")
    public ApiResult<AgentDtos.DialogueResult> dialogue(@RequestBody AgentDtos.DialogueRequest request) {
        return ApiResult.ok(dialogueService.chat(request));
    }

    /** 对话创建（流式）：thinking / done / error 事件，供创建中心边想边出字 */
    @PostMapping(value = "/dialogue/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter dialogueStream(@RequestBody AgentDtos.DialogueRequest request) {
        return dialogueService.stream(request);
    }

    @GetMapping
    public ApiResult<List<AgentDtos.AgentView>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String domain,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String owner) {
        return ApiResult.ok(agentService.list(status, domain, keyword, owner));
    }

    @GetMapping("/stats")
    public ApiResult<AgentDtos.StatsView> stats() {
        return ApiResult.ok(agentService.stats());
    }

    @GetMapping("/favorites")
    public ApiResult<List<String>> favorites() {
        return ApiResult.ok(agentService.favorites());
    }

    @GetMapping("/{id}")
    public ApiResult<AgentDtos.AgentView> detail(@PathVariable String id) {
        return ApiResult.ok(agentService.detail(id));
    }

    @PostMapping
    public ApiResult<AgentDtos.AgentView> create(@Valid @RequestBody AgentDtos.AgentRequest request) {
        return ApiResult.ok(agentService.create(request));
    }

    @PutMapping("/{id}")
    public ApiResult<AgentDtos.AgentView> update(@PathVariable String id,
                                                 @Valid @RequestBody AgentDtos.AgentRequest request) {
        return ApiResult.ok(agentService.update(id, request));
    }

    /**
     * 仅更新头像：头像为展示层个性化配置，走独立端点，
     * 不受「已上线 / 待审核禁止编辑」的生命周期状态限制。
     */
    @PutMapping("/{id}/avatar")
    public ApiResult<AgentDtos.AgentView> updateAvatar(@PathVariable String id,
                                                       @Valid @RequestBody AgentDtos.AvatarRequest request) {
        return ApiResult.ok(agentService.updateAvatar(id, request.avatar()));
    }

    @DeleteMapping("/{id}")
    public ApiResult<Void> delete(@PathVariable String id) {
        agentService.delete(id);
        return ApiResult.ok();
    }

    @PostMapping("/{id}/draft")
    public ApiResult<AgentDtos.AgentView> saveDraft(@PathVariable String id) {
        return ApiResult.ok(agentService.saveDraft(id));
    }

    /** 版本链 */
    @GetMapping("/{id}/versions")
    public ApiResult<List<AgentDtos.VersionItem>> versions(@PathVariable String id) {
        return ApiResult.ok(agentService.versions(id));
    }

    /** 版本快照 */
    @GetMapping("/{id}/versions/{version}")
    public ApiResult<AgentDtos.VersionSnapshot> version(@PathVariable String id,
                                                        @PathVariable String version) {
        return ApiResult.ok(agentService.version(id, version));
    }

    /** 版本对比 */
    @GetMapping("/{id}/versions/compare")
    public ApiResult<AgentDtos.VersionDiff> compare(@PathVariable String id,
                                                    @RequestParam String left,
                                                    @RequestParam String right) {
        return ApiResult.ok(agentService.compare(id, left, right));
    }

    /** 版本回滚 */
    @PostMapping("/{id}/versions/{version}/rollback")
    public ApiResult<AgentDtos.AgentView> rollback(@PathVariable String id, @PathVariable String version) {
        return ApiResult.ok(agentService.rollback(id, version));
    }

    @PostMapping("/{id}/submit")
    public ApiResult<AgentDtos.AgentView> submit(@PathVariable String id) {
        return ApiResult.ok(agentService.submitReview(id));
    }

    @PostMapping("/{id}/publish")
    public ApiResult<AgentDtos.AgentView> publish(@PathVariable String id) {
        return ApiResult.ok(agentService.goLive(id));
    }

    @PostMapping("/{id}/offline")
    public ApiResult<AgentDtos.AgentView> offline(@PathVariable String id) {
        return ApiResult.ok(agentService.offline(id));
    }

    @PostMapping("/{id}/favorite")
    public ApiResult<Map<String, Boolean>> favorite(@PathVariable String id) {
        agentService.favorite(id, true);
        return ApiResult.ok(Map.of("favorite", true));
    }

    @DeleteMapping("/{id}/favorite")
    public ApiResult<Map<String, Boolean>> unfavorite(@PathVariable String id) {
        agentService.favorite(id, false);
        return ApiResult.ok(Map.of("favorite", false));
    }
}
