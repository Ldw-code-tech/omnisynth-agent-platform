package com.omnisynth.chat;

import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.TenantScope;
import com.omnisynth.governance.GovernanceService;
import com.omnisynth.governance.PromptInjectionDetector;
import com.omnisynth.governance.SensitiveWordFilter;
import com.omnisynth.memory.MemoryExtractor;
import com.omnisynth.memory.MemoryService;
import com.omnisynth.model.ModelRouterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.lang.reflect.Method;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 记忆接入对话链路（T-M4-02 / T-M4-05）：
 * 记忆只能作为增益，任何异常都必须降级为「不注入」；抽取失败不能影响回答。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatServiceMemoryTest {

    @Mock
    private ChatSessionRepository sessionRepository;
    @Mock
    private ChatMessageRepository messageRepository;
    @Mock
    private ModelRouterService modelRouterService;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private Executor chatExecutor;
    @Mock
    private TenantScope tenantScope;
    @Mock
    private GovernanceService governanceService;
    @Mock
    private SensitiveWordFilter sensitiveWordFilter;
    @Mock
    private PromptInjectionDetector promptInjectionDetector;
    @Mock
    private MultimodalComposer composer;
    @Mock
    private ChatAttachmentService attachmentService;
    @Mock
    private AttachmentTextExtractor attachmentTextExtractor;
    @Mock
    private FileRefContextInjector fileRefContextInjector;
    @Mock
    private MemoryService memoryService;
    @Mock
    private MemoryExtractor memoryExtractor;
    @Mock
    private com.omnisynth.prompt.PromptTemplateService promptTemplateService;
    @Mock
    private com.omnisynth.prompt.ExpertMentionResolver expertMentionResolver;
    @Mock
    private com.omnisynth.prompt.ExpertService expertService;

    private ChatService chatService;
    private ChatSessionEntity session;
    private Method promptWithMemory;

    @BeforeEach
    void setUp() throws Exception {
        chatService = new ChatService(sessionRepository, messageRepository, modelRouterService, agentRepository,
                auditService, new com.fasterxml.jackson.databind.ObjectMapper(), chatExecutor, tenantScope,
                governanceService, sensitiveWordFilter, promptInjectionDetector, composer, attachmentService,
                attachmentTextExtractor, fileRefContextInjector, memoryService, memoryExtractor,
                promptTemplateService, expertMentionResolver, expertService);
        session = new ChatSessionEntity();
        session.setId("s-1");
        session.setModelId("gpt-4o");
        session.setTitle("需求讨论");
        when(agentRepository.findById(anyString())).thenReturn(java.util.Optional.empty());
        promptWithMemory = ChatService.class.getDeclaredMethod("promptWithMemory", ChatSessionEntity.class,
                String.class);
        promptWithMemory.setAccessible(true);
    }

    private String invoke(String question) throws Exception {
        return (String) promptWithMemory.invoke(chatService, session, question);
    }

    @Test
    void memoryIsAppendedAfterSystemPrompt() throws Exception {
        when(memoryService.composeContext("帮我写周报")).thenReturn("【偏好】\n- 周报用表格");

        String prompt = invoke("帮我写周报");

        assertTrue(prompt.contains("周报用表格"));
        assertTrue(prompt.indexOf("【偏好】") > 0);
    }

    @Test
    void emptyMemoryKeepsPromptUntouched() throws Exception {
        when(memoryService.composeContext(anyString())).thenReturn("");

        String prompt = invoke("随便问问");

        // 不注入时提示词不应额外追加空行与分隔符
        assertFalse(prompt.endsWith("\n\n"));
        assertFalse(prompt.contains("【偏好】"));
        assertTrue(prompt.contains("企业智能助手"), "未绑定智能体时应回落到默认提示词");
    }

    @Test
    void memoryFailureFallsBackToBasePrompt() throws Exception {
        when(memoryService.composeContext(anyString())).thenThrow(new IllegalStateException("db down"));

        String prompt = invoke("帮我写周报");

        assertFalse(prompt.isBlank());
        assertFalse(prompt.contains("【偏好】"));
    }

    @Test
    void captureFailureIsSwallowed() throws Exception {
        when(memoryExtractor.capture(anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("db down"));
        Method capture = ChatService.class.getDeclaredMethod("captureMemory", ChatSessionEntity.class, String.class);
        capture.setAccessible(true);

        // 不抛出即视为通过：抽取是旁路能力，不能反向影响已返回的回答
        capture.invoke(chatService, session, "我叫张三");
        verify(memoryExtractor).capture("我叫张三", "s-1", "需求讨论");
    }

    @Test
    void captureHoistedWhenSessionHasNoTitle() throws Exception {
        session.setTitle(null);
        Method capture = ChatService.class.getDeclaredMethod("captureMemory", ChatSessionEntity.class, String.class);
        capture.setAccessible(true);

        capture.invoke(chatService, session, "我叫张三");

        verify(memoryExtractor).capture("我叫张三", "s-1", null);
    }

    @Test
    void noMemoryLookupWhenComposeReturnsNull() throws Exception {
        when(memoryService.composeContext(anyString())).thenReturn(null);

        String prompt = invoke("随便问问");

        assertEquals(String.class, prompt.getClass());
        assertTrue(prompt.contains("企业智能助手"));
        verify(memoryExtractor, never()).capture(any(), any(), any());
    }
}
