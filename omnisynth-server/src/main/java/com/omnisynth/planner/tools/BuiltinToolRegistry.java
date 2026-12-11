package com.omnisynth.planner.tools;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 内置工具注册表（T-M2-05）。
 *
 * <p>Spring 启动时自动收集所有 {@link BuiltinTool} 实现（按 {@link #name()} 建索引），
 * 执行器（T-M2-04）只依赖本注册表按名分派，新增工具无需改动执行器。</p>
 *
 * <h3>与规划器的关系</h3>
 * <p>{@link com.omnisynth.planner.PlannerService#BUILTIN_TOOLS} 是提示词里给模型看的
 * 工具清单（名称 + 中文说明），本注册表是运行时真正可调用的实现。
 * 两者必须保持一致：{@link #missingFromRegistry(List)} 用于启动期自检，
 * 发现「提示词里有、实现里没有」的工具时打警告，避免计划生成成功但执行必然失败。</p>
 */
@Component
public class BuiltinToolRegistry {

    /** 工具索引：保留注册顺序便于前端稳定展示 */
    private final Map<String, BuiltinTool> tools = new LinkedHashMap<>();

    public BuiltinToolRegistry(List<BuiltinTool> implementations) {
        if (implementations != null) {
            for (BuiltinTool tool : implementations) {
                if (tool == null || tool.name() == null || tool.name().isBlank()) {
                    continue;
                }
                BuiltinTool previous = tools.putIfAbsent(tool.name(), tool);
                if (previous != null) {
                    // 同名工具即配置错误：保留先注册者，暴露问题而不是静默覆盖
                    throw new IllegalStateException("内置工具名重复注册：" + tool.name());
                }
            }
        }
    }

    /** 按名取工具（未注册返回空） */
    public Optional<BuiltinTool> get(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(tools.get(name.strip()));
    }

    /** 按名取工具（未注册直接抛确定性失败，执行器据此进入降级/人工） */
    public BuiltinTool require(String name) throws ToolException {
        return get(name).orElseThrow(() -> ToolException.fatal("未注册的内置工具：" + name));
    }

    /** 是否已注册 */
    public boolean contains(String name) {
        return get(name).isPresent();
    }

    /** 已注册工具清单（前端「可用工具」展示与提示词校对用） */
    public List<ToolDescriptor> list() {
        return tools.values().stream()
                .map(tool -> new ToolDescriptor(tool.name(), tool.label(), tool.irreversible()))
                .toList();
    }

    /** 工具描述 */
    public record ToolDescriptor(String name, String label, boolean irreversible) {
    }

    /**
     * 自检：提示词声明的工具名集合中，哪些没有运行时实现。
     *
     * @param declaredNames 提示词侧声明的工具名
     * @return 缺失的工具名（为空表示完全一致）
     */
    public List<String> missingFromRegistry(List<String> declaredNames) {
        if (declaredNames == null || declaredNames.isEmpty()) {
            return List.of();
        }
        return declaredNames.stream()
                .filter(name -> !contains(name))
                .toList();
    }
}
