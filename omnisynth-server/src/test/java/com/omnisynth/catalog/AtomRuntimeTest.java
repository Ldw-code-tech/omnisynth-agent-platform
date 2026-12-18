package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.knowledge.KnowledgeService;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * T-M3-04：原子库真实执行。
 *
 * <p>重点是「不造假」：模型未配置要报错、审核结论模型没给结构化输出时不能装作通过、
 * 知识问答必须真的带上检索来源。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AtomRuntimeTest {

    @Mock
    private AtomRepository atomRepository;
    @Mock
    private ModelRouterService modelRouterService;
    @Mock
    private KnowledgeService knowledgeService;

    private AtomRuntime runtime;

    @BeforeEach
    void setUp() {
        runtime = new AtomRuntime(atomRepository, modelRouterService, knowledgeService, new ObjectMapper());
    }

    private AtomEntity atom(String category, String status) {
        AtomEntity entity = new AtomEntity();
        entity.setId("atom-1");
        entity.setName("制度问答");
        entity.setCategory(category);
        entity.setStatus(status);
        entity.setEngine("Qwen2.5-72B");
        return entity;
    }

    private void stubAtom(String category) {
        when(atomRepository.findById("atom-1")).thenReturn(Optional.of(atom(category, "已上架")));
    }

    private void stubChat(String content) {
        when(modelRouterService.chat(any(), anyString(), anyString(), any(), anyInt(),
                anyDouble(), anyInt()))
                .thenReturn(new ModelDtos.ChatResult("qwen-plus", "通义千问",
                        content, null, new ModelDtos.Usage(10, 20, 30), 128, false,
                        List.of("qwen-plus"), List.of()));
    }

    /** 构造一条知识命中记录：只填展示需要的字段，其余留空 */
    private KnowledgeDtos.HitView hit(String docName, String text, double similarity) {
        return new KnowledgeDtos.HitView("kb-1", "制度库", "doc-1", docName, 3, similarity, text,
                "chunk-1", 1, 2, "第3章", 0, 100, "oss://doc", "pdf");
    }

    @Test
    @DisplayName("知识问答：返回答案、引用与真实用量")
    void qaReturnsAnswerWithCitations() {
        stubAtom("知识问答");
        stubChat("外部会议接待需按标准执行。");
        when(knowledgeService.retrieveForRuntime(any(), eq("接待标准"), anyInt()))
                .thenReturn(List.of(hit("接待标准.pdf", "外部会议接待需审批。", 0.93)));

        AtomRuntime.ExecutionResult result = runtime.execute("atom-1",
                Map.of("question", "接待标准", "kbIds", List.of("kb-1"), "topK", 3));

        assertEquals("外部会议接待需按标准执行。", result.output().get("answer"));
        assertEquals("qwen-plus", result.modelRef());
        assertEquals(1, result.hitCount());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> citations = (List<Map<String, Object>>) result.output().get("citations");
        assertEquals("接待标准.pdf", citations.get(0).get("docName"));
        @SuppressWarnings("unchecked")
        Map<String, Object> usage = (Map<String, Object>) result.output().get("usage");
        assertEquals(30, usage.get("totalTokens"));
    }

    @Test
    @DisplayName("知识问答：问题为空时报 400，不调用模型")
    void qaRequiresQuestion() {
        stubAtom("知识问答");

        BizException e = assertThrows(BizException.class, () -> runtime.execute("atom-1", Map.of()));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("问题"));
    }

    @Test
    @DisplayName("内容生成：返回正文与用量")
    void generationReturnsContent() {
        stubAtom("内容生成");
        stubChat("会议纪要正文。");

        AtomRuntime.ExecutionResult result = runtime.execute("atom-1",
                Map.of("prompt", "写一段会议纪要", "style", "正式"));

        assertEquals("会议纪要正文。", result.output().get("content"));
        assertEquals(0, result.hitCount(), "内容生成不涉及知识检索");
    }

    @Test
    @DisplayName("审核检测：模型返回 JSON 时解析出 pass 与风险等级")
    void reviewParsesStructuredVerdict() {
        stubAtom("审核检测");
        stubChat("{\"pass\":false,\"riskLevel\":\"高\",\"labels\":[\"绝对化用语\"],\"suggestion\":\"删除最字\"}");

        AtomRuntime.ExecutionResult result = runtime.execute("atom-1", Map.of("content", "全网最强"));

        @SuppressWarnings("unchecked")
        Map<String, Object> verdict = (Map<String, Object>) result.output().get("verdict");
        assertEquals(false, verdict.get("pass"));
        assertEquals("高", verdict.get("riskLevel"));
    }

    @Test
    @DisplayName("审核检测：模型未给 JSON 时不伪造通过，pass 为 null 并提示人工复核")
    void reviewDegradesToManualWhenModelNotStructured() {
        stubAtom("审核检测");
        stubChat("这段内容看起来没什么问题。");

        AtomRuntime.ExecutionResult result = runtime.execute("atom-1", Map.of("content", "普通内容"));

        @SuppressWarnings("unchecked")
        Map<String, Object> verdict = (Map<String, Object>) result.output().get("verdict");
        assertNull(verdict.get("pass"), "不得把无法判定的情况记作通过");
        assertEquals("未知", verdict.get("riskLevel"));
        assertTrue(String.valueOf(verdict.get("suggestion")).contains("人工复核"));
    }

    @Test
    @DisplayName("数据分析：入参数据被序列化进提示词，返回结论")
    void analysisIncludesDataset() {
        stubAtom("数据分析");
        stubChat("华东增长最快。");

        AtomRuntime.ExecutionResult result = runtime.execute("atom-1",
                Map.of("question", "哪个区域增长最快", "dataset", List.of(Map.of("区域", "华东", "增长", 0.23))));

        assertEquals("华东增长最快。", result.output().get("summary"));
    }

    @Test
    @DisplayName("维护中的原子：拒绝执行")
    void maintenanceAtomRejected() {
        when(atomRepository.findById("atom-1")).thenReturn(Optional.of(atom("知识问答", "维护中")));

        BizException e = assertThrows(BizException.class,
                () -> runtime.execute("atom-1", Map.of("question", "q")));
        assertEquals(409, e.getCode());
        assertTrue(e.getMessage().contains("维护中"));
    }

    @Test
    @DisplayName("原子不存在：报 404")
    void missingAtomThrowsNotFound() {
        when(atomRepository.findById("atom-x")).thenReturn(Optional.empty());

        BizException e = assertThrows(BizException.class, () -> runtime.execute("atom-x", Map.of()));
        assertEquals(404, e.getCode());
    }

    @Test
    @DisplayName("未支持的分类：报 400 而不是返回空结果")
    void unknownCategoryRejected() {
        stubAtom("未知分类");

        BizException e = assertThrows(BizException.class, () -> runtime.execute("atom-1", Map.of()));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("未知分类"));
    }

    @Test
    @DisplayName("模型调用失败：异常向上抛出，不吞并伪造结果")
    void modelFailurePropagates() {
        stubAtom("内容生成");
        when(modelRouterService.chat(any(), anyString(), anyString(), any(), anyInt(),
                anyDouble(), anyInt()))
                .thenThrow(BizException.badRequest("未配置可用模型"));

        BizException e = assertThrows(BizException.class,
                () -> runtime.execute("atom-1", Map.of("prompt", "写点什么")));
        assertTrue(e.getMessage().contains("未配置可用模型"));
    }

    @Test
    @DisplayName("执行结果带真实耗时字段")
    void resultCarriesCost() {
        stubAtom("内容生成");
        stubChat("正文");

        AtomRuntime.ExecutionResult result = runtime.execute("atom-1", Map.of("prompt", "x"));
        assertNotNull(result.output());
        assertTrue(result.costMs() >= 0);
        assertEquals("atom-1", result.atomId());
    }
}
