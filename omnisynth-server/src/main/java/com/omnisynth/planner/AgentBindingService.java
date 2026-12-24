package com.omnisynth.planner;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.common.BizException;
import com.omnisynth.mcp.McpDtos;
import com.omnisynth.mcp.McpServiceEntity;
import com.omnisynth.mcp.McpServiceRepository;
import com.omnisynth.mcp.McpToolEntity;
import com.omnisynth.mcp.McpToolRepository;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 任务与智能体的绑定服务（T-M3-01）。
 *
 * <p>解决「任务规划与广场智能体脱节」的问题：任务创建时可绑定一个已上线 /
 * 灰度中的智能体，规划阶段注入智能体的角色定位、绑定知识库与已上架 MCP 工具，
 * 让「单智能体执行」真正以广场里配置好的智能体为主体工作。</p>
 *
 * <p>同时承担智能体自动推荐：根据任务目标由模型从候选智能体里挑最匹配的一个，
 * 前端在新建任务弹窗里预填（用户可清除或改选）。</p>
 */
@Service
public class AgentBindingService {

    private static final Logger log = LoggerFactory.getLogger(AgentBindingService.class);

    /** 可绑定的智能体状态：草稿 / 已下线 / 待审核的智能体不允许承接任务 */
    private static final List<String> BINDABLE_STATUS = List.of("已上线", "灰度中");

    /** 角色提示词注入规划提示词时的截断长度：完整提示词可能很长，规划只需要角色要点 */
    private static final int PROMPT_SNIPPET_LIMIT = 600;

    private final AgentRepository agentRepository;
    private final McpToolRepository mcpToolRepository;
    private final McpServiceRepository mcpServiceRepository;
    private final ModelRouterService modelRouterService;
    private final ObjectMapper objectMapper;

    public AgentBindingService(AgentRepository agentRepository,
                               McpToolRepository mcpToolRepository,
                               McpServiceRepository mcpServiceRepository,
                               ModelRouterService modelRouterService,
                               ObjectMapper objectMapper) {
        this.agentRepository = agentRepository;
        this.mcpToolRepository = mcpToolRepository;
        this.mcpServiceRepository = mcpServiceRepository;
        this.modelRouterService = modelRouterService;
        this.objectMapper = objectMapper;
    }

