package com.omnisynth.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DSL 校验回归：确保保存前能拦截结构错误的画布。
 */
class WorkflowDslServiceTest {

    private final WorkflowDslService service = new WorkflowDslService(new ObjectMapper());

    private WorkflowDsl.DslNode node(String id, String type) {
        return new WorkflowDsl.DslNode(id, type, id, 0.0, 0.0, Map.of());
    }

    private WorkflowDsl.DslEdge edge(String id, String source, String target) {
        return new WorkflowDsl.DslEdge(id, source, target, "");
    }

    @Test
    void validChainPasses() {
        WorkflowDsl dsl = new WorkflowDsl("测试流程", "v0.1", List.of(
                node("n1", "trigger"), node("n2", "agent"), node("n3", "output")),
                List.of(edge("e1", "n1", "n2"), edge("e2", "n2", "n3")));
        var result = service.validate(dsl);
        assertTrue(result.valid());
        assertEquals(3, result.nodeCount());
        assertEquals(List.of("n1", "n2", "n3"), result.executionOrder());
    }

    @Test
    void duplicateNodeIdFails() {
        WorkflowDsl dsl = new WorkflowDsl("重复节点", "v0.1", List.of(
                node("n1", "trigger"), node("n1", "output")), List.of());
        var result = service.validate(dsl);
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("重复")));
    }

    @Test
    void missingEdgeEndpointFails() {
        WorkflowDsl dsl = new WorkflowDsl("悬空连线", "v0.1", List.of(node("n1", "trigger")),
                List.of(edge("e1", "n1", "n404")));
        var result = service.validate(dsl);
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("n404")));
    }

    @Test
    void cycleFails() {
        WorkflowDsl dsl = new WorkflowDsl("环路", "v0.1", List.of(
                node("n1", "trigger"), node("n2", "agent"), node("n3", "output")),
                List.of(edge("e1", "n1", "n2"), edge("e2", "n2", "n3"), edge("e3", "n3", "n2")));
        var result = service.validate(dsl);
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("环")));
    }

    @Test
    void invalidTypeFails() {
        WorkflowDsl dsl = new WorkflowDsl("非法类型", "v0.1", List.of(node("n1", "unknown")), List.of());
        var result = service.validate(dsl);
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("类型")));
    }
}
