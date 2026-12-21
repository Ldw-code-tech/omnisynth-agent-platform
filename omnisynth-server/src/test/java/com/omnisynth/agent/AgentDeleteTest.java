package com.omnisynth.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.eval.RegressionGate;
import com.omnisynth.square.SubscriptionService;
import com.omnisynth.audit.AuditService;
import com.omnisynth.approval.ApprovalService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 智能体删除权限单测。
 *
 * <p>「复制为草稿」会把责任人置为复制者，因此责任人即创建人。
 * 删除必须同时满足两条：本人创建 + 草稿/已下线，缺一即拒绝，
 * 防止创建中心里误删他人的草稿或已上线资产。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AgentDeleteTest {

    @Mock
    private AgentRepository agentRepository;
    @Mock
    private AgentFavoriteRepository favoriteRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private ApprovalService approvalService;
    @Mock
    private com.omnisynth.common.TenantScope tenantScope;
    @Mock
    private SubscriptionService subscriptionService;
    @Mock
    private RegressionGate regressionGate;

    private AgentService service;

    @BeforeEach
    void setUp() {
        service = new AgentService(agentRepository, favoriteRepository, auditService, new ObjectMapper(),
                approvalService, tenantScope, subscriptionService, regressionGate);
        ActorContext.set("刘东");
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private AgentEntity agent(String owner, String status) {
        AgentEntity entity = new AgentEntity();
        entity.setId("agent-1");
        entity.setName("周报撰写助手 副本");
        entity.setOwner(owner);
        entity.setStatus(status);
        entity.setTenantId("t-1");
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(entity));
        return entity;
    }

    @Test
    void creatorCanDeleteOwnDraft() {
        AgentEntity entity = agent("刘东", "草稿");

        service.delete("agent-1");

        verify(favoriteRepository).deleteByAgentId("agent-1");
        verify(agentRepository).delete(entity);
        verify(auditService).success(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void creatorCanDeleteOfflineAgent() {
        AgentEntity entity = agent("刘东", "已下线");

        service.delete("agent-1");

        verify(agentRepository).delete(entity);
    }

    @Test
    void otherOwnerCannotDeleteDraft() {
        agent("张三", "草稿");

        BizException error = assertThrows(BizException.class, () -> service.delete("agent-1"));

        assertEquals(409, error.getCode());
        assertEquals("仅创建人可删除该智能体（责任人：张三）", error.getMessage());
        verify(agentRepository, never()).delete(any());
    }

    @Test
    void onlineAgentCannotBeDeletedEvenByCreator() {
        agent("刘东", "已上线");

        BizException error = assertThrows(BizException.class, () -> service.delete("agent-1"));

        assertEquals(409, error.getCode());
        assertEquals("仅草稿或已下线智能体可删除，请先下线", error.getMessage());
        verify(agentRepository, never()).delete(any());
    }

    @Test
    void missingAgentRaisesNotFound() {
        when(agentRepository.findById("absent")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> service.delete("absent"));

        assertEquals(404, error.getCode());
    }
}
