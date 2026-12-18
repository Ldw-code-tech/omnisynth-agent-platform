package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionDtos;
import com.omnisynth.engine.ExecutionService;
import com.omnisynth.mcp.McpDtos;
import com.omnisynth.mcp.McpGatewayService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 技能执行分派（T-M3-05）。
 *
 * <p>技能本身不产生新的执行引擎，只按 {@link SkillMeta#runtime()} 把调用转给既有链路：</p>
 * <ul>
 *   <li>{@code ATOM} → {@link AtomRuntime}，同步返回；</li>
 *   <li>{@code WORKFLOW} → {@link ExecutionService}，返回执行 ID 供前端订阅进度；</li>
 *   <li>{@code TOOL} → {@link McpGatewayService}，按服务引用调用已有工具。</li>
 * </ul>
 *
 * <p>三条链路都先做输入契约校验：缺必填字段直接 400，错误信息带字段名，
 * 避免把残缺入参送进模型或工作流后再排查。</p>
 */
@Service
public class SkillExecutionService {

    private static final Logger log = LoggerFactory.getLogger(SkillExecutionService.class);

    /** 工具运行时允许的服务引用前缀，兼容内置工具与 MCP 服务 */
    private static final String BUILTIN_TOOL_PREFIX = "builtin";

    private final ComponentRepository componentRepository;
    private final AtomRuntime atomRuntime;
    private final ExecutionService executionService;
    private final McpGatewayService mcpGatewayService;
    private final ObjectMapper objectMapper;

    public SkillExecutionService(ComponentRepository componentRepository, AtomRuntime atomRuntime,
                                 ExecutionService executionService, McpGatewayService mcpGatewayService,
                                 ObjectMapper objectMapper) {
        this.componentRepository = componentRepository;
        this.atomRuntime = atomRuntime;
        this.executionService = executionService;
        this.mcpGatewayService = mcpGatewayService;
        this.objectMapper = objectMapper;
    }

    /**
     * 按组件 ID 执行技能。
     *
     * @param componentId 组件 ID（技能即挂了 skillMeta 的组件）
     * @param input       符合技能输入契约的入参
     */
    @Transactional(readOnly = true)
    public SkillRunResult execute(String componentId, Map<String, Object> input) {
        ComponentEntity entity = componentRepository.findById(componentId)
                .orElseThrow(() -> BizException.notFound("组件不存在：" + componentId));
        return execute(entity, input);
    }

    /**
     * 按 @别名执行技能，供对话链路使用。
     *
     * @param alias 技能别名，不含 @
     */
    @Transactional(readOnly = true)
    public SkillRunResult executeByAlias(String alias, Map<String, Object> input) {
        ComponentEntity entity = findByAlias(alias);
        if (entity == null) {
            throw BizException.notFound("未找到技能：" + alias);
        }
        return execute(entity, input);
    }

    /** 读取组件实体，不存在抛 404；供扫描与执行共用 */
    @Transactional(readOnly = true)
    public ComponentEntity findEntity(String componentId) {
        return componentRepository.findById(componentId)
                .orElseThrow(() -> BizException.notFound("技能不存在：" + componentId));
    }

    /** 按别名查技能，供对话路由与技能广场复用 */
    @Transactional(readOnly = true)
    public ComponentEntity findByAlias(String alias) {
        if (alias == null || alias.isBlank()) {
            return null;
        }
        String target = alias.trim().replaceFirst("^@", "");
        for (ComponentEntity candidate : findAllSkillEntities()) {
            SkillMeta meta = readMeta(candidate);
            if (meta != null && target.equals(meta.alias())) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * 全部挂了技能元数据的组件（含已下架）。
     *
     * <p>供 {@link SkillRefResolver} 做别名与触发条件匹配，未做状态过滤——
     * 下架技能需要能被点名并提示「已下架」，而不是查无此技能。</p>
     */
    @Transactional(readOnly = true)
    public List<ComponentEntity> findAllSkillEntities() {
        List<ComponentEntity> result = new ArrayList<>();
        for (ComponentEntity candidate : componentRepository.findAll()) {
            SkillMeta meta = readMeta(candidate);
            if (meta != null && meta.isSkill()) {
                result.add(candidate);
            }
        }
        return result;
    }

    /** 读取组件上的技能元数据；脏 JSON 降级为 null（非技能），不抛 500 */
    public SkillMeta readMeta(ComponentEntity entity) {
        return readSkillMeta(entity);
    }

    private SkillRunResult execute(ComponentEntity entity, Map<String, Object> input) {
        SkillMeta meta = readSkillMeta(entity);
        if (meta == null || !meta.isSkill()) {
            throw BizException.badRequest("该组件不是技能形态，无法按技能执行：" + entity.getName());
        }
        if ("已下架".equals(entity.getStatus())) {
            throw BizException.conflict("技能已下架，暂不可调用：" + entity.getName());
        }
        Map<String, Object> args = input == null ? Map.of() : input;
        validateInputs(meta, args);

        long start = System.currentTimeMillis();
        Map<String, Object> output;
        String executionId = null;

        switch (meta.runtime()) {
            case ATOM -> {
                AtomRuntime.ExecutionResult result = atomRuntime.execute(meta.atomId(), args);
                output = result.output();
            }
            case WORKFLOW -> {
                ExecutionDtos.ExecutionDto run = executionService.run(meta.workflowId(),
                        new ExecutionDtos.RunRequest(args, "skill@" + meta.alias()));
                executionId = run.id();
                output = new LinkedHashMap<>();
                output.put("executionId", run.id());
                output.put("status", run.status());
                output.put("workflowName", run.workflowName());
            }
            case TOOL -> {
                McpDtos.InvokeResult result = mcpGatewayService.invokeByRef(
                        toolServiceRef(meta.toolName()), toolName(meta.toolName()), args);
                if (!result.ok()) {
                    throw BizException.badRequest("工具调用失败：" + result.error());
                }
                output = new LinkedHashMap<>();
                output.put("serviceName", result.serviceName());
                output.put("tool", result.tool());
                output.put("result", result.result());
            }
            default -> throw BizException.badRequest("不支持的技能运行时：" + meta.runtime());
        }

        long cost = System.currentTimeMillis() - start;
        log.info("技能执行完成 component={} alias={} runtime={} cost={}ms",
                entity.getId(), meta.alias(), meta.runtime(), cost);
        // skill trace（T-M10-02）：技能没有任务节点上下文，这里只记结构化日志作为观测旁路，
        // 节点级 trace 仍以工作流 / 任务执行链路为准，不新建技能调用表
        if (log.isDebugEnabled()) {
            log.debug("skill-trace type=skill target={} latencyMs={} traceId={} input={} output={}",
                    meta.alias(), cost, executionId, args.keySet(), output.keySet());
        }
        return new SkillRunResult(entity.getId(), meta.alias(), meta.runtime(), output, cost,
                executionId, outputWarnings(meta, output));
    }

    /**
     * 输入契约校验：只校验必填与空值，类型不做强转——
     * 强转容易把「1」悄悄变成 1，掩盖上游数据问题。
     */
    private void validateInputs(SkillMeta meta, Map<String, Object> args) {
        if (meta.inputs() == null) {
            return;
        }
        List<String> missing = new ArrayList<>();
        for (SkillMeta.SkillField field : meta.inputs()) {
            if (!field.required()) {
                continue;
            }
            Object value = args.get(field.name());
            if (value == null || (value instanceof String text && text.isBlank())) {
                missing.add(field.name());
            }
        }
        if (!missing.isEmpty()) {
            throw BizException.badRequest("技能「" + meta.alias() + "」缺少必填输入：" + String.join("、", missing));
        }
    }

    /** 输出契约只做提示，不阻断：模型偶尔少返回字段，直接失败会让上游无法降级 */
    private List<String> outputWarnings(SkillMeta meta, Map<String, Object> output) {
        List<String> warnings = new ArrayList<>();
        if (meta.outputs() == null) {
            return warnings;
        }
        for (SkillMeta.SkillField field : meta.outputs()) {
            if (field.required() && output.get(field.name()) == null) {
                warnings.add("输出缺少必填字段：" + field.name());
            }
        }
        return warnings;
    }

    /** 工具引用形如 {@code svc-1#web_fetch}，未带 # 时退回内置工具前缀 */
    private String toolServiceRef(String toolName) {
        if (toolName != null && toolName.contains("#")) {
            return toolName.substring(0, toolName.indexOf('#'));
        }
        return BUILTIN_TOOL_PREFIX;
    }

    private String toolName(String toolName) {
        if (toolName != null && toolName.contains("#")) {
            return toolName.substring(toolName.indexOf('#') + 1);
        }
        return toolName;
    }

    private SkillMeta readSkillMeta(ComponentEntity entity) {
        if (entity.getSkillMetaJson() == null || entity.getSkillMetaJson().isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(entity.getSkillMetaJson(), SkillMeta.class);
        } catch (Exception e) {
            log.warn("组件 {} 的技能元数据解析失败：{}", entity.getId(), e.getMessage());
            return null;
        }
    }

    /**
     * 技能执行结果。
     *
     * @param output      业务输出；工作流技能为执行句柄
     * @param executionId 工作流技能的执行 ID，其余为 null
     * @param warnings    输出契约提示，不阻断
     */
    public record SkillRunResult(
            String componentId,
            String alias,
            SkillMeta.RuntimeType runtime,
            Map<String, Object> output,
            long costMs,
            String executionId,
            List<String> warnings
    ) {
    }
}
