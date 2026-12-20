package com.omnisynth.eval;

import com.omnisynth.common.BizException;
import com.omnisynth.eval.entity.EvalResultEntity;
import com.omnisynth.eval.entity.EvalResultRepository;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * A/B 对比单测（T-M9-07）：逐用例翻转清单与双比例 z 检验。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AbCompareTest {

    @Mock
    private EvalResultRepository resultRepository;

    private AbCompare compare;

    @BeforeEach
    void setUp() {
        // 用真实 EvalRunner：A/B 对比需要它的 toView 把库里的行转成视图，mock 会返回 null
        compare = new AbCompare(new EvalRunner(null, resultRepository, null, null, null, null, null),
                resultRepository);
    }

    private EvalResultEntity result(String runId, String caseId, boolean passed, String version) {
        EvalResultEntity entity = new EvalResultEntity();
        entity.setId("r-" + runId + "-" + caseId);
        entity.setRunId(runId);
        entity.setCaseId(caseId);
        entity.setCaseName("用例-" + caseId);
        entity.setAgentId("agent-1");
        entity.setAgentVersion(version);
        entity.setPassed(passed ? 1 : 0);
        entity.setScorer("规则");
        entity.setRunType("A/B");
        entity.setLatencyMs(100);
        entity.setTokens(10);
        entity.setCost(java.math.BigDecimal.ZERO);
        entity.setDegraded(0);
        return entity;
    }

    @Test
    void compareRunsBuildsFlipList() {
        when(resultRepository.findByRunIdOrderByCreatedAtAsc("run-left")).thenReturn(List.of(
                result("run-left", "c1", true, "v1.2"),
                result("run-left", "c2", false, "v1.2")));
        when(resultRepository.findByRunIdOrderByCreatedAtAsc("run-right")).thenReturn(List.of(
                result("run-right", "c1", false, "v1.3"),
                result("run-right", "c2", true, "v1.3")));

        EvalDtos.AbView view = compare.compareRuns("run-left", "run-right", "v1.2", "v1.3");

        assertEquals(2, view.diffs().size());
        assertTrue(view.diffs().stream().anyMatch(diff -> "右版退化".equals(diff.change())));
        assertTrue(view.diffs().stream().anyMatch(diff -> "右版改善".equals(diff.change())));
        assertEquals(0.0, view.delta());
    }

    @Test
    void compareRunsRejectsMissingRun() {
        when(resultRepository.findByRunIdOrderByCreatedAtAsc("ghost")).thenReturn(List.of());
        when(resultRepository.findByRunIdOrderByCreatedAtAsc("run-right")).thenReturn(List.of(
                result("run-right", "c1", true, "v1.3")));

        BizException error = assertThrows(BizException.class,
                () -> compare.compareRuns("ghost", "run-right", "v1.2", "v1.3"));

        assertEquals(404, error.getCode());
    }

    @Test
    void compareRejectsSameVersion() {
        assertThrows(BizException.class, () -> compare.compare(new EvalDtos.AbRequest(
                "agent-1", "v1.2", "v1.2", null)));
    }

    @Test
    void zTestSignificantOnClearDifferenceWithEnoughSamples() {
        // 左 1/20 通过，右 19/20 通过，样本足够且差异巨大
        AbCompare.Significance sig = compare.zTest(1, 20, 19, 20);

        assertTrue(sig.significant());
        assertTrue(sig.p() < 0.05);
    }

    @Test
    void zTestNotSignificantOnTinySample() {
        AbCompare.Significance sig = compare.zTest(1, 2, 2, 2);

        assertFalse(sig.significant());
        assertEquals(1.0, sig.p());
    }

    @Test
    void zTestNotSignificantWhenBothPerfect() {
        AbCompare.Significance sig = compare.zTest(20, 20, 20, 20);

        assertFalse(sig.significant());
    }
}
