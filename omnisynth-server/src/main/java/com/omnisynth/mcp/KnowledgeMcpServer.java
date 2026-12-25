package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.knowledge.KnowledgeChunkEditService;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.knowledge.KnowledgeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台内置知识库 MCP 服务（T-KB-11）。
 *
 * <p>对外暴露三个工具，供外部 IDE / Agent 通过平台 MCP 端点
 * {@code POST /api/v1/mcp/services/{id}/rpc} 调用：</p>
 * <ul>
 *   <li>{@code kb_search}：按问题检索知识库，返回带知识库、文档、页码、标题路径的溯源片段；</li>
 *   <li>{@code kb_list}：列出当前操作人可见的知识库清单；</li>
 *   <li>{@code kb_get_chunk}：按切片 ID 取回切片正文与版本信息。</li>
 * </ul>
 *
 * <p>工具执行走进程内直连（端点 {@code builtin://omni-knowledge}），
 * 但仍复用 {@link McpGatewayService} 的服务准入、参数校验、限流熔断、
 * 配额计量与审计，调用记录与外部 MCP 服务口径一致。</p>
 */
@Component
public class KnowledgeMcpServer {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeMcpServer.class);

    /** 内置服务编码：工作流 tool 节点可用 {@code omni-knowledge.kb_search} 引用 */
    public static final String SERVICE_CODE = "omni-knowledge";
    /** 内置服务固定 ID：保证重启与多环境一致 */
    public static final String SERVICE_ID = "mcp-omni-knowledge";
    /** 内置端点前缀：网关据此判定走进程内实现 */
    public static final String BUILTIN_SCHEME = "builtin://";
    private static final String SOURCE_BUILTIN = "平台内置";

    private static final String SEARCH_SCHEMA = "{\"type\":\"object\",\"properties\":{"
            + "\"query\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":1000,"
            + "\"description\":\"检索问题\"},"
            + "\"kbId\":{\"type\":\"string\",\"description\":\"知识库 ID，留空表示检索全部可见知识库\"},"
            + "\"topK\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":20,\"description\":\"返回片段数，默认 5\"}},"
            + "\"required\":[\"query\"]}";

    private static final String CHUNK_SCHEMA = "{\"type\":\"object\",\"properties\":{"
            + "\"chunkId\":{\"type\":\"string\",\"description\":\"切片 ID\"}},"
            + "\"required\":[\"chunkId\"]}";

    private final McpServiceRepository serviceRepository;
    private final McpToolRepository toolRepository;
    private final KnowledgeService knowledgeService;
    private final KnowledgeChunkEditService chunkEditService;
    private final ObjectMapper objectMapper;

    public KnowledgeMcpServer(McpServiceRepository serviceRepository,
                              McpToolRepository toolRepository,
                              KnowledgeService knowledgeService,
                              KnowledgeChunkEditService chunkEditService,
                              ObjectMapper objectMapper) {
        this.serviceRepository = serviceRepository;
        this.toolRepository = toolRepository;
        this.knowledgeService = knowledgeService;
        this.chunkEditService = chunkEditService;
        this.objectMapper = objectMapper;
    }

    /** 是否为平台内置服务：编码或 builtin:// 端点命中即视为内置，不经过 HTTP 转发 */
    public static boolean supports(McpServiceEntity service) {
        if (service == null) {
            return false;
        }
        String endpoint = service.getEndpoint();
        return SERVICE_CODE.equalsIgnoreCase(service.getCode())
                || (endpoint != null && endpoint.startsWith(BUILTIN_SCHEME));
    }

    /**
     * 执行内置工具，返回与 MCP tools/call 一致的 {@code content} 结构。
     *
     * <p>同时给出 {@code structuredContent}，方便调试台直接以 JSON 查看结果；</p>
     */
    public Object call(String tool, Map<String, Object> params) {
        Map<String, Object> payload;
        switch (tool == null ? "" : tool) {
            case "kb_search" -> payload = search(params);
            case "kb_list" -> payload = list();
            case "kb_get_chunk" -> payload = chunk(params);
            default -> throw BizException.badRequest("平台内置服务不支持该工具：" + tool);
        }
        Map<String, Object> text = new LinkedHashMap<>();
        text.put("type", "text");
        text.put("text", toJson(payload));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(text));
        result.put("isError", false);
        result.put("structuredContent", payload);
        return result;
    }

    /* ============================================================
     * 内置工具实现
     * ============================================================ */

    /** kb_search：检索并返回带溯源信息的片段 */
    private Map<String, Object> search(Map<String, Object> params) {
        String query = text(params.get("query"));
        if (query.isBlank()) {
            throw BizException.badRequest("检索问题不能为空");
        }
        String kbId = text(params.get("kbId"));
        int topK = number(params.get("topK"), 5);
        KnowledgeDtos.RetrieveResponse response = knowledgeService.retrieve(
                new KnowledgeDtos.RetrieveRequest(query.trim(),
                        kbId.isBlank() ? List.of() : List.of(kbId), topK,
                        null, null, null, null));
        List<Map<String, Object>> hits = new ArrayList<>();
        for (KnowledgeDtos.HitView hit : response.hits()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kbId", hit.kbId());
            item.put("kbName", hit.kbName());
            item.put("docId", hit.docId());
            item.put("docName", hit.docName());
            item.put("chunkId", hit.chunkId());
            item.put("chunkNo", hit.chunkNo());
            item.put("similarity", hit.similarity());
            item.put("text", hit.text());
            item.put("pageFrom", hit.pageFrom());
            item.put("pageTo", hit.pageTo());
            item.put("headingPath", hit.headingPath());
            item.put("charStart", hit.charStart());
            item.put("charEnd", hit.charEnd());
            item.put("sourceUri", hit.sourceUri());
            item.put("sourceType", hit.sourceType());
            item.put("metadata", hit.metadata());
            hits.add(item);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("query", response.query());
        payload.put("topK", topK);
        payload.put("costMs", response.costMs());
        payload.put("scannedChunks", response.scannedChunks());
        payload.put("totalChunks", response.totalChunks());
        payload.put("hits", hits);
        return payload;
    }

    /** kb_list：当前操作人可见的知识库清单 */
    private Map<String, Object> list() {
        List<Map<String, Object>> bases = new ArrayList<>();
        for (KnowledgeDtos.KbView kb : knowledgeService.list()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", kb.id());
            item.put("name", kb.name());
            item.put("description", kb.description());
            item.put("visibility", kb.visibility());
            item.put("secretLevel", kb.secretLevel());
            item.put("retrieval", kb.retrieval());
            item.put("embeddingModel", kb.embeddingModel());
            item.put("docs", kb.docs());
            item.put("chunks", kb.chunks());
            item.put("status", kb.status());
            item.put("updatedAt", kb.updatedAt());
            bases.add(item);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("knowledgeBases", bases);
        return payload;
    }

    /** kb_get_chunk：按切片 ID 取回正文与溯源信息 */
    private Map<String, Object> chunk(Map<String, Object> params) {
        String chunkId = text(params.get("chunkId"));
        if (chunkId.isBlank()) {
            throw BizException.badRequest("缺少切片 ID chunkId");
        }
        KnowledgeDtos.ChunkView view = chunkEditService.chunk(chunkId.trim());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", view.id());
        item.put("kbId", view.kbId());
        item.put("docId", view.docId());
        item.put("docName", view.docName());
        item.put("seq", view.seq());
        item.put("content", view.content());
        item.put("chunkType", view.chunkType());
        item.put("pageFrom", view.pageFrom());
        item.put("pageTo", view.pageTo());
        item.put("headingPath", view.headingPath());
        item.put("charStart", view.charStart());
        item.put("charEnd", view.charEnd());
        item.put("versionNo", view.versionNo());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chunk", item);
        return payload;
    }

    /* ============================================================
     * 内置服务注册（幂等）
     * ============================================================ */

    /** 启动时登记内置服务与工具：已存在则只刷新定义，不重置累计调用与成功率 */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void seedOnStartup() {
        try {
            ensureService();
        } catch (Exception e) {
            log.warn("登记平台内置知识库 MCP 服务失败：{}", e.getMessage());
        }
    }

    /** 登记 / 刷新内置服务与三个工具定义 */
    @Transactional
    public void ensureService() {
        LocalDateTime now = LocalDateTime.now();
        McpServiceEntity service = serviceRepository.findByCode(SERVICE_CODE).orElseGet(() -> {
            McpServiceEntity created = new McpServiceEntity();
            created.setId(SERVICE_ID);
            created.setCode(SERVICE_CODE);
            created.setCalls(0);
            created.setSuccessRate(100);
            created.setP95(0);
            created.setTenantId("t-1");
            created.setCreatedAt(now);
            return created;
        });
        service.setName("平台知识库");
        service.setSystem(SOURCE_BUILTIN);
        service.setSource(SOURCE_BUILTIN);
        service.setTransport("Streamable HTTP");
        service.setAuth("平台令牌");
        service.setEndpoint(BUILTIN_SCHEME + SERVICE_CODE);
        service.setOwner(SOURCE_BUILTIN);
        service.setStatus("已上架");
        service.setDescription("平台内置知识库服务：kb_search 检索、kb_list 知识库清单、"
                + "kb_get_chunk 切片详情，调用统一走平台鉴权与 MCP 审计");
        service.setHealthStatus("健康");
        service.setHealthLatency(0);
        service.setLastHealthAt(now);
        service.setUpdatedAt(now);
        serviceRepository.save(service);

        upsertTool(service.getId(), "kb_search",
                "检索知识库：按问题召回片段，返回知识库、文档、页码与标题路径等溯源信息",
                "{\"kbId\":\"kb-xxx\",\"query\":\"差旅报销标准\",\"topK\":5}", SEARCH_SCHEMA);
        upsertTool(service.getId(), "kb_list",
                "列出当前操作人可见的知识库（含文档数、切片数与密级）",
                "{}", "{\"type\":\"object\",\"properties\":{}}");
        upsertTool(service.getId(), "kb_get_chunk",
                "按切片 ID 获取切片正文、页码、标题路径与版本号",
                "{\"chunkId\":\"chk-xxx\"}", CHUNK_SCHEMA);

        service.setToolCount((int) toolRepository.countByServiceId(service.getId()));
        serviceRepository.save(service);
    }

    private void upsertTool(String serviceId, String name, String description, String sample, String schema) {
        McpToolEntity tool = toolRepository.findByServiceIdAndName(serviceId, name).orElseGet(() -> {
            McpToolEntity created = new McpToolEntity();
            created.setId(Ids.next("tool"));
            created.setServiceId(serviceId);
            created.setName(name);
            return created;
        });
        tool.setDescription(description);
        tool.setMethod("POST");
        tool.setSampleJson(sample);
        tool.setInputSchema(schema);
        tool.setEnabled(true);
        toolRepository.save(tool);
    }

    /* ============================================================
     * 参数解析
     * ============================================================ */

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static int number(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
