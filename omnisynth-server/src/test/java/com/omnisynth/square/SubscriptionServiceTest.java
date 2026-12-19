package com.omnisynth.square;

import com.omnisynth.common.ActorContext;
import com.omnisynth.notification.NotificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 订阅推送单测（T-M12-06）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SubscriptionServiceTest {

    @Mock
    private SubscriptionRepository repository;
    @Mock
    private NotificationService notificationService;

    private SubscriptionService service;

    @BeforeEach
    void setUp() {
        service = new SubscriptionService(repository, notificationService);
        ActorContext.set("张三");
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private SubscriptionEntity sub(String owner) {
        SubscriptionEntity entity = new SubscriptionEntity();
        entity.setOwner(owner);
        entity.setTargetType("AGENT");
        entity.setTargetId("a1");
        return entity;
    }

    @Test
    void notifySubscribersShouldSkipActor() {
        when(repository.findByTargetTypeAndTargetId("AGENT", "a1"))
                .thenReturn(List.of(sub("张三"), sub("王五"), sub("赵六")));

        int sent = service.notifySubscribers("AGENT", "a1", "标题", "内容");

        assertEquals(2, sent);
        verify(notificationService, times(2)).notify(anyString(), eq("标题"), eq("内容"),
                eq("广场"), eq("AGENT"), eq("a1"));
        verify(notificationService, never()).notify(eq("张三"), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    void notifySubscribersShouldReturnZeroWhenNobodySubscribed() {
        when(repository.findByTargetTypeAndTargetId("AGENT", "a1")).thenReturn(List.of());

        assertEquals(0, service.notifySubscribers("AGENT", "a1", "标题", "内容"));
    }

    @Test
    void subscribedIdsShouldCollectTargetIds() {
        when(repository.findByOwnerAndTargetType("张三", "AGENT")).thenReturn(List.of(sub("张三")));

        assertEquals(List.of("a1").size(), service.subscribedIds("AGENT").size());
        assertTrue(service.subscribedIds("AGENT").contains("a1"));
        assertFalse(service.subscribedIds("AGENT").contains("a2"));
    }
}
