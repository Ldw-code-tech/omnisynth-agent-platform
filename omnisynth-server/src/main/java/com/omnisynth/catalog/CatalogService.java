package com.omnisynth.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/**
 * 组件中心与原子库服务。
 */
@Service
public class CatalogService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<String> COMPONENT_CATEGORIES = Set.of(
            "RAG", "工具适配", "HITL", "安全脱敏", "多模态", "留痕审计");
    private static final Set<String> ATOM_CATEGORIES = Set.of(
            "知识问答", "内容生成", "审核检测", "数据分析");

    private final ComponentRepository componentRepository;
    private final AtomRepository atomRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public CatalogService(ComponentRepository componentRepository, AtomRepository atomRepository,
                          AuditService auditService, ObjectMapper objectMapper) {
        this.componentRepository = componentRepository;
        this.atomRepository = atomRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /* ============================ 组件 ============================ */

    @Transactional(readOnly = true)
    public List<CatalogDtos.ComponentView> listComponents(String category) {
        return componentRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(c -> category == null || category.isBlank() || category.equals(c.getCategory()))
                .map(this::toComponentView).toList();
    }

    @Transactional
    public CatalogDtos.ComponentView createComponent(CatalogDtos.ComponentRequest request) {
        String name = request.name().trim();
        if (componentRepository.existsByName(name)) {
            throw BizException.conflict("组件名称已存在：" + name);
        }
        ComponentEntity entity = new ComponentEntity();
        entity.setId(Ids.next("comp"));
        applyComponent(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
        componentRepository.save(entity);
        auditService.success("新建组件", entity.getName(), "组件", entity.getCategory());
        return toComponentView(entity);
    }

    @Transactional
    public CatalogDtos.ComponentView updateComponent(String id, CatalogDtos.ComponentRequest request) {
        ComponentEntity entity = componentRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("组件不存在：" + id));
        applyComponent(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
        componentRepository.save(entity);
        auditService.success("更新组件", entity.getName(), "组件", entity.getStatus());
        return toComponentView(entity);
    }

    @Transactional
    public void deleteComponent(String id) {
        ComponentEntity entity = componentRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("组件不存在：" + id));
        componentRepository.delete(entity);
        auditService.success("删除组件", entity.getName(), "组件", id);
    }

    /* ============================ 原子 ============================ */

    @Transactional(readOnly = true)
    public List<CatalogDtos.AtomView> listAtoms(String category) {
        return atomRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(a -> category == null || category.isBlank() || category.equals(a.getCategory()))
                .map(this::toAtomView).toList();
    }

    @Transactional
    public CatalogDtos.AtomView createAtom(CatalogDtos.AtomRequest request) {
        String name = request.name().trim();
        if (atomRepository.existsByName(name)) {
            throw BizException.conflict("原子组件名称已存在：" + name);
        }
        AtomEntity entity = new AtomEntity();
        entity.setId(Ids.next("atom"));
        applyAtom(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
        atomRepository.save(entity);
        auditService.success("新建原子组件", entity.getName(), "原子组件", entity.getCategory());
        return toAtomView(entity);
    }

    @Transactional
    public CatalogDtos.AtomView updateAtom(String id, CatalogDtos.AtomRequest request) {
        AtomEntity entity = atomRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("原子组件不存在：" + id));
        applyAtom(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
        atomRepository.save(entity);
        auditService.success("更新原子组件", entity.getName(), "原子组件", entity.getStatus());
        return toAtomView(entity);
    }

    @Transactional
    public void deleteAtom(String id) {
        AtomEntity entity = atomRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("原子组件不存在：" + id));
        atomRepository.delete(entity);
        auditService.success("删除原子组件", entity.getName(), "原子组件", id);
    }

    @Transactional(readOnly = true)
    public CatalogDtos.StatsView stats() {
        long components = componentRepository.count();
        long atoms = atomRepository.count();
        long online = componentRepository.findAll().stream()
                .filter(c -> "已上架".equals(c.getStatus())).count();
        long calls = componentRepository.findAll().stream().mapToLong(ComponentEntity::getCalls).sum();
        return new CatalogDtos.StatsView(components, atoms, online, calls);
    }

    /* ============================ 内部 ============================ */

    private void applyComponent(ComponentEntity entity, CatalogDtos.ComponentRequest request) {
        if (!COMPONENT_CATEGORIES.contains(request.category())) {
            throw BizException.badRequest("不支持的组件分类：" + request.category());
        }
        entity.setName(request.name().trim());
        entity.setCategory(request.category());
        entity.setVersion(defaultIfBlank(request.version(), "v1.0"));
        entity.setDescription(request.description());
        entity.setDependenciesJson(write(request.dependencies()));
        entity.setStatus(defaultIfBlank(request.status(), "待上架"));
        if (request.calls() != null) {
            entity.setCalls(Math.max(0, request.calls()));
        }
        if (request.successRate() != null) {
            entity.setSuccessRate(request.successRate());
        }
    }

    private void applyAtom(AtomEntity entity, CatalogDtos.AtomRequest request) {
        if (!ATOM_CATEGORIES.contains(request.category())) {
            throw BizException.badRequest("不支持的原子分类：" + request.category());
        }
        entity.setName(request.name().trim());
        entity.setCategory(request.category());
        entity.setEngine(defaultIfBlank(request.engine(), "本地引擎"));
        entity.setDescription(request.description());
        entity.setVersion(defaultIfBlank(request.version(), "v1.0"));
        entity.setStatus(defaultIfBlank(request.status(), "可用"));
        if (request.calls() != null) {
            entity.setCalls(Math.max(0, request.calls()));
        }
        if (request.p95() != null) {
            entity.setP95(Math.max(0, request.p95()));
        }
        if (request.successRate() != null) {
            entity.setSuccessRate(request.successRate());
        }
    }

    private CatalogDtos.ComponentView toComponentView(ComponentEntity entity) {
        return new CatalogDtos.ComponentView(entity.getId(), entity.getName(), entity.getCategory(),
                entity.getVersion(), entity.getDescription(), readList(entity.getDependenciesJson()),
                entity.getCalls(), entity.getSuccessRate(), entity.getStatus(),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT));
    }

    private CatalogDtos.AtomView toAtomView(AtomEntity entity) {
        return new CatalogDtos.AtomView(entity.getId(), entity.getName(), entity.getCategory(),
                entity.getEngine(), entity.getDescription(), entity.getVersion(),
                entity.getCalls(), entity.getP95(), entity.getSuccessRate(), entity.getStatus(),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT));
    }

    private List<String> readList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private String write(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values == null ? List.of() : values);
        } catch (Exception e) {
            return "[]";
        }
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
