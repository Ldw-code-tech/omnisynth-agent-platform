package com.omnisynth.memory;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 记忆系统主流程：版本隔离、待确认、注入拼装、遗忘标记。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MemoryServiceTest {

    @Mock
    private MemoryVersionRepository versionRepository;
    @Mock
    private MemoryItemRepository itemRepository;
    @Mock
    private TenantScope tenantScope;
    @Mock
    private AuditService auditService;

    private OmniProperties properties;
    private MemoryService service;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        service = new MemoryService(versionRepository, itemRepository, new MemoryRanker(), properties,
                tenantScope, auditService);
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(itemRepository.findByVersionId(anyString())).thenReturn(new ArrayList<>());
        when(itemRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(versionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private MemoryVersionEntity version(String id, boolean active, boolean builtin) {
        MemoryVersionEntity entity = new MemoryVersionEntity();
        entity.setId(id);
        entity.setUserId("anonymous");
        entity.setTenantId("t-1");
        entity.setName("默认记忆");
        entity.setActive(active);
        entity.setBuiltin(builtin);
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }

    private MemoryItemEntity item(String id, String content, String status) {
        MemoryItemEntity entity = new MemoryItemEntity();
        entity.setId(id);
        entity.setVersionId("mv-1");
        entity.setUserId("anonymous");
        entity.setTenantId("t-1");
        entity.setContent(content);
        entity.setCategory("preference");
        entity.setStatus(status);
        entity.setImportance(0.8);
        entity.setEnabled(true);
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }

    @Test
    void listVersionsCreatesBuiltinOnFirstVisit() {
        when(versionRepository.findByUserIdAndTenantIdOrderByBuiltinDescCreatedAtAsc(anyString(), anyString()))
                .thenReturn(new ArrayList<>());

        List<Map<String, Object>> versions = service.listVersions();

        assertEquals(1, versions.size());
        assertEquals(true, versions.get(0).get("active"));
        assertEquals(true, versions.get(0).get("builtin"));
        verify(versionRepository).save(any());
    }

    @Test
    void deleteBuiltinVersionIsRejected() {
        when(versionRepository.findByIdAndTenantId("mv-1", "t-1"))
                .thenReturn(Optional.of(version("mv-1", false, true)));

        BizException e = assertThrows(BizException.class, () -> service.deleteVersion("mv-1"));

        assertTrue(e.getMessage().contains("内置"));
        verify(versionRepository, never()).delete(any());
    }

    @Test
    void deleteActiveVersionIsRejected() {
        when(versionRepository.findByIdAndTenantId("mv-2", "t-1"))
                .thenReturn(Optional.of(version("mv-2", true, false)));

        BizException e = assertThrows(BizException.class, () -> service.deleteVersion("mv-2"));

        assertEquals(409, e.getCode());
        assertTrue(e.getMessage().contains("正在生效"));
    }

    @Test
    void activateVersionDeactivatesOthers() {
        MemoryVersionEntity target = version("mv-2", false, false);
        MemoryVersionEntity current = version("mv-1", true, true);
        when(versionRepository.findByIdAndTenantId("mv-2", "t-1")).thenReturn(Optional.of(target));
        when(versionRepository.findByUserIdAndTenantIdAndActiveTrueOrderByBuiltinDescCreatedAtAsc(
                "anonymous", "t-1")).thenReturn(List.of(current));

        service.activateVersion("mv-2");

        assertEquals(false, current.isActive());
        assertTrue(target.isActive());
    }

    @Test
    void createItemRejectsDuplicateContent() {
        when(versionRepository.findByIdAndTenantId("mv-1", "t-1"))
                .thenReturn(Optional.of(version("mv-1", true, true)));
        when(itemRepository.findByVersionIdAndContentHash(anyString(), anyString()))
                .thenReturn(Optional.of(item("mem-1", "我偏好表格", "active")));

        BizException e = assertThrows(BizException.class,
                () -> service.createItem("mv-1", "preference", "我偏好表格", 0.5));

        assertEquals(409, e.getCode());
    }

    @Test
    void createItemValidatesCategoryAndContent() {
        when(versionRepository.findByIdAndTenantId("mv-1", "t-1"))
                .thenReturn(Optional.of(version("mv-1", true, true)));

        BizException badCategory = assertThrows(BizException.class,
                () -> service.createItem("mv-1", "unknown", "我偏好表格", 0.5));
        BizException blank = assertThrows(BizException.class,
                () -> service.createItem("mv-1", "preference", "  ", 0.5));

        assertEquals(400, badCategory.getCode());
        assertEquals(400, blank.getCode());
    }

    @Test
    void createItemClampsImportanceAndNormalizesCategory() {
        when(versionRepository.findByIdAndTenantId("mv-1", "t-1"))
                .thenReturn(Optional.of(version("mv-1", true, true)));
        when(itemRepository.findByVersionIdAndContentHash(anyString(), anyString())).thenReturn(Optional.empty());
        when(itemRepository.countByUserIdAndTenantId(anyString(), anyString())).thenReturn(0L);

        Map<String, Object> created = service.createItem("mv-1", "PREFERENCE", "我偏好表格展示", 5);

        assertEquals(1.0, created.get("importance"));
        assertEquals("preference", created.get("category"));
        assertEquals("manual", created.get("source"));
        assertTrue(String.valueOf(created.get("id")).startsWith("mem"));
    }

    @Test
    void createItemRejectsWhenLimitReached() {
        when(versionRepository.findByIdAndTenantId("mv-1", "t-1"))
                .thenReturn(Optional.of(version("mv-1", true, true)));
        when(itemRepository.findByVersionIdAndContentHash(anyString(), anyString())).thenReturn(Optional.empty());
        when(itemRepository.countByUserIdAndTenantId(anyString(), anyString())).thenReturn(200L);

        BizException e = assertThrows(BizException.class,
                () -> service.createItem("mv-1", "preference", "我偏好深色主题", 0.5));

        assertTrue(e.getMessage().contains("上限"));
    }

    @Test
    void createItemRejectedWhenMemoryDisabled() {
        properties.getMemory().setEnabled(false);

        BizException e = assertThrows(BizException.class,
                () -> service.createItem("mv-1", "preference", "我偏好深色主题", 0.5));

        assertTrue(e.getMessage().contains("已关闭"));
    }

    @Test
    void composeContextReturnsEmptyWhenDisabled() {
        properties.getMemory().setEnabled(false);

        assertEquals("", service.composeContext("随便问问"));
    }

    @Test
    void composeContextReturnsEmptyWithoutVersion() {
        when(versionRepository.findByUserIdAndTenantIdAndActiveTrue(anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(versionRepository.findByUserIdAndTenantIdOrderByBuiltinDescCreatedAtAsc(anyString(), anyString()))
                .thenReturn(new ArrayList<>());

        assertEquals("", service.composeContext("帮我写代码"));
    }

    @Test
    void composeContextRendersAndTouchesHits() {
        when(versionRepository.findByUserIdAndTenantIdAndActiveTrue(anyString(), anyString()))
                .thenReturn(Optional.of(version("mv-1", true, true)));
        MemoryItemEntity hit = item("mem-1", "我偏好前端用 Vue3 写页面", "active");
        MemoryItemEntity irrelevant = item("mem-2", "我养了一只猫", "active");
        // 分数低于召回阈值，不应被注入也不应累加命中
        irrelevant.setImportance(0.1);
        when(itemRepository.findByVersionIdAndTenantIdAndStatusOrderByImportanceDescCreatedAtAsc(
                eq("mv-1"), eq("t-1"), eq("active"))).thenReturn(List.of(hit, irrelevant));

        String context = service.composeContext("前端页面怎么搭 Vue3");

        assertTrue(context.contains("我偏好前端用 Vue3 写页面"));
        assertTrue(context.contains("【偏好】"));
        assertEquals(1, hit.getHitCount());
        assertNotNull(hit.getLastHitAt());
        assertEquals(0, irrelevant.getHitCount());
    }

    @Test
    void scanStaleMarksOnlyLowValueLongIdleItems() {
        properties.getMemory().setForgetThreshold(0.2);
        properties.getMemory().setDecayDays(90);
        MemoryItemEntity old = item("mem-1", "过期偏好", "active");
        old.setImportance(0.1);
        old.setCreatedAt(LocalDateTime.now().minusDays(200));
        MemoryItemEntity important = item("mem-2", "重要偏好", "active");
        important.setImportance(0.9);
        important.setCreatedAt(LocalDateTime.now().minusDays(200));
        MemoryItemEntity fresh = item("mem-3", "新鲜偏好", "active");
        fresh.setImportance(0.1);
        fresh.setCreatedAt(LocalDateTime.now());
        MemoryItemEntity pending = item("mem-4", "待确认偏好", "pending");
        pending.setImportance(0.1);
        pending.setCreatedAt(LocalDateTime.now().minusDays(200));
        when(itemRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(anyString(), anyString()))
                .thenReturn(List.of(old, important, fresh, pending));

        Map<String, Object> result = service.scanStale();

        assertEquals(1, result.get("marked"));
        assertTrue(old.isStale());
        assertEquals(false, important.isStale());
        assertEquals(false, fresh.isStale());
        // 待确认记忆用户还没看过，不应被遗忘机制清理
        assertEquals(false, pending.isStale());
    }

    @Test
    void purgeStaleRemovesOnlyMarkedItems() {
        MemoryItemEntity stale = item("mem-1", "可遗忘", "active");
        stale.setStale(true);
        MemoryItemEntity keep = item("mem-2", "保留", "active");
        when(itemRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(anyString(), anyString()))
                .thenReturn(List.of(stale, keep));

        Map<String, Object> result = service.purgeStale();

        assertEquals(1, result.get("removed"));
        verify(itemRepository).delete(stale);
        verify(itemRepository, never()).delete(keep);
    }

    @Test
    void batchConfirmIgnoresNonPendingItems() {
        MemoryItemEntity pending = item("mem-1", "候选一", "pending");
        MemoryItemEntity active = item("mem-2", "已生效", "active");
        when(itemRepository.findByIdAndTenantId("mem-1", "t-1")).thenReturn(Optional.of(pending));
        when(itemRepository.findByIdAndTenantId("mem-2", "t-1")).thenReturn(Optional.of(active));

        Map<String, Object> result = service.batchConfirm(List.of("mem-1", "mem-2"), true);

        assertEquals(1, result.get("changed"));
        assertEquals("active", pending.getStatus());
    }

    @Test
    void batchRejectDeletesPendingItems() {
        MemoryItemEntity pending = item("mem-1", "候选一", "pending");
        when(itemRepository.findByIdAndTenantId("mem-1", "t-1")).thenReturn(Optional.of(pending));

        Map<String, Object> result = service.batchConfirm(List.of("mem-1"), false);

        assertEquals(1, result.get("changed"));
        verify(itemRepository).delete(pending);
    }

    @Test
    void statsCountsByStatus() {
        when(itemRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(anyString(), anyString()))
                .thenReturn(List.of(item("mem-1", "a", "active"), item("mem-2", "b", "pending"),
                        item("mem-3", "c", "pending")));

        Map<String, Object> stats = service.stats();

        assertEquals(3, stats.get("total"));
        assertEquals(1, stats.get("active"));
        assertEquals(2, stats.get("pending"));
        assertEquals(200, stats.get("maxItems"));
    }

    @Test
    void updateItemOfAnotherTenantIsNotFound() {
        when(itemRepository.findByIdAndTenantId("mem-x", "t-1")).thenReturn(Optional.empty());

        BizException e = assertThrows(BizException.class,
                () -> service.updateItem("mem-x", null, "新内容", null, null));

        assertEquals(404, e.getCode());
    }
}
