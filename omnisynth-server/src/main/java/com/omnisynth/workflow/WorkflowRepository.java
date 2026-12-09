package com.omnisynth.workflow;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/**
 * 工作流仓储。
 */
public interface WorkflowRepository extends JpaRepository<WorkflowEntity, String> {

    /** 调度中心等跨模块能力必须按租户读取工作流，避免跨租户引用 DSL */
    Optional<WorkflowEntity> findByIdAndTenantId(String id, String tenantId);

    /** 广场检索：按状态、业务域、关键词组合查询（关键词对名称/责任人/描述做模糊匹配） */
    @Query("""
            select w from WorkflowEntity w
            where (:status is null or w.status = :status)
              and (:domain is null or w.domain = :domain)
              and (:kw is null or lower(w.name) like lower(concat('%', :kw, '%'))
                   or lower(w.owner) like lower(concat('%', :kw, '%'))
                   or lower(w.description) like lower(concat('%', :kw, '%')))
            order by w.runs desc
            """)
    List<WorkflowEntity> search(@Param("status") String status,
                                @Param("domain") String domain,
                                @Param("kw") String kw);

    /** 我的草稿：按责任人 + 草稿状态查询 */
    List<WorkflowEntity> findByOwnerAndStatusOrderByUpdatedAtDesc(String owner, String status);

    /** 用量排行：按运行次数倒序 */
    List<WorkflowEntity> findTop10ByStatusOrderByRunsDesc(String status);
}
