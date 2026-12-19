package com.omnisynth.square;

import com.omnisynth.agent.AgentDtos;
import com.omnisynth.agent.AgentService;
import com.omnisynth.catalog.CatalogDtos;
import com.omnisynth.catalog.CatalogService;
import com.omnisynth.workflow.WorkflowService;
import com.omnisynth.workflow.dto.WorkflowCardDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 广场榜单单测（T-M12-03）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SquareRankServiceTest {

    @Mock
    private AgentService agentService;
    @Mock
    private WorkflowService workflowService;
    @Mock
    private CatalogService catalogService;
    @Mock
    private SquareRatingService ratingService;

    private SquareRankService service;

    @BeforeEach
    void setUp() {
        service = new SquareRankService(agentService, workflowService, catalogService, ratingService);
        when(ratingService.summaryOf(anyString())).thenReturn(Map.of());
        when(agentService.list("已上线", null, null, null)).thenReturn(List.of(
                agent("a1", "低用量", 10, "2026-12-01 10:00"),
                agent("a2", "高用量", 900, "2026-12-10 10:00")));
        when(workflowService.list("已上线", null, null)).thenReturn(List.of(
                workflow("w1", "中用量流程", 300, "2026-12-15 10:00")));
        when(catalogService.listSkills(null, null)).thenReturn(new CatalogDtos.SkillSquareView(1, Map.of(),
                List.of(new CatalogDtos.SkillCardView("s1", "技能A", null, "通用", "v1", "描述", "java",
                        "local", List.of(), 0, 0, 50, 99.0, "已上架", List.of(), "2026-12-05 09:00"))));
    }

    private AgentDtos.AgentView agent(String id, String name, long calls, String updatedAt) {
        return new AgentDtos.AgentView(id, name, "通用", null, "专业智能体", null, "张三", "P1",
                "已上线", "v1", "描述", true, calls, 99.0, 4.8, updatedAt, List.of(), List.of(),
                null, List.of(), List.of(), List.of(), null, null, List.of(), List.of(), null, false);
    }

    private WorkflowCardDto workflow(String id, String name, long runs, String updatedAt) {
        return new WorkflowCardDto(id, name, "描述", "通用", "张三", "P1", "已上线", "v1", 3, 2,
                false, runs, 99.0, 1200, "手动", updatedAt, false);
    }

    @Test
    void hotRankShouldSortByCallsAcrossTypes() {
        List<SquareDtos.SquareRankItem> items = service.rankings("hot", 3);

        assertEquals(3, items.size());
        assertEquals("a2", items.get(0).subjectId());
        assertEquals("WORKFLOW", items.get(1).subjectType());
        assertEquals("s1", items.get(2).subjectId());
        assertEquals(1, items.get(0).rank());
    }

    @Test
    void newRankShouldSortByUpdatedAtDesc() {
        List<SquareDtos.SquareRankItem> items = service.rankings("new", 2);

        assertEquals("w1", items.get(0).subjectId());
        assertEquals("a2", items.get(1).subjectId());
    }

    @Test
    void ratingRankShouldUseRatingWhenAvailable() {
        when(ratingService.summaryOf("AGENT")).thenReturn(Map.of("a1",
                new SquareDtos.RatingSummary("AGENT", "a1", 4.9, 20, 5, List.of("专业"))));

        List<SquareDtos.SquareRankItem> items = service.rankings("rating", 3);

        assertEquals("a1", items.get(0).subjectId());
        assertEquals(4.9, items.get(0).rating());
        assertEquals(20, items.get(0).ratingCount());
    }

    @Test
    void rankingsShouldLimitWithinRange() {
        assertTrue(service.rankings("hot", 0).size() <= 4);
        assertEquals(4, service.rankings("hot", 999).size());
    }

    @Test
    void ratingsAllShouldCoverThreeTypes() {
        assertEquals(3, service.ratingsAll().size());
        assertTrue(service.ratingsAll().containsKey(SquareDtos.SUBJECT_SKILL));
        assertTrue(service.ratingsAll().containsKey(SquareDtos.SUBJECT_WORKFLOW));
    }
}
