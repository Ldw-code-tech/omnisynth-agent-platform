package com.omnisynth.model;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 大模型台账仓储。
 */
public interface LlmModelRepository extends JpaRepository<LlmModelEntity, String> {

    /** 按优先级升序排列，数字越小越优先 */
    List<LlmModelEntity> findAllByOrderByPriorityAsc();

    /** 只取启用模型：路由候选池 */
    List<LlmModelEntity> findByStatusOrderByPriorityAsc(String status);

    /** 按 LiteLLM 别名定位，兼容前端传入 modelId */
    Optional<LlmModelEntity> findByModelId(String modelId);

    /** 按展示名定位，兼容工作流配置中直接写模型名称 */
    Optional<LlmModelEntity> findFirstByName(String name);

    boolean existsByName(String name);
}
