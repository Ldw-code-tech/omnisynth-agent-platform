package com.omnisynth.sandbox;

import com.omnisynth.common.ApiResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 沙箱接口层：请求体缺省、空值兜底与委派口径。
 *
 * <p>页面首次进入沙箱运行态页会直接发 {@code POST /sandboxes/allocate}，
 * 此时没有请求体也没有 workspaceId，控制器必须自行兜底，不能 500。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SandboxControllerTest {

    @Mock
    private SandboxService sandboxService;

    private SandboxController controller;

    private static SandboxDtos.SandboxView view(String id, String status) {
        return new SandboxDtos.SandboxView(id, null, null, "LOCAL", true, status, "image",
                "sbx-" + id, 500, 512, 1024, 30, 0, "已降级", "K8s 与 Docker 均不可用",
                "2026-12-21T10:00:00", "2026-12-21T10:00:00");
    }

    @BeforeEach
    void setUp() {
        controller = new SandboxController(sandboxService);
        when(sandboxService.allocate(any(), any())).thenReturn(view("s1", "RUNNING"));
        when(sandboxService.listMine()).thenReturn(List.of(view("s1", "RUNNING")));
        when(sandboxService.detail("s1")).thenReturn(view("s1", "RUNNING"));
        when(sandboxService.recycle("s1")).thenReturn(view("s1", "RECYCLED"));
        when(sandboxService.recover(anyString(), any())).thenReturn(view("s1", "RUNNING"));
    }

    @Test
    void allocateWithNullBodyFallsBackToEmptyRequest() {
        ApiResult<SandboxDtos.SandboxView> result = controller.allocate(null);

        assertEquals("RUNNING", result.data().status());
        verify(sandboxService).allocate(isNull(), isNull());
    }

    @Test
    void allocatePassesThroughWorkspaceAndExecution() {
        controller.allocate(new SandboxDtos.AllocateRequest("ws-1", "exe-1"));

        verify(sandboxService).allocate("ws-1", "exe-1");
    }

    @Test
    void listMineReturnsActiveSandboxes() {
        assertEquals(1, controller.mySandboxes().data().size());
    }

    @Test
    void detailDelegatesToService() {
        assertEquals("s1", controller.detail("s1").data().id());
    }

    @Test
    void heartbeatReturnsEmptySuccess() {
        ApiResult<Void> result = controller.heartbeat("s1");

        verify(sandboxService).heartbeat("s1");
        assertEquals(0, result.code());
    }

    @Test
    void recycleReturnsRecycledStatus() {
        assertEquals("RECYCLED", controller.recycle("s1").data().status());
    }

    @Test
    void recoverAlwaysUsesNullVolumeCheckFromHttpEntry() {
        // HTTP 入口不注入数据卷校验钩子，避免外部请求影响完整性判定
        controller.recover("s1");

        verify(sandboxService).recover("s1", null);
    }

    @Test
    void eventsReturnsEmitterFromService() {
        SseEmitter emitter = new SseEmitter(1000L);
        when(sandboxService.subscribe("s1")).thenReturn(emitter);

        SseEmitter result = controller.events("s1");

        assertNotNull(result);
        assertSame(emitter, result);
    }
}
