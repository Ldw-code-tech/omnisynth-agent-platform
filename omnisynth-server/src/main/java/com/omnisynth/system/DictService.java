package com.omnisynth.system;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 字典管理服务：字典类型与字典项的增删改查、下拉选项供给。
 *
 * <p>业务约定：</p>
 * <ul>
 *   <li>字典类型编码创建后不可修改，前端可按编码稳定缓存选项；</li>
 *   <li>同一字典类型下字典项 value 唯一，重复提交直接拒绝；</li>
 *   <li>删除字典类型时一并删除其下字典项，并写入审计日志；</li>
 *   <li>选项接口仅返回「启用」的类型与字典项，停用数据不进入业务下拉。</li>
 * </ul>
 */
@Service
public class DictService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final DictTypeRepository dictTypeRepository;
    private final DictItemRepository dictItemRepository;
    private final AuditService auditService;

    public DictService(DictTypeRepository dictTypeRepository, DictItemRepository dictItemRepository,
                       AuditService auditService) {
        this.dictTypeRepository = dictTypeRepository;
        this.dictItemRepository = dictItemRepository;
        this.auditService = auditService;
    }

    /* ============================================================
     * 字典类型
     * ============================================================ */

    /** 字典类型列表：按创建时间升序，附带字典项数量 */
    @Transactional(readOnly = true)
    public List<DictDtos.DictTypeView> listTypes() {
        return dictTypeRepository.findAll().stream()
                .map(this::toTypeView)
                .sorted((a, b) -> a.createdAt().compareTo(b.createdAt()))
                .toList();
    }

    @Transactional
    public DictDtos.DictTypeView createType(DictDtos.DictTypeCreateRequest request) {
        String code = request.code().trim();
        if (dictTypeRepository.existsByCode(code)) {
            throw BizException.conflict("字典编码已存在：" + code);
        }
        DictTypeEntity entity = new DictTypeEntity();
        entity.setId(Ids.next("dt"));
        entity.setCode(code);
        entity.setName(request.name().trim());
        entity.setDescription(request.description());
        entity.setStatus(defaultIfBlank(request.status(), "启用"));
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        dictTypeRepository.save(entity);
        auditService.success("新建字典类型", entity.getName(), "字典管理", "编码 " + code);
        return toTypeView(entity);
    }

    @Transactional
    public DictDtos.DictTypeView updateType(String id, DictDtos.DictTypeUpdateRequest request) {
        DictTypeEntity entity = requireType(id);
        entity.setName(request.name().trim());
        entity.setDescription(request.description());
        if (request.status() != null && !request.status().isBlank()) {
            entity.setStatus(request.status());
        }
        entity.setUpdatedAt(LocalDateTime.now());
        dictTypeRepository.save(entity);
        auditService.success("修改字典类型", entity.getName(), "字典管理", "编码 " + entity.getCode());
        return toTypeView(entity);
    }

    /**
     * 删除字典类型：连同其下全部字典项一并删除。
     * 字典为纯配置数据、无业务外键引用，级联删除可避免遗留孤儿字典项。
     */
    @Transactional
    public void deleteType(String id) {
        DictTypeEntity entity = requireType(id);
        long itemCount = dictItemRepository.countByTypeCode(entity.getCode());
        dictItemRepository.deleteByTypeCode(entity.getCode());
        dictTypeRepository.delete(entity);
        auditService.success("删除字典类型", entity.getName(), "字典管理",
                "编码 " + entity.getCode() + "，连同删除字典项 " + itemCount + " 条");
    }

    /* ============================================================
     * 字典项
     * ============================================================ */

    /** 某字典类型的字典项列表：按排序值升序 */
    @Transactional(readOnly = true)
    public List<DictDtos.DictItemView> listItems(String typeCode) {
        return dictItemRepository.findAllByTypeCodeOrderBySortOrderAsc(typeCode).stream()
                .map(this::toItemView)
                .toList();
    }

    @Transactional
    public DictDtos.DictItemView createItem(DictDtos.DictItemCreateRequest request) {
        String typeCode = request.typeCode().trim();
        if (!dictTypeRepository.existsByCode(typeCode)) {
            throw BizException.notFound("字典类型不存在：" + typeCode);
        }
        String value = request.value().trim();
        if (dictItemRepository.findByTypeCodeAndValue(typeCode, value).isPresent()) {
            throw BizException.conflict("该字典下字典项值已存在：" + value);
        }
        DictItemEntity entity = new DictItemEntity();
        entity.setId(Ids.next("di"));
        entity.setTypeCode(typeCode);
        entity.setLabel(request.label().trim());
        entity.setValue(value);
        entity.setSortOrder(request.sortOrder());
        entity.setStatus(defaultIfBlank(request.status(), "启用"));
        entity.setDescription(request.description());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        dictItemRepository.save(entity);
        auditService.success("新建字典项", entity.getLabel(), "字典管理", "字典 " + typeCode + " 值 " + value);
        return toItemView(entity);
    }

    @Transactional
    public DictDtos.DictItemView updateItem(String id, DictDtos.DictItemUpdateRequest request) {
        DictItemEntity entity = requireItem(id);
        String value = request.value().trim();
        if (dictItemRepository.existsByTypeCodeAndValueAndIdNot(entity.getTypeCode(), value, id)) {
            throw BizException.conflict("该字典下字典项值已存在：" + value);
        }
        entity.setLabel(request.label().trim());
        entity.setValue(value);
        entity.setSortOrder(request.sortOrder());
        if (request.status() != null && !request.status().isBlank()) {
            entity.setStatus(request.status());
        }
        entity.setDescription(request.description());
        entity.setUpdatedAt(LocalDateTime.now());
        dictItemRepository.save(entity);
        auditService.success("修改字典项", entity.getLabel(), "字典管理", "字典 " + entity.getTypeCode() + " 值 " + value);
        return toItemView(entity);
    }

    @Transactional
    public void deleteItem(String id) {
        DictItemEntity entity = requireItem(id);
        dictItemRepository.delete(entity);
        auditService.success("删除字典项", entity.getLabel(), "字典管理", "字典 " + entity.getTypeCode() + " 值 " + entity.getValue());
    }

    /* ============================================================
     * 种子数据（仅供 DataInitializer 首次初始化调用，不写审计）
     * ============================================================ */

    /**
     * 判断字典是否为空表。
     *
     * <p>供种子初始化判断是否需要灌入内置字典，避免覆盖管理员已维护的数据。</p>
     */
    public boolean isEmpty() {
        return dictTypeRepository.count() == 0;
    }

    /**
     * 写入一个内置字典类型（不写审计，仅供首次初始化）。
     *
     * @param code        字典编码
     * @param name        字典名称
     * @param description 备注说明
     * @return 落库后的实体编码，便于随后写入字典项
     */
    @Transactional
    public String seedType(String code, String name, String description) {
        DictTypeEntity entity = new DictTypeEntity();
        entity.setId(Ids.next("dt"));
        entity.setCode(code);
        entity.setName(name);
        entity.setDescription(description);
        entity.setStatus("启用");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        dictTypeRepository.save(entity);
        return code;
    }

    /**
     * 写入一个内置字典项（不写审计，仅供首次初始化）。
     *
     * @param typeCode  所属字典编码
     * @param label     展示文案
     * @param value     实际值
     * @param sortOrder 排序值
     */
    @Transactional
    public void seedItem(String typeCode, String label, String value, int sortOrder) {
        DictItemEntity entity = new DictItemEntity();
        entity.setId(Ids.next("di"));
        entity.setTypeCode(typeCode);
        entity.setLabel(label);
        entity.setValue(value);
        entity.setSortOrder(sortOrder);
        entity.setStatus("启用");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        dictItemRepository.save(entity);
    }

    /* ============================================================
     * 下拉选项供给
     * ============================================================ */

    /** 单编码取启用选项：类型停用或不存在时返回空列表，业务页面可安全渲染 */
    @Transactional(readOnly = true)
    public List<DictDtos.DictOption> options(String code) {
        if (!isEnabledType(code)) {
            return List.of();
        }
        return dictItemRepository.findAllByTypeCodeAndStatusOrderBySortOrderAsc(code, "启用").stream()
                .map(i -> new DictDtos.DictOption(i.getLabel(), i.getValue()))
                .toList();
    }

    /** 批量取启用选项：key 为字典编码，一次请求覆盖页面全部下拉 */
    @Transactional(readOnly = true)
    public Map<String, List<DictDtos.DictOption>> optionsBatch(List<String> codes) {
        Map<String, List<DictDtos.DictOption>> result = new LinkedHashMap<>();
        if (codes == null) {
            return result;
        }
        for (String code : codes) {
            result.put(code, options(code));
        }
        return result;
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private boolean isEnabledType(String code) {
        return dictTypeRepository.findByCode(code)
                .map(t -> "启用".equals(t.getStatus()))
                .orElse(false);
    }

    private DictTypeEntity requireType(String id) {
        return dictTypeRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("字典类型不存在：" + id));
    }

    private DictItemEntity requireItem(String id) {
        return dictItemRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("字典项不存在：" + id));
    }

    private DictDtos.DictTypeView toTypeView(DictTypeEntity entity) {
        return new DictDtos.DictTypeView(
                entity.getId(),
                entity.getCode(),
                entity.getName(),
                entity.getDescription(),
                entity.getStatus(),
                (int) dictItemRepository.countByTypeCode(entity.getCode()),
                formatTime(entity.getCreatedAt()),
                formatTime(entity.getUpdatedAt())
        );
    }

    private DictDtos.DictItemView toItemView(DictItemEntity entity) {
        return new DictDtos.DictItemView(
                entity.getId(),
                entity.getTypeCode(),
                entity.getLabel(),
                entity.getValue(),
                entity.getSortOrder(),
                entity.getStatus(),
                entity.getDescription(),
                formatTime(entity.getCreatedAt()),
                formatTime(entity.getUpdatedAt())
        );
    }

    private String formatTime(LocalDateTime time) {
        return time == null ? "" : TIME_FMT.format(time);
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
