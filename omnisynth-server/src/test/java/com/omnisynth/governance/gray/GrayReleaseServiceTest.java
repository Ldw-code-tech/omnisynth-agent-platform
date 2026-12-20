package com.omnisynth.governance.gray;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 放量策略服务单测（T-M15-01 策略管理 / T-M15-05 全量与回滚 / T-M15-06 变更留痕）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GrayReleaseServiceTest {

    @Mock
    private GrayReleaseRepository releaseRepository;
    @Mock
    private GrayReleaseLogRepository logRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private TenantScope tenantScope;

    private GrayReleaseService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("运营小王");
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(tenantScope.canAccess(any())).thenReturn(true);
        when(releaseRepository.save(any(GrayReleaseEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(logRepository.save(any(GrayReleaseLogEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        service = new GrayReleaseService(releaseRepository, logRepository, agentRepository,
                auditService, tenantScope);
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private AgentEntity agent(String status, String version) {
        AgentEntity entity = new AgentEntity();
        entity.setId("agent-1");
        entity.setName("销售分析助手");
        entity.setStatus(status);
        entity.setVersion(version);
        entity.setOwner("开发者小李");
        entity.setTenantId("t-1");
        return entity;
    }

    private GrayReleaseEntity gray(int ratio) {
        GrayReleaseEntity entity = new GrayReleaseEntity();
        entity.setId("gray-1");
        entity.setTargetType("AGENT");
        entity.setTargetId("agent-1");
        entity.setTargetName("销售分析助手");
        entity.setTenantId("t-1");
        entity.setStatus("灰度中");
        entity.setRatio(ratio);
        entity.setGrayVersion("v2");
        entity.setBaselineVersion("v1");
        entity.setLastAdjustedAt(LocalDateTime.now());
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }

    @Test
    void detailInitializesGrayAtFivePercent() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.empty());
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(agent("灰度中", "v2")));

        GrayDtos.ReleaseView view = service.detail("AGENT", "agent-1");

        assertEquals(5, view.ratio());
        assertEquals("灰度中", view.status());
        assertEquals("v2", view.grayVersion());
    }

    @Test
    void detailInitializesLiveAgentAtFullRatio() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.empty());
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(agent("已上线", "v1")));

        GrayDtos.ReleaseView view = service.detail("AGENT", "agent-1");

        // 存量已上线对象升级后按全量解释，行为不能因为引入灰度而改变
        assertEquals(100, view.ratio());
        assertEquals("已全量", view.status());
    }

    @Test
    void adjustRejectsIllegalRatio() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(gray(5)));

        BizException error = assertThrows(BizException.class,
                () -> service.adjust("AGENT", "agent-1", new GrayDtos.ReleaseRequest(33, null, null, null, "试")));

        assertEquals(400, error.getCode());
        verify(releaseRepository, never()).save(any());
    }

    @Test
    void adjustRejectsNonGrayTarget() {
        GrayReleaseEntity full = gray(100);
        full.setStatus("已全量");
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(full));

        BizException error = assertThrows(BizException.class,
                () -> service.adjust("AGENT", "agent-1", new GrayDtos.ReleaseRequest(20, null, null, null, "试")));

        assertEquals(409, error.getCode());
    }

    @Test
    void adjustKeepsAudienceWhenNotProvided() {
        GrayReleaseEntity entity = gray(5);
        entity.setWhiteUsers("小李");
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(entity));

        GrayDtos.ReleaseView view = service.adjust("AGENT", "agent-1",
                new GrayDtos.ReleaseRequest(20, null, null, null, "放到 20%"));

        assertEquals(20, view.ratio());
        // 只提交比例时不能把已配置的人群白名单清空
        assertEquals(List.of("小李"), view.whiteUsers());
        verify(logRepository).save(any(GrayReleaseLogEntity.class));
        verify(auditService).success(eq("调整灰度放量"), anyString(), anyString(), contains("20%"));
    }

    @Test
    void adjustToZeroRecordsPauseAction() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(gray(20)));

        service.adjust("AGENT", "agent-1", new GrayDtos.ReleaseRequest(0, null, null, null, "先停一下"));

        verify(logRepository).save(org.mockito.ArgumentMatchers.argThat(
                log -> "暂停".equals(log.getAction()) && log.getRatioAfter() == 0));
    }

    @Test
    void fullReleaseRequiresReason() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(gray(50)));

        BizException error = assertThrows(BizException.class,
                () -> service.fullRelease("AGENT", "agent-1", " "));

        assertEquals(400, error.getCode());
    }

    @Test
    void fullReleaseSetsFullStatusAndAudits() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(gray(50)));

        GrayDtos.ReleaseView view = service.fullRelease("AGENT", "agent-1", "观测 3 天无异常");

        assertEquals(100, view.ratio());
        assertEquals("已全量", view.status());
        verify(auditService).success(eq("灰度一键全量"), anyString(), anyString(), contains("观测 3 天无异常"));
    }

    @Test
    void rollbackRequiresReasonAndMovesAgentBackToGray() {
        GrayReleaseEntity entity = gray(50);
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(entity));
        AgentEntity agent = agent("已上线", "v2");
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(agent));

        GrayDtos.ReleaseView view = service.rollback("AGENT", "agent-1", "成功率跌了 8 个点");

        assertEquals(0, view.ratio());
        assertEquals("已回滚", view.status());
        // 回滚只切流量并退回灰度中，配置本身不动
        assertEquals("灰度中", agent.getStatus());
        verify(auditService).success(eq("灰度一键回滚"), anyString(), anyString(), contains("v1"));
    }

    @Test
    void rollbackRejectsMissingReason() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(gray(50)));

        BizException error = assertThrows(BizException.class,
                () -> service.rollback("AGENT", "agent-1", null));

        assertEquals(400, error.getCode());
    }

    @Test
    void rollbackTwiceIsRejected() {
        GrayReleaseEntity entity = gray(0);
        entity.setStatus("已回滚");
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(entity));

        BizException error = assertThrows(BizException.class,
                () -> service.rollback("AGENT", "agent-1", "再回滚一次"));

        assertEquals(409, error.getCode());
    }

    @Test
    void onEnterGrayStartsAtFivePercent() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.empty());

        service.onEnterGray("AGENT", "agent-1", "销售分析助手", "v2", "v1");

        verify(releaseRepository).save(org.mockito.ArgumentMatchers.argThat(
                r -> r.getRatio() == 5 && "灰度中".equals(r.getStatus()) && "v2".equals(r.getGrayVersion())));
    }

    @Test
    void onEnterGrayKeepsExistingRatio() {
        GrayReleaseEntity entity = gray(50);
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(entity));

        service.onEnterGray("AGENT", "agent-1", "销售分析助手", "v3", null);

        // 重新审批不能把已调好的 50% 打回 5%
        assertEquals(50, entity.getRatio());
        assertEquals("v3", entity.getGrayVersion());
        assertEquals("v1", entity.getBaselineVersion());
    }

    @Test
    void unsupportedTargetTypeIsRejected() {
        BizException error = assertThrows(BizException.class, () -> service.detail("SKILL", "skill-1"));

        assertEquals(400, error.getCode());
    }

    @Test
    void listFiltersByTenant() {
        GrayReleaseEntity mine = gray(5);
        GrayReleaseEntity other = gray(5);
        other.setId("gray-2");
        other.setTenantId("t-2");
        when(tenantScope.canAccess("t-2")).thenReturn(false);
        when(releaseRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(mine, other));

        List<GrayDtos.ReleaseView> rows = service.list(null);

        assertEquals(1, rows.size());
        assertEquals("gray-1", rows.get(0).id());
        verify(tenantScope, atLeastOnce()).canAccess(any());
    }

    @Test
    void logsAreMappedWithAudienceSnapshot() {
        GrayReleaseLogEntity log = new GrayReleaseLogEntity();
        log.setId("log-1");
        log.setAction("调档");
        log.setRatioBefore(5);
        log.setRatioAfter(20);
        log.setAudienceBefore("租户=无;角色=无;用户=小李");
        log.setOperator("运营小王");
        log.setCreatedAt(LocalDateTime.now());
        when(logRepository.findByTargetTypeAndTargetIdOrderByCreatedAtDesc("AGENT", "agent-1"))
                .thenReturn(List.of(log));

        List<GrayDtos.LogView> rows = service.logs("AGENT", "agent-1");

        assertEquals(1, rows.size());
        assertEquals(20, rows.get(0).ratioAfter());
        assertTrue(rows.get(0).audienceBefore().get(0).contains("小李"));
    }
}
