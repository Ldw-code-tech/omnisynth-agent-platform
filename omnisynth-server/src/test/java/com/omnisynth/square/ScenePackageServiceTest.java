package com.omnisynth.square;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.developer.DeveloperService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 场景包服务单测（T-M12-04）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ScenePackageServiceTest {

    @Mock
    private ScenePackageRepository packageRepository;
    @Mock
    private SceneInstallRepository installRepository;
    @Mock
    private SquareSubjectResolver subjectResolver;
    @Mock
    private DeveloperService developerService;
    @Mock
    private AuditService auditService;

    @InjectMocks
    private ScenePackageService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("张三");
        when(subjectResolver.normalizeType(anyString())).thenAnswer(inv -> inv.getArgument(0));
        when(subjectResolver.require(anyString(), anyString()))
                .thenAnswer(inv -> new SquareSubjectResolver.SubjectInfo(inv.getArgument(0),
                        inv.getArgument(1), "资产-" + inv.getArgument(1), "通用", "李四"));
        when(developerService.isAdminUser()).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private ScenePackageEntity pkg(String status) {
        ScenePackageEntity entity = new ScenePackageEntity();
        entity.setId("scene1");
        entity.setName("法务开箱包");
        entity.setStatus(status);
        entity.setOwner("张三");
        entity.setInstalls(3);
        entity.setItems("AGENT:a1\nWORKFLOW:w1\nKB:k1");
        return entity;
    }

    @Test
    void createShouldRejectEmptyItems() {
        assertThrows(BizException.class, () -> service.create(
                new SquareDtos.ScenePackageRequest("空包", "无资产", "通用", "#165DFF", List.of())));
        verify(packageRepository, never()).save(any());
    }

    @Test
    void createShouldPersistItems() {
        when(installRepository.findByOwnerOrderByCreatedAtDesc("张三")).thenReturn(List.of());

        SquareDtos.ScenePackageView view = service.create(new SquareDtos.ScenePackageRequest(
                "法务开箱包", "一键装齐", "法务", null,
                List.of(new SquareDtos.SceneItem("AGENT", "a1", null),
                        new SquareDtos.SceneItem("WORKFLOW", "w1", null))));

        assertEquals(2, view.items().size());
        assertEquals("资产-a1", view.items().get(0).name());
        assertEquals("#165DFF", view.coverColor());
        assertEquals(ScenePackageEntity.STATUS_ONLINE, view.status());
    }

    @Test
    void installShouldSkipWhenAlreadyInstalled() {
        when(packageRepository.findById("scene1")).thenReturn(Optional.of(pkg(ScenePackageEntity.STATUS_ONLINE)));
        when(installRepository.findByPackageIdAndOwner("scene1", "张三"))
                .thenReturn(Optional.of(new SceneInstallEntity()));

        SquareDtos.SceneInstallResult result = service.install("scene1");

        assertEquals(0, result.installed());
        assertTrue(result.message().contains("已安装"));
        verify(installRepository, never()).save(any());
    }

    @Test
    void installShouldCountOfflineAssetsAsSkipped() {
        when(packageRepository.findById("scene1")).thenReturn(Optional.of(pkg(ScenePackageEntity.STATUS_ONLINE)));
        when(installRepository.findByPackageIdAndOwner("scene1", "张三")).thenReturn(Optional.empty());
        when(subjectResolver.find("AGENT", "a1")).thenReturn(
                new SquareSubjectResolver.SubjectInfo("AGENT", "a1", "资产-a1", "通用", "李四"));
        when(subjectResolver.find("WORKFLOW", "w1")).thenReturn(null);
        when(subjectResolver.find("KB", "k1")).thenReturn(null);

        SquareDtos.SceneInstallResult result = service.install("scene1");

        assertEquals(1, result.installed());
        assertEquals(2, result.skipped());
        verify(packageRepository).save(any(ScenePackageEntity.class));
    }

    @Test
    void installShouldRejectOfflinePackage() {
        when(packageRepository.findById("scene1")).thenReturn(Optional.of(pkg(ScenePackageEntity.STATUS_OFFLINE)));

        assertThrows(BizException.class, () -> service.install("scene1"));
    }

    @Test
    void changeStatusShouldRejectUnknownValue() {
        when(packageRepository.findById("scene1")).thenReturn(Optional.of(pkg(ScenePackageEntity.STATUS_ONLINE)));

        assertThrows(BizException.class, () -> service.changeStatus("scene1", "随便"));
    }

    @Test
    void updateShouldRejectOtherOwner() {
        when(packageRepository.findById("scene1")).thenReturn(Optional.of(pkg(ScenePackageEntity.STATUS_ONLINE)));
        when(developerService.isAdminUser()).thenReturn(false);
        ActorContext.set("王五");

        assertThrows(BizException.class, () -> service.update("scene1",
                new SquareDtos.ScenePackageRequest("改名", "描述", "通用", null,
                        List.of(new SquareDtos.SceneItem("AGENT", "a1", null)))));
    }

    @Test
    void deleteShouldRejectOnlinePackage() {
        when(packageRepository.findById("scene1")).thenReturn(Optional.of(pkg(ScenePackageEntity.STATUS_ONLINE)));

        assertThrows(BizException.class, () -> service.delete("scene1"));
        verify(packageRepository, never()).delete(any());
    }

    @Test
    void listShouldMarkInstalled() {
        ScenePackageEntity entity = pkg(ScenePackageEntity.STATUS_ONLINE);
        when(packageRepository.findByStatusOrderByInstallsDesc(ScenePackageEntity.STATUS_ONLINE))
                .thenReturn(List.of(entity));
        SceneInstallEntity record = new SceneInstallEntity();
        record.setPackageId("scene1");
        when(installRepository.findByOwnerOrderByCreatedAtDesc("张三")).thenReturn(List.of(record));

        List<SquareDtos.ScenePackageView> views = service.list(null, false);

        assertEquals(1, views.size());
        assertTrue(views.get(0).installed());
        assertEquals(Set.of("scene1"), service.installedIds());
        verify(auditService, never()).success(eq("删除场景包"), anyString(), anyString(), anyString());
    }
}
