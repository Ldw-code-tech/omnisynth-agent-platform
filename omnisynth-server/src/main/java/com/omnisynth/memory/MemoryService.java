package com.omnisynth.memory;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.audit.AuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 记忆系统主流程（M4）。
 *
 * <p>三条主线：
 * 1) 读取注入（T-M4-02）：{@link #composeContext} 返回要拼进系统提示词的记忆文本；
 * 2) 人工维护（T-M4-01）：记忆与版本的增删改查；
 * 3) 遗忘与清理（T-M4-06）：衰减打分 + 可遗忘标记 + 一键清理。</p>
 */
@Service
public class MemoryService {

    private static final List<String> CATEGORIES = List.of("preference", "background", "conclusion", "instruction");

    private final MemoryVersionRepository versionRepository;
    private final MemoryItemRepository itemRepository;
    private final MemoryRanker ranker;
    private final OmniProperties properties;
    private final TenantScope tenantScope;
    private final AuditService auditService;

    public MemoryService(MemoryVersionRepository versionRepository, MemoryItemRepository itemRepository,
                         MemoryRanker ranker, OmniProperties properties, TenantScope tenantScope,
                         AuditService auditService) {
        this.versionRepository = versionRepository;
        this.itemRepository = itemRepository;
        this.ranker = ranker;
        this.properties = properties;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
    }

    // ==================== 版本 ====================

    /** 记忆版本列表；没有任何版本时惰性创建内置默认版本，保证页面开箱有可用版本 */
    public List<Map<String, Object>> listVersions() {
        String tenantId = tenantScope.currentTenantId();
        String userId = currentUserId();
        List<MemoryVersionEntity> versions =
                versionRepository.findByUserIdAndTenantIdOrderByBuiltinDescCreatedAtAsc(userId, tenantId);
        boolean activeExists = versions.stream().anyMatch(MemoryVersionEntity::isActive);
        if (versions.isEmpty()) {
            MemoryVersionEntity created = createVersionEntity(userId, tenantId, "默认记忆", true, true);
            created.setActive(true);
            versions = List.of(versionRepository.save(created));
            activeExists = true;
        } else if (!activeExists) {
            // 历史数据或异常删除导致没有 active：把内置版本扶正，避免注入链路永远空
            MemoryVersionEntity fallback = versions.get(0);
            fallback.setActive(true);
            versionRepository.save(fallback);
            activeExists = true;
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (MemoryVersionEntity version : versions) {
            result.add(toVersionView(version));
        }
        return result;
    }

    @Transactional
    public Map<String, Object> createVersion(String name, String description) {
        String tenantId = tenantScope.currentTenantId();
        String userId = currentUserId();
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            throw BizException.badRequest("记忆版本名称不能为空");
        }
        if (versionRepository.findByUserIdAndTenantIdOrderByBuiltinDescCreatedAtAsc(userId, tenantId).size()
                >= 10) {
            throw BizException.badRequest("记忆版本最多 10 套，请先删除不用的版本");
        }
        MemoryVersionEntity created = createVersionEntity(userId, tenantId, trimmed, false, false);
        versionRepository.save(created);
        auditService.success("memory.version.create", created.getId(), "memory-version", trimmed);
        return toVersionView(created);
    }

    @Transactional
    public Map<String, Object> renameVersion(String id, String name, String description) {
        MemoryVersionEntity version = requireVersion(id);
        if (name != null && !name.isBlank()) {
            version.setName(name.trim());
        }
        version.setDescription(description);
        version.setUpdatedAt(LocalDateTime.now());
        versionRepository.save(version);
        return toVersionView(version);
    }

    /** 切换当前生效的记忆版本：同一用户只能有一套 active */
    @Transactional
    public Map<String, Object> activateVersion(String id) {
        MemoryVersionEntity target = requireVersion(id);
        List<MemoryVersionEntity> all =
                versionRepository.findByUserIdAndTenantIdAndActiveTrueOrderByBuiltinDescCreatedAtAsc(
                        target.getUserId(), target.getTenantId());
        for (MemoryVersionEntity version : all) {
            if (!version.getId().equals(target.getId())) {
                version.setActive(false);
                versionRepository.save(version);
            }
        }
        target.setActive(true);
        target.setUpdatedAt(LocalDateTime.now());
        versionRepository.save(target);
        auditService.success("memory.version.activate", target.getId(), "memory-version", target.getName());
        return toVersionView(target);
    }

    /** 删除版本：连带删除其中的记忆条目；内置版本与正在生效的版本不允许删除 */
    @Transactional
    public void deleteVersion(String id) {
        MemoryVersionEntity version = requireVersion(id);
        if (version.isBuiltin()) {
            throw BizException.badRequest("内置记忆版本不可删除，可重命名后继续使用");
        }
        if (version.isActive()) {
            throw BizException.conflict("该版本正在生效，请先切换到其他版本再删除");
        }
        for (MemoryItemEntity item : itemRepository.findByVersionId(version.getId())) {
            itemRepository.delete(item);
        }
        versionRepository.delete(version);
        auditService.success("memory.version.delete", version.getId(), "memory-version", version.getName());
    }

