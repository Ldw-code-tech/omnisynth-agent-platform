package com.omnisynth.knowledge;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识库治理服务（T-KB-06）：文件夹树、标签与自定义元数据。
 *
 * <p>独立于 {@link KnowledgeService} 的原因：治理能力围绕「文档的组织与描述」，
 * 与入库、检索编排是两条不同的变更主线；独立成服务后检索侧只需读取元数据，
 * 不必关心文件夹/标签的维护细节。</p>
 */
@Service
public class KnowledgeGovernanceService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGovernanceService.class);
    /** 自定义元数据上限（与 WeKnora 口径一致：最多 20 项） */
    private static final int MAX_METADATA_ITEMS = 20;
    private static final int MAX_KEY_LENGTH = 50;
    private static final int MAX_VALUE_LENGTH = 500;

    private final KnowledgeBaseRepository baseRepository;
    private final KnowledgeDocRepository docRepository;
    private final KnowledgeFolderRepository folderRepository;
    private final KnowledgeTagRepository tagRepository;
    private final KnowledgeDocTagRepository docTagRepository;
    private final KnowledgePermissionService permissionService;
    private final TenantScope tenantScope;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public KnowledgeGovernanceService(KnowledgeBaseRepository baseRepository,
                                      KnowledgeDocRepository docRepository,
                                      KnowledgeFolderRepository folderRepository,
                                      KnowledgeTagRepository tagRepository,
                                      KnowledgeDocTagRepository docTagRepository,
                                      KnowledgePermissionService permissionService,
                                      TenantScope tenantScope,
                                      AuditService auditService,
                                      ObjectMapper objectMapper) {
        this.baseRepository = baseRepository;
        this.docRepository = docRepository;
        this.folderRepository = folderRepository;
        this.tagRepository = tagRepository;
        this.docTagRepository = docTagRepository;
        this.permissionService = permissionService;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /* ============================================================
     * 文件夹树
     * ============================================================ */

    /** 文件夹列表：平铺返回，path 表达层级，前端按 path/parentId 组树 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.FolderView> listFolders(String kbId) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        permissionService.requireRead(kb, ActorContext.get());
        Map<String, Long> counts = docRepository.findByKbIdOrderByUploadedAtDesc(kbId).stream()
                .filter(doc -> doc.getFolderId() != null && !doc.getFolderId().isBlank())
                .collect(Collectors.groupingBy(KnowledgeDocEntity::getFolderId, Collectors.counting()));
        return folderRepository.findByKbIdOrderBySortNoAscIdAsc(kbId).stream()
                .map(folder -> toFolderView(folder, counts.getOrDefault(folder.getId(), 0L)))
                .toList();
    }

    /** 新建文件夹：parentId 为空表示根目录，path 自动拼接 */
    @Transactional
    public KnowledgeDtos.FolderView createFolder(String kbId, KnowledgeDtos.FolderCreateRequest request) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        permissionService.requireManage(kb, ActorContext.get());
        String name = cleanName(request.name(), 200, "文件夹名称");
        String parentId = trimToNull(request.parentId());
        KnowledgeFolderEntity parent = parentId == null ? null : requireFolder(kbId, parentId);
        List<KnowledgeFolderEntity> siblings = folderRepository.findByKbIdOrderBySortNoAscIdAsc(kbId).stream()
                .filter(folder -> Objects.equals(folder.getParentId(), parentId))
                .toList();
        if (siblings.stream().anyMatch(folder -> folder.getName().equalsIgnoreCase(name))) {
            throw BizException.conflict("同级目录下已存在同名文件夹：" + name);
        }
        LocalDateTime now = LocalDateTime.now();
        KnowledgeFolderEntity folder = new KnowledgeFolderEntity();
        folder.setId(Ids.next("kfd"));
        folder.setKbId(kbId);
        folder.setParentId(parentId);
        folder.setName(name);
        folder.setPath((parent == null ? "" : parent.getPath()) + "/" + name);
        folder.setSortNo(request.sortNo() == null ? 0 : request.sortNo());
        folder.setCreatedAt(now);
        folder.setUpdatedAt(now);
        folderRepository.save(folder);
        auditService.success("新建知识库文件夹", kb.getName(), "知识库", folder.getPath());
        return toFolderView(folder, 0);
    }

    /** 更新/移动文件夹：改名、换父级、调排序；换父级时同步刷新子孙路径 */
    @Transactional
    public KnowledgeDtos.FolderView updateFolder(String kbId, String folderId,
                                                 KnowledgeDtos.FolderUpdateRequest request) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        permissionService.requireManage(kb, ActorContext.get());
        KnowledgeFolderEntity folder = requireFolder(kbId, folderId);
        List<KnowledgeFolderEntity> all = folderRepository.findByKbIdOrderBySortNoAscIdAsc(kbId);
        String newName = request.name() == null || request.name().isBlank()
                ? folder.getName() : cleanName(request.name(), 200, "文件夹名称");
        String newParentId = folder.getParentId();
        if (Boolean.TRUE.equals(request.moveToRoot())) {
            newParentId = null;
        } else if (request.parentId() != null) {
            newParentId = trimToNull(request.parentId());
        }
        KnowledgeFolderEntity newParent = null;
        if (newParentId != null) {
            if (newParentId.equals(folderId)) {
                throw BizException.badRequest("不能把文件夹移动到自身之下");
            }
            newParent = requireFolder(kbId, newParentId);
            // 防止移动到自己的子孙目录下形成环
            if (newParent.getPath().equals(folder.getPath())
                    || newParent.getPath().startsWith(folder.getPath() + "/")) {
                throw BizException.badRequest("不能把文件夹移动到其子目录下");
            }
        }
        String targetParentId = newParentId;
        boolean duplicated = all.stream()
                .filter(item -> !item.getId().equals(folderId))
                .filter(item -> Objects.equals(item.getParentId(), targetParentId))
                .anyMatch(item -> item.getName().equalsIgnoreCase(newName));
        if (duplicated) {
            throw BizException.conflict("同级目录下已存在同名文件夹：" + newName);
        }
        String oldPath = folder.getPath();
        String newPath = (newParent == null ? "" : newParent.getPath()) + "/" + newName;
        folder.setName(newName);
        folder.setParentId(newParentId);
        folder.setPath(newPath);
        if (request.sortNo() != null) {
            folder.setSortNo(request.sortNo());
        }
        folder.setUpdatedAt(LocalDateTime.now());
        folderRepository.save(folder);
        // 子孙目录路径前缀同步刷新，保证 path 始终等于「父路径 + 自身名称」
        if (!oldPath.equals(newPath)) {
            for (KnowledgeFolderEntity child : all) {
                if (child.getId().equals(folderId)) {
                    continue;
                }
                if (child.getPath().startsWith(oldPath + "/")) {
                    child.setPath(newPath + child.getPath().substring(oldPath.length()));
                    child.setUpdatedAt(LocalDateTime.now());
                    folderRepository.save(child);
                }
            }
        }
        long docCount = docRepository.findByKbIdOrderByUploadedAtDesc(kbId).stream()
                .filter(doc -> folderId.equals(doc.getFolderId())).count();
        auditService.success("更新知识库文件夹", kb.getName(), "知识库", oldPath + " → " + newPath);
        return toFolderView(folder, docCount);
    }

    /** 删除文件夹：非空（含子目录或文档）时拒绝，避免文档静默丢失归属 */
    @Transactional
    public void deleteFolder(String kbId, String folderId) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        permissionService.requireManage(kb, ActorContext.get());
        KnowledgeFolderEntity folder = requireFolder(kbId, folderId);
        if (folderRepository.countByParentId(folderId) > 0) {
            throw BizException.badRequest("文件夹下还有子文件夹，请先移动或删除子文件夹");
        }
        long docs = docRepository.findByKbIdOrderByUploadedAtDesc(kbId).stream()
                .filter(doc -> folderId.equals(doc.getFolderId())).count();
        if (docs > 0) {
            throw BizException.badRequest("文件夹下还有 " + docs + " 篇文档，请先移动后再删除");
        }
        folderRepository.delete(folder);
        auditService.success("删除知识库文件夹", kb.getName(), "知识库", folder.getPath());
    }

    /** 批量移动文档到指定文件夹；folderId 为空表示移到根目录 */
    @Transactional
    public int moveDocs(String kbId, KnowledgeDtos.DocBatchMoveRequest request) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        permissionService.requireManage(kb, ActorContext.get());
        List<String> docIds = distinct(request.docIds());
        if (docIds.isEmpty()) {
            throw BizException.badRequest("请选择要移动的文档");
        }
        String folderId = trimToNull(request.folderId());
        KnowledgeFolderEntity folder = folderId == null ? null : requireFolder(kbId, folderId);
        List<KnowledgeDocEntity> docs = loadDocs(kbId, docIds);
        for (KnowledgeDocEntity doc : docs) {
            doc.setFolderId(folder == null ? null : folder.getId());
        }
        docRepository.saveAll(docs);
        auditService.success("移动知识库文档", kb.getName(), "知识库",
                "移动 " + docs.size() + " 篇文档至 " + (folder == null ? "根目录" : folder.getPath()));
        return docs.size();
    }

    /* ============================================================
     * 标签
     * ============================================================ */

    /** 标签列表：租户级，附覆盖文档数 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.TagView> listTags() {
        String tenantId = tenantScope.currentTenantId();
        return tagRepository.findByTenantIdOrderByNameAsc(tenantId).stream()
                .map(this::toTagView)
                .toList();
    }

    /** 新建标签：租户内名称唯一 */
    @Transactional
    public KnowledgeDtos.TagView createTag(KnowledgeDtos.TagCreateRequest request) {
        String tenantId = tenantScope.currentTenantId();
        String name = cleanName(request.name(), 100, "标签名称");
        tagRepository.findByTenantIdAndName(tenantId, name).ifPresent(existing -> {
            throw BizException.conflict("标签已存在：" + name);
        });
        LocalDateTime now = LocalDateTime.now();
        KnowledgeTagEntity tag = new KnowledgeTagEntity();
        tag.setId(Ids.next("ktg"));
        tag.setTenantId(tenantId);
        tag.setName(name);
        tag.setColor(defaultIfBlank(request.color(), "#165DFF"));
        tag.setCreatedAt(now);
        tag.setUpdatedAt(now);
        tagRepository.save(tag);
        auditService.success("新建知识库标签", name, "知识库", "颜色=" + tag.getColor());
        return toTagView(tag);
    }

    /** 更新标签：改名或换颜色 */
    @Transactional
    public KnowledgeDtos.TagView updateTag(String tagId, KnowledgeDtos.TagUpdateRequest request) {
        String tenantId = tenantScope.currentTenantId();
        KnowledgeTagEntity tag = requireTag(tagId, tenantId);
        if (request.name() != null && !request.name().isBlank()) {
            String name = cleanName(request.name(), 100, "标签名称");
            if (!name.equals(tag.getName())) {
                tagRepository.findByTenantIdAndName(tenantId, name).ifPresent(existing -> {
                    if (!existing.getId().equals(tagId)) {
                        throw BizException.conflict("标签已存在：" + name);
                    }
                });
                tag.setName(name);
            }
        }
        if (request.color() != null && !request.color().isBlank()) {
            tag.setColor(request.color().trim());
        }
        tag.setUpdatedAt(LocalDateTime.now());
        tagRepository.save(tag);
        auditService.success("更新知识库标签", tag.getName(), "知识库", "颜色=" + tag.getColor());
        return toTagView(tag);
    }

    /** 删除标签：先清关联，再删字典 */
    @Transactional
    public void deleteTag(String tagId) {
        KnowledgeTagEntity tag = requireTag(tagId, tenantScope.currentTenantId());
        docTagRepository.deleteByTagId(tagId);
        tagRepository.delete(tag);
        auditService.success("删除知识库标签", tag.getName(), "知识库", "已清理关联文档标签");
    }

    /** 批量设置文档标签：以传入列表覆盖原标签，空列表表示清空 */
    @Transactional
    public int setDocTags(String kbId, KnowledgeDtos.DocBatchTagRequest request) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        permissionService.requireManage(kb, ActorContext.get());
        List<String> docIds = distinct(request.docIds());
        if (docIds.isEmpty()) {
            throw BizException.badRequest("请选择要打标签的文档");
        }
        List<String> tagIds = distinct(request.tagIds());
        String tenantId = tenantScope.currentTenantId();
        for (String tagId : tagIds) {
            requireTag(tagId, tenantId);
        }
        List<KnowledgeDocEntity> docs = loadDocs(kbId, docIds);
        docTagRepository.deleteByDocIdIn(docIds);
        List<KnowledgeDocTagEntity> links = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (KnowledgeDocEntity doc : docs) {
            for (String tagId : tagIds) {
                KnowledgeDocTagEntity link = new KnowledgeDocTagEntity();
                link.setId(Ids.next("kdt"));
                link.setDocId(doc.getId());
                link.setTagId(tagId);
                link.setCreatedAt(now);
                links.add(link);
            }
        }
        docTagRepository.saveAll(links);
        auditService.success("设置文档标签", kb.getName(), "知识库",
                "文档 " + docs.size() + " 篇 · 标签 " + tagIds.size() + " 个");
        return docs.size();
    }

    /* ============================================================
     * 自定义元数据
     * ============================================================ */

    /** 设置文档自定义元数据：整体覆盖，最多 20 项 */
    @Transactional
    public Map<String, String> updateMetadata(String kbId, String docId,
                                              KnowledgeDtos.DocMetadataRequest request) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        permissionService.requireManage(kb, ActorContext.get());
        KnowledgeDocEntity doc = docRepository.findById(docId)
                .filter(entity -> kbId.equals(entity.getKbId()))
                .orElseThrow(() -> BizException.notFound("文档不存在：" + docId));
        Map<String, String> metadata = normalizeMetadata(request == null ? null : request.metadata());
        doc.setMetadataJson(metadata.isEmpty() ? null : writeJson(metadata));
        docRepository.save(doc);
        auditService.success("设置文档元数据", kb.getName(), "知识库",
                doc.getFileName() + " · " + metadata.size() + " 项");
        return metadata;
    }

    /* ============================================================
     * 供 KnowledgeService 读取的治理信息
     * ============================================================ */

    /** 解析文档元数据 JSON，空值或解析失败返回空 Map */
    public Map<String, String> metadataOf(KnowledgeDocEntity doc) {
        return parseMetadata(doc == null ? null : doc.getMetadataJson());
    }

    /** 解析元数据 JSON 文本 */
    public Map<String, String> parseMetadata(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> map = objectMapper.readValue(json,
                    new TypeReference<LinkedHashMap<String, String>>() {
                    });
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            log.warn("文档元数据 JSON 解析失败，按无元数据处理：{}", e.getMessage());
            return Map.of();
        }
    }

    /** 单文档标签列表 */
    public List<KnowledgeDtos.TagView> tagsOfDoc(String docId) {
        List<KnowledgeDocTagEntity> links = docTagRepository.findByDocId(docId);
        if (links.isEmpty()) {
            return List.of();
        }
        return toTagViews(links);
    }

    /** 批量取多篇文档的标签：文档列表页一次查询，避免逐条回表 */
    public Map<String, List<KnowledgeDtos.TagView>> tagsByDoc(List<String> docIds) {
        if (docIds == null || docIds.isEmpty()) {
            return Map.of();
        }
        List<KnowledgeDocTagEntity> links = docTagRepository.findByDocIdIn(docIds);
        if (links.isEmpty()) {
            return Map.of();
        }
        Map<String, KnowledgeTagEntity> tags = tagRepository.findAllById(
                        links.stream().map(KnowledgeDocTagEntity::getTagId).distinct().toList()).stream()
                .collect(Collectors.toMap(KnowledgeTagEntity::getId, tag -> tag, (a, b) -> a));
        Map<String, List<KnowledgeDtos.TagView>> result = new LinkedHashMap<>();
        for (KnowledgeDocTagEntity link : links) {
            KnowledgeTagEntity tag = tags.get(link.getTagId());
            if (tag == null) {
                continue;
            }
            result.computeIfAbsent(link.getDocId(), key -> new ArrayList<>())
                    .add(new KnowledgeDtos.TagView(tag.getId(), tag.getName(), tag.getColor(), 0));
        }
        return result;
    }

    /** 某标签覆盖的文档 ID 集合：用于「按标签筛选文档」 */
    public Set<String> docIdsByTag(String tagId) {
        return docTagRepository.findByTagId(tagId).stream()
                .map(KnowledgeDocTagEntity::getDocId)
                .collect(Collectors.toSet());
    }

    /** 删除单篇文档时清理标签关联 */
    public void removeDocLinks(String docId) {
        docTagRepository.deleteByDocId(docId);
    }

    /** 删除知识库时清理文件夹与全部文档标签关联 */
    public void removeKbGovernance(String kbId) {
        List<String> docIds = docRepository.findByKbIdOrderByUploadedAtDesc(kbId).stream()
                .map(KnowledgeDocEntity::getId).toList();
        if (!docIds.isEmpty()) {
            docTagRepository.deleteByDocIdIn(docIds);
        }
        folderRepository.deleteByKbId(kbId);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private KnowledgeBaseEntity requireKb(String kbId) {
        return baseRepository.findById(kbId)
                .orElseThrow(() -> BizException.notFound("知识库不存在：" + kbId));
    }

    private KnowledgeFolderEntity requireFolder(String kbId, String folderId) {
        return folderRepository.findById(folderId)
                .filter(folder -> kbId.equals(folder.getKbId()))
                .orElseThrow(() -> BizException.notFound("文件夹不存在：" + folderId));
    }

    private KnowledgeTagEntity requireTag(String tagId, String tenantId) {
        KnowledgeTagEntity tag = tagRepository.findById(tagId)
                .orElseThrow(() -> BizException.notFound("标签不存在：" + tagId));
        if (tag.getTenantId() != null && !tag.getTenantId().isBlank()
                && !tag.getTenantId().equals(tenantId)) {
            throw new BizException(403, "无权使用其他租户的标签：" + tag.getName());
        }
        return tag;
    }

    private List<KnowledgeDocEntity> loadDocs(String kbId, List<String> docIds) {
        List<KnowledgeDocEntity> docs = new ArrayList<>(docIds.size());
        for (String docId : docIds) {
            KnowledgeDocEntity doc = docRepository.findById(docId)
                    .filter(entity -> kbId.equals(entity.getKbId()))
                    .orElseThrow(() -> BizException.notFound("文档不存在或不属于该知识库：" + docId));
            docs.add(doc);
        }
        return docs;
    }

    private KnowledgeDtos.FolderView toFolderView(KnowledgeFolderEntity folder, long docCount) {
        return new KnowledgeDtos.FolderView(folder.getId(), folder.getKbId(), folder.getParentId(),
                folder.getPath(), folder.getName(), folder.getSortNo(), docCount);
    }

    private KnowledgeDtos.TagView toTagView(KnowledgeTagEntity tag) {
        return new KnowledgeDtos.TagView(tag.getId(), tag.getName(), tag.getColor(),
                docTagRepository.countByTagId(tag.getId()));
    }

    private List<KnowledgeDtos.TagView> toTagViews(List<KnowledgeDocTagEntity> links) {
        Map<String, KnowledgeTagEntity> tags = tagRepository.findAllById(
                        links.stream().map(KnowledgeDocTagEntity::getTagId).distinct().toList()).stream()
                .collect(Collectors.toMap(KnowledgeTagEntity::getId, tag -> tag, (a, b) -> a));
        List<KnowledgeDtos.TagView> views = new ArrayList<>();
        for (KnowledgeDocTagEntity link : links) {
            KnowledgeTagEntity tag = tags.get(link.getTagId());
            if (tag != null) {
                views.add(new KnowledgeDtos.TagView(tag.getId(), tag.getName(), tag.getColor(), 0));
            }
        }
        return views;
    }

    private Map<String, String> normalizeMetadata(Map<String, String> raw) {
        Map<String, String> result = new LinkedHashMap<>();
        if (raw == null) {
            return result;
        }
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            if (key.isEmpty()) {
                continue;
            }
            if (key.length() > MAX_KEY_LENGTH) {
                throw BizException.badRequest("元数据字段名过长（最多 " + MAX_KEY_LENGTH + " 字符）：" + key);
            }
            String value = entry.getValue() == null ? "" : entry.getValue().trim();
            if (value.length() > MAX_VALUE_LENGTH) {
                value = value.substring(0, MAX_VALUE_LENGTH);
            }
            result.put(key, value);
        }
        if (result.size() > MAX_METADATA_ITEMS) {
            throw BizException.badRequest("自定义元数据最多 " + MAX_METADATA_ITEMS + " 项，当前 " + result.size() + " 项");
        }
        return result;
    }

    private String writeJson(Map<String, String> metadata) {
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (Exception e) {
            throw new BizException(500, "元数据序列化失败：" + e.getMessage());
        }
    }

    private static List<String> distinct(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
    }

    private static String cleanName(String value, int max, String label) {
        String name = value == null ? "" : value.trim();
        if (name.isEmpty()) {
            throw BizException.badRequest(label + "不能为空");
        }
        if (name.length() > max) {
            throw BizException.badRequest(label + "过长（最多 " + max + " 字符）");
        }
        if (name.contains("/") || name.contains("\\")) {
            throw BizException.badRequest(label + "不能包含路径分隔符");
        }
        return name;
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
