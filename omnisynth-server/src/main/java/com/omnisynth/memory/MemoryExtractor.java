package com.omnisynth.memory;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.audit.AuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 记忆抽取（T-M4-03）：从用户自我介绍或明确表述里提炼「长期有效的事实」。
 *
 * <p>为什么用规则而不是让模型自由发挥：记忆一旦写错会长期污染所有对话，且用户很难发现。
 * 规则抽取有三个好处：可解释（每条记忆都能指回原句）、可复现（同样输入结果稳定）、
 * 零依赖（不额外消耗模型调用）。规则覆盖不到的复杂表达，用户可以手动补充。</p>
 *
 * <p>默认 require-confirm=true：抽取结果进 pending，用户在记忆页确认后才生效。</p>
 */
@Service
public class MemoryExtractor {

    /** 「我叫/我是/我的职业是」等身份表述 */
    private static final Pattern IDENTITY = Pattern.compile(
            "(?:^|[，。；、！？\\s])(?:我(?:的名字)?(?:叫|是))\\s*([^，。；！？\\n]{1,20})");
    /** 「我是做 XX 的」/「我的职业是 XX」/「我在 XX 工作」 */
    private static final Pattern OCCUPATION = Pattern.compile(
            "我(?:的)?(?:职业|工作|岗位)(?:是|为)\\s*([^，。；！？\\n]{1,30})");
    /** 「我在 XX 公司」 */
    private static final Pattern COMPANY = Pattern.compile(
            "我(?:在|就职于|供职于)\\s*([^，。；！？\\n]{2,30}?)(?:公司|集团|工作|上班)");
    /** 明确偏好：「我喜欢/我习惯/我偏好/我不喜欢/我讨厌」 */
    private static final Pattern PREFERENCE = Pattern.compile(
            "我\\s*(?:(不)\\s*)?(?:喜欢|偏好|习惯|倾向于|讨厌|反感)\\s*([^，。；！？\\n]{1,40})");
    /** 否定词「不/讨厌/反感」表达的是「不想要」，补回正文时要把动词一起带上才通顺 */
    private static final Set<String> NEGATIVE_VERBS = Set.of("不喜欢", "讨厌", "反感");
    /** 长期指令：「以后/今后/之后」+ 「请」/「都要」/「都要用」 */
    private static final Pattern INSTRUCTION = Pattern.compile(
            "(?:以后|今后|之后|从现在开始)[^，。；！？\\n]{0,6}(?:请|都要|都要用|一律|必须|统一)\\s*([^，。；！？\\n]{2,60})");
    /** 背景：「我负责/我从事/我在做」 */
    private static final Pattern BACKGROUND = Pattern.compile(
            "我(?:负责|从事|在做|主要做)\\s*([^，。；！？\\n]{2,40})");

    /** 一次性闲聊语气词，命中就不抽取，避免「我喜欢这个」这类无意义记忆 */
    private static final Set<String> STOP_CONTENT = Set.of("这个", "那个", "它", "这样", "那样", "一下", "试试");

    /** 相对时间或临时性表述：这类内容不该成为长期记忆 */
    private static final List<String> TRANSIENT_MARKERS =
            List.of("今天", "明天", "昨天", "现在", "刚刚", "这次", "本次", "暂时", "一会儿", "等会");

    private final MemoryItemRepository itemRepository;
    private final MemoryVersionRepository versionRepository;
    private final MemoryRanker ranker;
    private final OmniProperties properties;
    private final TenantScope tenantScope;
    private final AuditService auditService;

    public MemoryExtractor(MemoryItemRepository itemRepository, MemoryVersionRepository versionRepository,
                           MemoryRanker ranker, OmniProperties properties, TenantScope tenantScope,
                           AuditService auditService) {
        this.itemRepository = itemRepository;
        this.versionRepository = versionRepository;
        this.ranker = ranker;
        this.properties = properties;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
    }

    /** 抽取结果：一条候选记忆 */
    public record Candidate(String category, String content, double importance, String reason) {
    }

    /**
     * 从一段用户发言里抽取候选记忆（纯函数，不落库，便于单测）。
     */
    public List<Candidate> extract(String userText) {
        List<Candidate> result = new ArrayList<>();
        if (userText == null || userText.isBlank()) {
            return result;
        }
        String text = userText.trim();
        if (text.length() > 2000) {
            text = text.substring(0, 2000);
        }
        collect(result, text, IDENTITY, "background", 0.9, "身份信息", "我的名字是 ");
        collect(result, text, OCCUPATION, "background", 0.85, "职业信息", "我的职业是 ");
        collect(result, text, COMPANY, "background", 0.8, "所在单位", "我所在单位是 ");
        collect(result, text, BACKGROUND, "background", 0.7, "工作背景", "我负责 ");
        collect(result, text, PREFERENCE, "preference", 0.75, "明确偏好", "我偏好 ");
        collect(result, text, INSTRUCTION, "instruction", 0.95, "长期要求", "");
        return result;
    }

