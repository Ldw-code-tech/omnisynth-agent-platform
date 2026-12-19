package com.omnisynth.square;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.developer.DevAppEntity;
import com.omnisynth.developer.DevAppRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 试用额度单测（T-M12-07）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SquareTrialServiceTest {

    @Mock
    private SquareTrialRepository trialRepository;
    @Mock
    private DevAppRepository appRepository;
    @Mock
    private SquareSubjectResolver subjectResolver;
    @Mock
    private AuditService auditService;

    @InjectMocks
    private SquareTrialService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("张三");
        when(subjectResolver.normalizeType(anyString())).thenAnswer(inv -> inv.getArgument(0));
        when(subjectResolver.require("AGENT", "a1"))
                .thenReturn(new SquareSubjectResolver.SubjectInfo("AGENT", "a1", "合同助手", "法务", "李四"));
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private DevAppEntity app(int trialCalls, long trialTokens) {
        DevAppEntity app = new DevAppEntity();
        app.setId("app1");
        app.setOwner("李四");
        app.setTrialCalls(trialCalls);
        app.setTrialTokens(trialTokens);
        app.setUpdatedAt(LocalDateTime.now());
        return app;
    }

    private SquareTrialEntity usage(int usedCalls, long usedTokens) {
        SquareTrialEntity entity = new SquareTrialEntity();
        entity.setId("tri1");
        entity.setSubjectType("AGENT");
        entity.setSubjectId("a1");
        entity.setOwner("张三");
        entity.setUsedCount(usedCalls);
        entity.setUsedTokens(usedTokens);
        return entity;
    }

    @Test
    void quotaShouldBeUnlimitedWhenAppHasZeroLimit() {
        when(appRepository.findByOwnerOrderByUpdatedAtDesc("李四")).thenReturn(List.of(app(0, 0)));
        when(trialRepository.findBySubjectTypeAndSubjectIdAndOwner("AGENT", "a1", "张三"))
                .thenReturn(Optional.of(usage(9, 100)));

        SquareDtos.TrialQuota quota = service.quota("AGENT", "a1", null);

        assertEquals(0, quota.limitCalls());
        assertFalse(quota.exhausted());
    }

    @Test
    void quotaShouldBeExhaustedWhenCallsReachLimit() {
        when(appRepository.findByOwnerOrderByUpdatedAtDesc("李四")).thenReturn(List.of(app(3, 0)));
        when(trialRepository.findBySubjectTypeAndSubjectIdAndOwner("AGENT", "a1", "张三"))
                .thenReturn(Optional.of(usage(3, 0)));

        assertTrue(service.quota("AGENT", "a1", null).exhausted());
    }

    @Test
    void consumeShouldRejectWhenExhausted() {
        when(appRepository.findByOwnerOrderByUpdatedAtDesc("李四")).thenReturn(List.of(app(1, 0)));
        when(trialRepository.findBySubjectTypeAndSubjectIdAndOwner("AGENT", "a1", "张三"))
                .thenReturn(Optional.of(usage(1, 0)));

        assertThrows(BizException.class, () -> service.consume("AGENT", "a1", null, 10));
        verify(trialRepository, never()).save(any());
    }

    @Test
    void consumeShouldAccumulateUsage() {
        when(appRepository.findByOwnerOrderByUpdatedAtDesc("李四")).thenReturn(List.of(app(5, 1000)));
        SquareTrialEntity existing = usage(1, 100);
        when(trialRepository.findBySubjectTypeAndSubjectIdAndOwner("AGENT", "a1", "张三"))
                .thenReturn(Optional.of(existing));

        SquareDtos.TrialQuota quota = service.consume("AGENT", "a1", null, 50);

        assertEquals(2, quota.usedCalls());
        assertEquals(150, quota.usedTokens());
        verify(trialRepository).save(existing);
    }

    @Test
    void consumeShouldCreateUsageOnFirstCall() {
        when(appRepository.findByOwnerOrderByUpdatedAtDesc("李四")).thenReturn(List.of(app(5, 0)));
        when(trialRepository.findBySubjectTypeAndSubjectIdAndOwner("AGENT", "a1", "张三"))
                .thenReturn(Optional.empty());

        // 首次查询无记录 -> 未超额；保存后再次查询返回已用量
        SquareDtos.TrialQuota quota = service.consume("AGENT", "a1", null, 0);

        assertEquals(0, quota.usedCalls());
        verify(trialRepository).save(any(SquareTrialEntity.class));
        verify(auditService).success(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void consumeShouldRejectAppNotOwnedByDeveloper() {
        DevAppEntity other = app(5, 0);
        other.setOwner("王五");
        when(appRepository.findById("app1")).thenReturn(Optional.of(other));

        assertThrows(BizException.class, () -> service.consume("AGENT", "a1", "app1", 0));
    }
}
