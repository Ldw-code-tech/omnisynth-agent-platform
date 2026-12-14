package com.omnisynth.knowledge.source;

import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 数据源注册中心（T-M17-08）。
 *
 * <p>按编码路由到具体适配器；新增数据源只需新增 Spring 组件，
 * 本类与知识库服务均无需改动。</p>
 */
@Component
public class SourceRegistry {

    private final List<SourceAdapter> adapters;

    public SourceRegistry(List<SourceAdapter> adapters) {
        this.adapters = adapters;
    }

    /** 全部数据源描述：前端「接入数据源」下拉使用 */
    public List<KnowledgeDtos.SourceView> list() {
        return adapters.stream().map(SourceAdapter::view).toList();
    }

    /** 按编码取适配器，未注册则报 400 */
    public SourceAdapter require(String code) {
        return adapters.stream()
                .filter(a -> a.code().equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> BizException.badRequest("未知数据源：" + code));
    }

    public boolean exists(String code) {
        return adapters.stream().anyMatch(a -> a.code().equalsIgnoreCase(code));
    }
}
