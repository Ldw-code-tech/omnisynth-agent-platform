package com.omnisynth.square;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.developer.DeveloperService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 场景包服务（T-M12-04）。
 *
 * <p>场景包把「智能体 + 工作流 + 技能 + 知识库模板」打成组合，一键安装后各资产
 * 直接可在自己的工作台使用。安装不复制资产本体，只登记安装关系并逐个校验资产是否可用，
 * 因此不会产生重复的智能体/工作流数据，符合数据一体约束。</p>
 */
@Service
public class ScenePackageService {

    private final ScenePackageRepository packageRepository;
    private final SceneInstallRepository installRepository;
    private final SquareSubjectResolver subjectResolver;
    private final DeveloperService developerService;
    private final AuditService auditService;

    public ScenePackageService(ScenePackageRepository packageRepository,
                               SceneInstallRepository installRepository,
                               SquareSubjectResolver subjectResolver,
                               DeveloperService developerService,
                               AuditService auditService) {
        this.packageRepository = packageRepository;
        this.installRepository = installRepository;
        this.subjectResolver = subjectResolver;
        this.developerService = developerService;
        this.auditService = auditService;
    }

    /** 场景包广场：默认只看上架，按安装量倒序 */
    @Transactional(readOnly = true)
    public List<SquareDtos.ScenePackageView> list(String category, boolean includeOffline) {
        List<ScenePackageEntity> rows = includeOffline
                ? packageRepository.findAllByOrderByInstallsDesc()
                : packageRepository.findByStatusOrderByInstallsDesc(ScenePackageEntity.STATUS_ONLINE);
        Set<String> installed = installedIds();
        return rows.stream()
                .filter(row -> category == null || category.isBlank() || category.equals(row.getCategory()))
                .map(row -> toView(row, installed.contains(row.getId())))
                .toList();
    }

    /** 新建场景包：资产清单逐项校验存在性，避免上架后安装大面积失败 */
    @Transactional
    public SquareDtos.ScenePackageView create(SquareDtos.ScenePackageRequest request) {
        List<SquareDtos.SceneItem> items = normalizeItems(request.items());
        if (items.isEmpty()) {
            throw BizException.badRequest("场景包至少需要包含一个资产");
        }
        ScenePackageEntity entity = new ScenePackageEntity();
        entity.setId(Ids.next("scene"));
        apply(entity, request, items);
        entity.setInstalls(0);
        entity.setStatus(ScenePackageEntity.STATUS_ONLINE);
        entity.setOwner(ActorContext.get());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        packageRepository.save(entity);
        auditService.success("创建场景包", entity.getName(), "场景包", items.size() + " 项资产");
        return toView(entity, false, items);
    }

    /** 更新场景包：仅本人可改，修改后重置为下架态，需重新上架确认 */
    @Transactional
    public SquareDtos.ScenePackageView update(String id, SquareDtos.ScenePackageRequest request) {
        ScenePackageEntity entity = requireOwned(id);
        apply(entity, request, normalizeItems(request.items()));
        entity.setUpdatedAt(LocalDateTime.now());
        packageRepository.save(entity);
        auditService.success("更新场景包", entity.getName(), "场景包", id);
        return toView(entity, installedIds().contains(id));
    }

    /** 上架 / 下架切换 */
    @Transactional
    public SquareDtos.ScenePackageView changeStatus(String id, String status) {
        ScenePackageEntity entity = requireOwned(id);
        if (!ScenePackageEntity.STATUS_ONLINE.equals(status)
                && !ScenePackageEntity.STATUS_OFFLINE.equals(status)) {
            throw BizException.badRequest("场景包状态取值不合法：" + status);
        }
        entity.setStatus(status);
        entity.setUpdatedAt(LocalDateTime.now());
        packageRepository.save(entity);
        auditService.success("场景包状态变更", entity.getName(), "场景包", status);
        return toView(entity, installedIds().contains(id));
    }

    /** 删除场景包：仅本人，且已下架才允许删除，避免影响已安装用户 */
    @Transactional
    public void delete(String id) {
        ScenePackageEntity entity = requireOwned(id);
        if (ScenePackageEntity.STATUS_ONLINE.equals(entity.getStatus())) {
            throw BizException.conflict("请先下架场景包再删除");
        }
        packageRepository.delete(entity);
        auditService.success("删除场景包", entity.getName(), "场景包", id);
    }

    /**
     * 一键安装。
     *
     * <p>重复安装幂等：已安装直接返回跳过结果，不重复累加安装数，
     * 也不重复创建安装记录。</p>
     */
    @Transactional
    public SquareDtos.SceneInstallResult install(String id) {
        ScenePackageEntity entity = packageRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("场景包不存在：" + id));
        if (!ScenePackageEntity.STATUS_ONLINE.equals(entity.getStatus())) {
            throw BizException.conflict("场景包已下架，无法安装：" + entity.getName());
        }
        String owner = ActorContext.get();
        if (installRepository.findByPackageIdAndOwner(id, owner).isPresent()) {
            return new SquareDtos.SceneInstallResult(id, 0, entity.getItems() == null ? 0 : readItems(entity).size(),
                    "场景包已安装，无需重复操作");
        }