    /** 校验并返回可绑定的智能体；agentId 为空返回 null（表示不绑定） */
    public AgentEntity requireBindable(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return null;
        }
        AgentEntity agent = agentRepository.findById(agentId.strip())
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + agentId));
        if (!BINDABLE_STATUS.contains(agent.getStatus())) {
            throw BizException.badRequest("智能体「" + agent.getName() + "」当前状态为"
                    + agent.getStatus() + "，仅已上线或灰度中的智能体可绑定任务");
        }
        return agent;
    }

    /** 读取任务绑定的智能体（不做状态校验，供规划/重规划内部使用）；未绑定返回 null */
    public AgentEntity loadAgent(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return null;
        }
        return agentRepository.findById(agentId.strip()).orElse(null);
    }

    /**
     * 智能体登记工具与已上架 MCP 服务的匹配结果。
     *
     * @param ref         工具引用（serviceCode.toolName），规划提示词与计划步骤 toolName 使用该格式
     * @param toolName    MCP 工具名
     * @param description 工具描述（供规划提示词说明用途）
     */
    public record McpToolRef(String ref, String toolName, String description) {
    }

    /**
     * 解析智能体登记的工具清单，匹配出当前已上架 MCP 服务的可调用工具。
     *
     * <p>智能体 toolsJson 是自由文本列表：登记条目可能是精确工具名（send_text_message）、
     * 「服务码.工具名」引用（meeting.send_text_message），也可能是描述性文字。
     * 匹配规则：先精确匹配，再做包含式模糊匹配（条目或工具名互含），都命中不了就忽略，
     * 保证描述性文字不会产生不可执行的引用。</p>
     */
    public List<McpToolRef> mcpToolsFor(AgentEntity agent) {
        List<String> entries = stringList(agent == null ? null : agent.getToolsJson());
        if (entries.isEmpty()) {
            return List.of();
        }
        // 只取已上架服务：调试中 / 已下架的服务不允许任务引用，执行期必然失败
        Map<String, String> serviceCodeById = new HashMap<>();
        for (McpServiceEntity service : mcpServiceRepository.findAll()) {
            if ("已上架".equals(service.getStatus())) {
                serviceCodeById.put(service.getId(), service.getCode());
            }
        }
        if (serviceCodeById.isEmpty()) {
            return List.of();
        }
        List<McpToolRef> matched = new ArrayList<>();
        for (McpToolEntity tool : mcpToolRepository.findAll()) {
            String serviceCode = serviceCodeById.get(tool.getServiceId());
            if (serviceCode == null || serviceCode.isBlank()) {
                continue;
            }
            String ref = serviceCode + "." + tool.getName();
            for (String entry : entries) {
                if (entry.equalsIgnoreCase(tool.getName())
                        || entry.equalsIgnoreCase(ref)
                        // 模糊匹配：登记条目含工具名，或工具名含登记条目（条目至少 2 字避免单字误命中）
                        || (entry.length() >= 2 && (tool.getName().contains(entry) || entry.contains(tool.getName())))) {
                    matched.add(new McpToolRef(ref, tool.getName(), tool.getDescription()));
                    break;
                }
            }
        }
        return matched;
    }

    /** 智能体绑定的知识库 ID 清单（解析失败返回空列表） */
    public List<String> knowledgeIds(AgentEntity agent) {
        return stringList(agent == null ? null : agent.getKnowledgeIdsJson());
    }

    /** 智能体角色提示词摘要：注入规划提示词用，超长截断 */
    public String promptSnippet(AgentEntity agent) {
        if (agent == null || agent.getPrompt() == null || agent.getPrompt().isBlank()) {
            return "";
        }
        String prompt = agent.getPrompt().strip().replaceAll("\\s+", " ");
        return prompt.length() > PROMPT_SNIPPET_LIMIT
                ? prompt.substring(0, PROMPT_SNIPPET_LIMIT) + "…"
                : prompt;
    }

    /** 智能体能力清单（解析失败返回空列表） */
    public List<String> capabilities(AgentEntity agent) {
        return stringList(agent == null ? null : agent.getCapabilitiesJson());
    }

    /**
     * 智能体自动推荐：把任务目标与候选智能体（名称/形态/描述/能力）交给模型匹配。
     *
     * <p>匹配不上或模型异常都返回 empty，前端表现为「不预填」，不阻塞创建流程。</p>
     */
    public Optional<TaskDtos.AgentRecommendView> recommend(String goal) {
        List<AgentEntity> candidates = new ArrayList<>();
        for (AgentEntity agent : agentRepository.findAllByOrderByUpdatedAtDesc()) {
            if (BINDABLE_STATUS.contains(agent.getStatus())) {
                candidates.add(agent);
            }
            if (candidates.size() >= 20) {
                break;
            }
        }
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < candidates.size(); i++) {
            AgentEntity agent = candidates.get(i);
            list.append(i + 1).append(". id=").append(agent.getId())
                    .append(" | 名称=").append(agent.getName())
                    .append(" | 形态=").append(agent.getForm())
                    .append(" | 描述=").append(agent.getDescription() == null ? "" : agent.getDescription())
                    .append(" | 能力=").append(String.join("、", capabilities(agent)))
                    .append('\n');
        }
        String system = """
                你是智能体调度器。根据任务目标从候选智能体中选出最合适的一个。
                候选智能体：
                """ + list + """
                判断标准：智能体的描述与能力是否覆盖任务目标所需要做的事。
                没有任何一个智能体贴合目标时，agentId 返回 null。
                只输出 JSON，不要输出其它内容：
                {"agentId":"智能体 id 或 null","reason":"不超过 30 字的推荐理由"}
                """;
        try {
            // 推理模型的思考链同样计入 max_tokens：预算过小会只返回思考、正文为空，
            // 因此先给小预算（响应快），正文为空或解析失败时放大预算再试
            int[] budgets = {2000, 8000, 32000, 128000};
            for (int maxTokens : budgets) {
                ModelDtos.ChatResult result = modelRouterService.chat(
                        null, system, goal, List.of(), 0, 0.2, maxTokens);
                String content = result.content() == null ? "" : result.content().strip();
                if (content.isEmpty()) {
                    log.info("智能体推荐正文为空（仅返回思考），放大输出预算重试：maxTokens={}", maxTokens);
                    continue;
                }
                JsonNode root = parseJson(content);
                if (root == null) {
                    continue;
                }
                String agentId = root.path("agentId").asText("").strip();
                if (agentId.isEmpty() || "null".equalsIgnoreCase(agentId)) {
                    return Optional.empty();
                }
                AgentEntity agent = agentRepository.findById(agentId).orElse(null);
                if (agent == null || !BINDABLE_STATUS.contains(agent.getStatus())) {
                    return Optional.empty();
                }
                return Optional.of(new TaskDtos.AgentRecommendView(
                        agent.getId(), agent.getName(),
                        root.path("reason").asText("与目标匹配")));
            }
            return Optional.empty();
        } catch (Exception e) {
            log.warn("智能体推荐失败（忽略并返回空）：{}", e.getMessage());
            return Optional.empty();
        }
    }

    /** 解析字符串数组 JSON（非法或为空返回空列表） */
    private List<String> stringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
            if (list == null) {
                return List.of();
            }
            List<String> trimmed = new ArrayList<>();
            for (String item : list) {
                if (item != null && !item.isBlank()) {
                    trimmed.add(item.strip());
                }
            }
            return trimmed;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 解析 JSON 对象（非法返回 null） */
    private JsonNode parseJson(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(content);
        } catch (Exception e) {
            return null;
        }
    }

    /** 工具引用按登记顺序去重整理（保留首个描述） */
    public Map<String, String> toToolMap(List<McpToolRef> refs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (McpToolRef ref : refs) {
            map.putIfAbsent(ref.ref(), ref.description() == null ? "" : ref.description());
        }
        return map;
    }

    /** MCP 调用结果转字符串（供工具步骤输出摘要） */
    public static String resultText(McpDtos.InvokeResult result) {
        Object payload = result.result();
        if (payload == null) {
            return result.error() == null ? "调用成功但无返回内容" : result.error();
        }
        if (payload instanceof JsonNode node) {
            return node.toString();
        }
        return String.valueOf(payload);
    }
}