    // ==================== 记忆条目 ====================

    /** 记忆列表：status 为空时返回全部；keyword 为空时不过滤 */
    public List<Map<String, Object>> listItems(String versionId, String status, String keyword) {
        String tenantId = tenantScope.currentTenantId();
        String resolvedVersionId = versionId;
        if (resolvedVersionId == null || resolvedVersionId.isBlank()) {
            resolvedVersionId = activeVersionId();
        }
        if (resolvedVersionId == null) {
            return new ArrayList<>();
        }
        List<MemoryItemEntity> items = (status == null || status.isBlank())
                ? itemRepository.findByVersionIdAndTenantIdOrderByImportanceDescCreatedAtAsc(resolvedVersionId,
                        tenantId)
                : itemRepository.findByVersionIdAndTenantIdAndStatusOrderByImportanceDescCreatedAtAsc(
                        resolvedVersionId, tenantId, status);
        List<Map<String, Object>> result = new ArrayList<>();
        String needle = keyword == null ? "" : keyword.trim().toLowerCase();
        for (MemoryItemEntity item : items) {
            if (!needle.isEmpty() && !item.getContent().toLowerCase().contains(needle)) {
                continue;
            }
            result.add(toItemView(item));
        }
        return result;
    }

    @Transactional
    public Map<String, Object> createItem(String versionId, String category, String content, double importance) {
        if (!properties.getMemory().isEnabled()) {
            throw BizException.badRequest("记忆系统已关闭，请先在配置中开启 omnisynth.memory.enabled");
        }
        String tenantId = tenantScope.currentTenantId();
        String userId = currentUserId();
        String resolvedVersionId = versionId == null || versionId.isBlank() ? activeVersionId() : versionId;
        MemoryVersionEntity version = requireVersion(resolvedVersionId);
        String text = normalizeContent(content);
        if (itemRepository.findByVersionIdAndContentHash(version.getId(), hashOf(text)).isPresent()) {
            throw BizException.conflict("该记忆已存在");
        }
        if (itemRepository.countByUserIdAndTenantId(userId, tenantId) >= properties.getMemory().getMaxItemsPerUser()) {
            throw BizException.badRequest("记忆条数已达上限 " + properties.getMemory().getMaxItemsPerUser()
                    + " 条，请先清理低价值记忆");
        }
        MemoryItemEntity item = new MemoryItemEntity();
        item.setId(Ids.next("mem"));
        item.setVersionId(version.getId());
        item.setUserId(userId);
        item.setTenantId(tenantId);
        item.setCategory(normalizeCategory(category));
        item.setContent(text);
        item.setContentHash(hashOf(text));
        item.setKeywords(String.join(" ", ranker.tokenize(text)));
        item.setSource("manual");
        item.setStatus("active");
        item.setImportance(clampImportance(importance));
        item.setEnabled(true);
        item.setCreatedAt(LocalDateTime.now());
        item.setUpdatedAt(LocalDateTime.now());
        itemRepository.save(item);
        auditService.success("memory.item.create", item.getId(), "memory-item", text);
        return toItemView(item);
    }

    @Transactional
    public Map<String, Object> updateItem(String id, String category, String content, Double importance,
                                          Boolean enabled) {
        MemoryItemEntity item = requireItem(id);
        if (content != null) {
            String text = normalizeContent(content);
            item.setContent(text);
            item.setContentHash(hashOf(text));
            item.setKeywords(String.join(" ", ranker.tokenize(text)));
        }
        if (category != null && !category.isBlank()) {
            item.setCategory(normalizeCategory(category));
        }
        if (importance != null) {
            item.setImportance(clampImportance(importance));
        }
        if (enabled != null) {
            item.setEnabled(enabled);
        }
        item.setUpdatedAt(LocalDateTime.now());
        itemRepository.save(item);
        return toItemView(item);
    }

    @Transactional
    public void deleteItem(String id) {
        MemoryItemEntity item = requireItem(id);
        itemRepository.delete(item);
        auditService.success("memory.item.delete", item.getId(), "memory-item", item.getContent());
    }

    /** 采纳一条待确认记忆：status 置为 active，并可按用户意见顺带修改正文 */
    @Transactional
    public Map<String, Object> confirmItem(String id, String content) {
        MemoryItemEntity item = requireItem(id);
        if (content != null && !content.isBlank()) {
            String text = normalizeContent(content);
            item.setContent(text);
            item.setContentHash(hashOf(text));
            item.setKeywords(String.join(" ", ranker.tokenize(text)));
        }
        item.setStatus("active");
        item.setUpdatedAt(LocalDateTime.now());
        itemRepository.save(item);
        return toItemView(item);
    }