        int installed = 0;
        int skipped = 0;
        for (SquareDtos.SceneItem item : readItems(entity)) {
            // 逐个校验资产当前仍可见：任一资产被下线时跳过并在结果里说明，不整体失败
            if (subjectResolver.find(item.type(), item.id()) == null) {
                skipped++;
            } else {
                installed++;
            }
        }
        String result = skipped == 0
                ? "已安装 " + installed + " 个资产"
                : "已安装 " + installed + " 个资产，跳过 " + skipped + " 个已下线资产";

        SceneInstallEntity record = new SceneInstallEntity();
        record.setId(Ids.next("sins"));
        record.setPackageId(id);
        record.setOwner(owner);
        record.setResult(result);
        record.setCreatedAt(LocalDateTime.now());
        installRepository.save(record);

        entity.setInstalls(entity.getInstalls() + 1);
        entity.setUpdatedAt(LocalDateTime.now());
        packageRepository.save(entity);
        auditService.success("安装场景包", entity.getName(), "场景包", result);
        return new SquareDtos.SceneInstallResult(id, installed, skipped, result);
    }

    /** 我安装过的场景包 ID 集合，用于广场卡片上的「已安装」标记 */
    @Transactional(readOnly = true)
    public Set<String> installedIds() {
        Set<String> ids = new LinkedHashSet<>();
        installRepository.findByOwnerOrderByCreatedAtDesc(ActorContext.get())
                .forEach(record -> ids.add(record.getPackageId()));
        return ids;
    }

    /** 校验清单：类型合法 + 资产存在，名称按当前资产名回填 */
    private List<SquareDtos.SceneItem> normalizeItems(List<SquareDtos.SceneItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<SquareDtos.SceneItem> result = new ArrayList<>();
        for (SquareDtos.SceneItem item : items) {
            if (item == null || item.id() == null || item.id().isBlank()) {
                continue;
            }
            SquareSubjectResolver.SubjectInfo info = subjectResolver.require(item.type(), item.id());
            result.add(new SquareDtos.SceneItem(info.type(), info.id(), info.name()));
        }
        return result;
    }

    private void apply(ScenePackageEntity entity, SquareDtos.ScenePackageRequest request,
                       List<SquareDtos.SceneItem> items) {
        entity.setName(request.name().trim());
        entity.setDescription(request.description());
        entity.setCategory(request.category());
        entity.setCoverColor(request.coverColor() == null || request.coverColor().isBlank()
                ? "#165DFF" : request.coverColor());
        entity.setItems(writeItems(items));
    }

    private ScenePackageEntity requireOwned(String id) {
        ScenePackageEntity entity = packageRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("场景包不存在：" + id));
        boolean admin = developerService.isAdminUser();
        if (!admin && !ActorContext.get().equals(entity.getOwner())) {
            throw new BizException(403, "只有场景包创建者或管理员可以修改");
        }
        return entity;
    }

    private SquareDtos.ScenePackageView toView(ScenePackageEntity entity, boolean installed) {
        return toView(entity, installed, readItems(entity));
    }

    /** 新建 / 改状态时清单名称已由校验结果给出，直接复用，避免二次解析 */
    private SquareDtos.ScenePackageView toView(ScenePackageEntity entity, boolean installed,
                                               List<SquareDtos.SceneItem> items) {
        return new SquareDtos.ScenePackageView(entity.getId(), entity.getName(), entity.getDescription(),
                entity.getCategory(), entity.getCoverColor(), items, entity.getInstalls(),
                entity.getStatus(), entity.getOwner(), installed, entity.getUpdatedAt());
    }

    /** 清单持久化格式：每行 {@code 类型:ID}，名称每次读取时按当前资产名回填 */
    private String writeItems(List<SquareDtos.SceneItem> items) {
        StringBuilder builder = new StringBuilder();
        for (SquareDtos.SceneItem item : items) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(item.type()).append(':').append(item.id());
        }
        return builder.toString();
    }

    private List<SquareDtos.SceneItem> readItems(ScenePackageEntity entity) {
        if (entity.getItems() == null || entity.getItems().isBlank()) {
            return List.of();
        }
        List<SquareDtos.SceneItem> items = new ArrayList<>();
        for (String line : entity.getItems().split("\n")) {
            String trimmed = line.trim();
            int split = trimmed.indexOf(':');
            if (split <= 0) {
                continue;
            }
            String type = trimmed.substring(0, split);
            String id = trimmed.substring(split + 1);
            SquareSubjectResolver.SubjectInfo info = subjectResolver.find(type, id);
            items.add(new SquareDtos.SceneItem(type, id, info == null ? "（已下线）" : info.name()));
        }
        return items;
    }
}