    private void collect(List<Candidate> result, String text, Pattern pattern, String category,
                         double importance, String reason, String prefix) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            String body;
            if (matcher.groupCount() >= 2 && "preference".equals(category)) {
                String verb = matcher.group(0).trim();
                String negative = NEGATIVE_VERBS.stream().filter(verb::contains).findFirst().orElse("");
                body = negative + matcher.group(2);
            } else {
                body = matcher.group(1);
            }
            String content = (prefix + (body == null ? "" : body.trim())).trim();
            if (!isWorthKeeping(body, content)) {
                continue;
            }
            String normalized = content.length() > 200 ? content.substring(0, 200) : content;
            boolean duplicated = result.stream().anyMatch(c -> c.content().equals(normalized));
            if (!duplicated) {
                result.add(new Candidate(category, normalized, importance, reason));
            }
        }
    }

    private boolean isWorthKeeping(String body, String content) {
        if (body == null) {
            return false;
        }
        String trimmed = body.trim();
        // 太短（「我喜欢的」这种残句）或纯语气词不保留
        if (trimmed.length() < 2 || STOP_CONTENT.contains(trimmed)) {
            return false;
        }
        for (String marker : TRANSIENT_MARKERS) {
            if (trimmed.contains(marker)) {
                return false;
            }
        }
        return content.length() >= 4;
    }

    /**
     * 从对话里抽取并写入记忆。返回本次新增/跳过的条数。
     *
     * @param userText    用户原话
     * @param sourceRef   来源标识（会话 id 或任务 id）
     * @param sourceLabel 来源展示名（通常为会话标题）
     */
    @Transactional
    public Map<String, Object> capture(String userText, String sourceRef, String sourceLabel) {
        Map<String, Object> result = new LinkedHashMap<>();
        OmniProperties.Memory config = properties.getMemory();
        if (!config.isEnabled() || !config.isAutoCapture()) {
            result.put("created", 0);
            result.put("skipped", 0);
            result.put("reason", config.isEnabled() ? "自动抽取已关闭" : "记忆系统已关闭");
            return result;
        }
        String tenantId = tenantScope.currentTenantId();
        String userId = currentActorId();
        String versionId = resolveVersionId(userId, tenantId);
        if (versionId == null) {
            result.put("created", 0);
            result.put("skipped", 0);
            result.put("reason", "没有可用的记忆版本");
            return result;
        }

        List<Candidate> candidates = extract(userText);
        int created = 0;
        int skipped = 0;
        List<Map<String, Object>> items = new ArrayList<>();
        for (Candidate candidate : candidates) {
            String content = candidate.content();
            String contentHash = MemoryService.hashOf(content);
            if (itemRepository.findByVersionIdAndContentHash(versionId, contentHash).isPresent()) {
                skipped++;
                continue;
            }
            if (itemRepository.countByUserIdAndTenantId(userId, tenantId)
                    >= config.getMaxItemsPerUser()) {
                skipped++;
                continue;
            }
            MemoryItemEntity item = new MemoryItemEntity();
            item.setId(Ids.next("mem"));
            item.setVersionId(versionId);
            item.setUserId(userId);
            item.setTenantId(tenantId);
            item.setCategory(candidate.category());
            item.setContent(content);
            item.setContentHash(contentHash);
            item.setKeywords(String.join(" ", ranker.tokenize(content)));
            item.setSource("auto");
            item.setSourceRef(sourceRef);
            item.setSourceLabel(sourceLabel);
            // 待确认模式下不直接生效：模型/规则猜的东西必须在用户眼皮底下过一遍
            item.setStatus(config.isRequireConfirm() ? "pending" : "active");
            item.setImportance(candidate.importance());
            item.setEnabled(true);
            item.setCreatedAt(LocalDateTime.now());
            item.setUpdatedAt(LocalDateTime.now());
            itemRepository.save(item);
            created++;
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", item.getId());
            view.put("content", item.getContent());
            view.put("category", item.getCategory());
            view.put("status", item.getStatus());
            view.put("reason", candidate.reason());
            items.add(view);
        }
        if (created > 0) {
            auditService.success("memory.capture", userId, "memory-item", "自动抽取 " + created + " 条");
        }
        result.put("created", created);
        result.put("skipped", skipped);
        result.put("requireConfirm", config.isRequireConfirm());
        result.put("items", items);
        return result;
    }

    private String resolveVersionId(String userId, String tenantId) {
        return versionRepository.findByUserIdAndTenantIdAndActiveTrue(userId, tenantId)
                .map(MemoryVersionEntity::getId)
                .orElseGet(() -> versionRepository
                        .findByUserIdAndTenantIdOrderByBuiltinDescCreatedAtAsc(userId, tenantId).stream()
                        .findFirst().map(MemoryVersionEntity::getId).orElse(null));
    }

    private String currentActorId() {
        String actor = ActorContext.get();
        return actor == null || actor.isBlank() ? "anonymous" : actor;
    }

    /** 供接口层回显可选的记忆类型（顺序与前端下拉一致） */
    public List<String> categories() {
        return List.of("preference", "background", "conclusion", "instruction");
    }
}