    /** 批量采纳 / 批量忽略待确认记忆 */
    @Transactional
    public Map<String, Object> batchConfirm(List<String> ids, boolean accept) {
        int changed = 0;
        if (ids != null) {
            for (String id : ids) {
                MemoryItemEntity item = itemRepository.findByIdAndTenantId(id, tenantScope.currentTenantId())
                        .orElse(null);
                if (item == null || !"pending".equals(item.getStatus())) {
                    continue;
                }
                if (accept) {
                    item.setStatus("active");
                } else {
                    // 忽略 = 直接删除，避免待确认队列越积越多
                    itemRepository.delete(item);
                    changed++;
                    continue;
                }
                item.setUpdatedAt(LocalDateTime.now());
                itemRepository.save(item);
                changed++;
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("changed", changed);
        return result;
    }

    // ==================== 注入 ====================

    /**
     * 组装注入文本。返回空串表示「不注入」，调用方据此完全跳过拼接。
     *
     * @param query 本次用户问题，用于相关度打分
     */
    public String composeContext(String query) {
        OmniProperties.Memory config = properties.getMemory();
        if (!config.isEnabled()) {
            return "";
        }
        String versionId = activeVersionId();
        if (versionId == null) {
            return "";
        }
        List<MemoryItemEntity> candidates = itemRepository
                .findByVersionIdAndTenantIdAndStatusOrderByImportanceDescCreatedAtAsc(
                        versionId, tenantScope.currentTenantId(), "active");
        List<MemoryItemEntity> picked = ranker.pick(candidates, query, config.getRelevanceThreshold(),
                config.getInjectTopK(), config.getInjectCharBudget());
        if (picked.isEmpty()) {
            return "";
        }
        touch(picked);
        return ranker.render(picked);
    }

    /** 注入后更新命中计数：遗忘机制据此判断「还在被用到」 */
    @Transactional
    public void touch(List<MemoryItemEntity> items) {
        LocalDateTime now = LocalDateTime.now();
        for (MemoryItemEntity item : items) {
            item.setHitCount(item.getHitCount() + 1);
            item.setLastHitAt(now);
            itemRepository.save(item);
        }
    }

    // ==================== 遗忘与统计 ====================

    /**
     * 遗忘扫描：把「长期未命中且重要度低」的记忆标记为 stale（可清理候选），
     * 但不直接删除——删除由用户在记忆页确认，避免悄悄丢掉用户数据。
     */
    @Transactional
    public Map<String, Object> scanStale() {
        OmniProperties.Memory config = properties.getMemory();
        String tenantId = tenantScope.currentTenantId();
        String userId = currentUserId();
        LocalDateTime deadline = LocalDateTime.now().minusDays(config.getDecayDays());
        int marked = 0;
        for (MemoryItemEntity item : itemRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(userId, tenantId)) {
            if (item.isStale() || item.getImportance() > config.getForgetThreshold()) {
                continue;
            }
            LocalDateTime last = item.getLastHitAt() != null ? item.getLastHitAt() : item.getCreatedAt();
            // pending 待确认不参与衰减：用户还没看见就不该被清理
            if (!"active".equals(item.getStatus()) || last == null || last.isAfter(deadline)) {
                continue;
            }
            item.setStale(true);
            item.setUpdatedAt(LocalDateTime.now());
            itemRepository.save(item);
            marked++;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("marked", marked);
        return result;
    }

    /** 一键清理所有可遗忘记忆 */
    @Transactional
    public Map<String, Object> purgeStale() {
        String tenantId = tenantScope.currentTenantId();
        String userId = currentUserId();
        int removed = 0;
        for (MemoryItemEntity item : itemRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(userId, tenantId)) {
            if (item.isStale()) {
                itemRepository.delete(item);
                removed++;
            }
        }
        auditService.success("memory.purge", userId, "memory-item", "清理可遗忘记忆 " + removed + " 条");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("removed", removed);
        return result;
    }

    /** 记忆总览：给设置页/记忆页顶部展示 */
    public Map<String, Object> stats() {
        String tenantId = tenantScope.currentTenantId();
        String userId = currentUserId();
        List<MemoryItemEntity> all = itemRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(userId, tenantId);
        int active = 0;
        int pending = 0;
        int stale = 0;
        for (MemoryItemEntity item : all) {
            if ("active".equals(item.getStatus())) {
                active++;
            } else if ("pending".equals(item.getStatus())) {
                pending++;
            }
            if (item.isStale()) {
                stale++;
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", all.size());
        result.put("active", active);
        result.put("pending", pending);
        result.put("stale", stale);
        result.put("maxItems", properties.getMemory().getMaxItemsPerUser());
        result.put("enabled", properties.getMemory().isEnabled());
        result.put("autoCapture", properties.getMemory().isAutoCapture());
        result.put("requireConfirm", properties.getMemory().isRequireConfirm());
        result.put("decayDays", properties.getMemory().getDecayDays());
        return result;
    }

    // ==================== 内部 ====================

    /** 当前生效版本 id；没有版本时返回 null（注入链路直接跳过） */
    String activeVersionId() {
        String tenantId = tenantScope.currentTenantId();
        MemoryVersionEntity active =
                versionRepository.findByUserIdAndTenantIdAndActiveTrue(currentUserId(), tenantId).orElse(null);
        if (active != null) {
            return active.getId();
        }
        // 没有显式激活的版本时按列表首项兜底（内置版本排在最前）
        List<MemoryVersionEntity> versions =
                versionRepository.findByUserIdAndTenantIdOrderByBuiltinDescCreatedAtAsc(currentUserId(), tenantId);
        return versions.isEmpty() ? null : versions.get(0).getId();
    }

    private MemoryVersionEntity requireVersion(String id) {
        if (id == null || id.isBlank()) {
            throw BizException.badRequest("记忆版本不存在，请先创建记忆版本");
        }
        return versionRepository.findByIdAndTenantId(id, tenantScope.currentTenantId())
                .orElseThrow(() -> BizException.notFound("记忆版本不存在"));
    }

    private MemoryItemEntity requireItem(String id) {
        return itemRepository.findByIdAndTenantId(id, tenantScope.currentTenantId())
                .orElseThrow(() -> BizException.notFound("记忆不存在"));
    }

    private MemoryVersionEntity createVersionEntity(String userId, String tenantId, String name,
                                                    boolean builtin, boolean active) {
        MemoryVersionEntity version = new MemoryVersionEntity();
        version.setId(Ids.next("mv"));
        version.setUserId(userId);
        version.setTenantId(tenantId);
        version.setName(name);
        version.setBuiltin(builtin);
        version.setActive(active);
        version.setCreatedAt(LocalDateTime.now());
        version.setUpdatedAt(LocalDateTime.now());
        return version;
    }

    private String currentUserId() {
        // 记忆按用户强隔离：取不到具体用户时落到 anonymous，避免不同匿名会话互相污染
        String actor = ActorContext.get();
        return actor == null || actor.isBlank() ? "anonymous" : actor;
    }

    private String normalizeContent(String content) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            throw BizException.badRequest("记忆内容不能为空");
        }
        if (text.length() > 1000) {
            throw BizException.badRequest("记忆内容不能超过 1000 字");
        }
        return text;
    }

    /**
     * 正文去重键：SHA-256 十六进制。
     *
     * <p>MySQL utf8mb4 单列索引上限 3072 字节，而 content 最长 1000 字（约 4000 字节），
     * 无法直接对 content 建唯一索引；用定长摘要参与唯一键，既能跨库通用，也能保持去重语义。</p>
     */
    static String hashOf(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private String normalizeCategory(String category) {        if (category == null || category.isBlank()) {
            return "preference";
        }
        String value = category.trim().toLowerCase();
        if (!CATEGORIES.contains(value)) {
            throw BizException.badRequest("记忆类型不支持：" + category);
        }
        return value;
    }

    private double clampImportance(double importance) {
        if (Double.isNaN(importance)) {
            return 0.5;
        }
        return Math.max(0, Math.min(1, importance));
    }

    private Map<String, Object> toVersionView(MemoryVersionEntity version) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", version.getId());
        view.put("name", version.getName());
        view.put("description", version.getDescription() == null ? "" : version.getDescription());
        view.put("active", version.isActive());
        view.put("builtin", version.isBuiltin());
        view.put("itemCount", itemRepository.findByVersionId(version.getId()).size());
        view.put("updatedAt", version.getUpdatedAt() == null ? "" : version.getUpdatedAt().toString());
        return view;
    }

    private Map<String, Object> toItemView(MemoryItemEntity item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", item.getId());
        view.put("versionId", item.getVersionId());
        view.put("category", item.getCategory());
        view.put("content", item.getContent());
        view.put("source", item.getSource());
        view.put("sourceRef", item.getSourceRef() == null ? "" : item.getSourceRef());
        view.put("sourceLabel", item.getSourceLabel() == null ? "" : item.getSourceLabel());
        view.put("status", item.getStatus());
        view.put("importance", item.getImportance());
        view.put("hitCount", item.getHitCount());
        view.put("enabled", item.isEnabled());
        view.put("stale", item.isStale());
        view.put("lastHitAt", item.getLastHitAt() == null ? "" : item.getLastHitAt().toString());
        view.put("createdAt", item.getCreatedAt() == null ? "" : item.getCreatedAt().toString());
        return view;
    }
}
