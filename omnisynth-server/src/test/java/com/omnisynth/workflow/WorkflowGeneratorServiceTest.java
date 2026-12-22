package com.omnisynth.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * 自主规划生成工作流的解析与校验测试。
 *
 * <p>覆盖三类关键行为：合法 JSON 能转成 DAG、模型乱输出时有明确报错、
 * 非法节点类型与悬空连线会被静默剔除而不是让整张图失败。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WorkflowGeneratorServiceTest {

    @Mock
    private ModelRouterService modelRouterService;

    private WorkflowGeneratorService service;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        service = new WorkflowGeneratorService(modelRouterService,
                new WorkflowDslService(mapper), mapper);
    }

    private void mockReply(String content) {
        when(modelRouterService.chat(any(), anyString(), anyString(), any(), anyInt(), any(), any()))
                .thenReturn(new ModelDtos.ChatResult("m1", "mock", content, "", null, 120L, false,
                        List.of(), List.of()));
    }

    @Test
    void generatesValidDagFromModelJson() {
        mockReply("""
                {"name":"销售周报自动化","nodes":[
                  {"id":"n1","type":"trigger","label":"每周一触发"},
                  {"id":"n2","type":"tool","label":"汇总渠道数据","config":{"instruction":"拉取各渠道数据"}},
                  {"id":"n3","type":"hitl","label":"经理确认"},
                  {"id":"n4","type":"output","label":"归档周报"}
                ],"edges":[
                  {"id":"e1","source":"n1","target":"n2"},
                  {"id":"e2","source":"n2","target":"n3"},
                  {"id":"e3","source":"n3","target":"n4"}
                ]}
                """);

        WorkflowGeneratorService.Result result = service.generate("做销售周报", "", null, 8);

        assertNotNull(result.dsl());
        assertEquals("销售周报自动化", result.dsl().name());
        assertEquals(4, result.dsl().nodes().size());
        assertEquals(3, result.dsl().edges().size());
        assertTrue(result.validation().valid());
    }

    @Test
    void toleratesFenceAndSurroundingText() {
        mockReply("好的，下面是流程：\n```json\n{\"name\":\"审批流\",\"nodes\":["
                + "{\"id\":\"a\",\"type\":\"trigger\",\"label\":\"手动触发\"},"
                + "{\"id\":\"b\",\"type\":\"output\",\"label\":\"完成\"}],"
                + "\"edges\":[{\"id\":\"e1\",\"source\":\"a\",\"target\":\"b\"}]}\n```\n希望有帮助");

        WorkflowGeneratorService.Result result = service.generate("做个审批", "审批流", null, 0);

        assertEquals(2, result.dsl().nodes().size());
        assertTrue(result.validation().valid());
    }

    @Test
    void dropsInvalidNodeTypeAndDanglingEdge() {
        mockReply("""
                {"name":"混合","nodes":[
                  {"id":"n1","type":"trigger","label":"开始"},
                  {"id":"n2","type":"不存在的类型","label":"非法"},
                  {"id":"n3","type":"output","label":"结束"}
                ],"edges":[
                  {"id":"e1","source":"n1","target":"n3"},
                  {"id":"e2","source":"n1","target":"ghost"}
                ]}
                """);

        WorkflowGeneratorService.Result result = service.generate("随便", "", null, 0);

        // 非法类型节点被剔除，指向不存在节点的连线被丢弃
        assertEquals(2, result.dsl().nodes().size());
        assertEquals(1, result.dsl().edges().size());
    }

    @Test
    void rejectsEmptyGoal() {
        BizException error = assertThrows(BizException.class,
                () -> service.generate("  ", "", null, 0));
        assertEquals(400, error.getCode());
    }

    @Test
    void rejectsUnparsableOutput() {
        when(modelRouterService.chat(any(), anyString(), anyString(), any(), anyInt(), any(), any()))
                .thenReturn(new ModelDtos.ChatResult("m1", "mock", "我无法完成这个任务", "", null, 10L,
                        false, List.of(), List.of()));

        BizException error = assertThrows(BizException.class,
                () -> service.generate("做个流程", "", null, 0));

        assertEquals(500, error.getCode());
        assertTrue(error.getMessage().contains("生成失败"));
    }

    @Test
    void rejectsGraphWithoutTrigger() {
        mockReply("""
                {"nodes":[
                  {"id":"n1","type":"agent","label":"做点事"},
                  {"id":"n2","type":"output","label":"结束"}
                ],"edges":[{"id":"e1","source":"n1","target":"n2"}]}
                """);

        // 缺少 trigger 的图不能通过 DSL 校验，必须明确报错而不是保存一张跑不起来的流程
        BizException error = assertThrows(BizException.class,
                () -> service.generate("做个流程", "", null, 0));
        assertEquals(500, error.getCode());
        assertTrue(error.getMessage().contains("未通过校验"));
    }
}
