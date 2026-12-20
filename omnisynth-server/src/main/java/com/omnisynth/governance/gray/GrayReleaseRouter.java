package com.omnisynth.governance.gray;

import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.TenantScope;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * 灰度放量路由（M15 / T-M15-02、T-M15-03）。
 *
 * <p>判定顺序：白名单三级（租户 → 角色 → 用户）任一级命中即走灰度版本；
 * 未命中则按放量比例做一致性哈希分流。用「对象 + 请求标识」做哈希键，
 * 保证同一用户在比例不变时始终落在同一侧，避免同一个人一会新一会旧。</p>
 *
 * <p>不对接 HR 架构：角色取平台自身的 {@code os_role.role_key}，租户取 {@code os_user.tenant_id}，
 * 用户取平台用户名，三级都在平台内闭环。</p>
 */
@Component
public class GrayReleaseRouter {

    private final GrayReleaseRepository releaseRepository;
    private final UserRepository userRepository;
    private final TenantScope tenantScope;

    public GrayReleaseRouter(GrayReleaseRepository releaseRepository, UserRepository userRepository,
                             TenantScope tenantScope) {
        this.releaseRepository = releaseRepository;
        this.userRepository = userRepository;
        this.tenantScope = tenantScope;
    }

    /**
     * 判定一次调用走灰度还是基线。
     *
     * <p>没有策略记录、或策略已是「已全量」时一律走灰度版本（即当前版本），
     * 这与升级前的行为完全一致，不会让存量对象突然分流到不存在的基线。</p>
     *
     * @param targetType AGENT / WORKFLOW
     * @param targetId   对象 ID
     * @param actor      请求用户；为空时按当前租户匿名分流（白名单只对租户级生效）
     */
    public GrayDtos.RouteDecision route(String targetType, String targetId, String actor) {
        GrayReleaseEntity release = releaseRepository
                .findByTargetTypeAndTargetId(targetType, targetId).orElse(null);
        if (release == null) {
            // 无策略 = 存量的全量对象，直接走当前版本
            return new GrayDtos.RouteDecision(false, 100, "未配置放量策略，按全量处理", null);
        }
        if (!"灰度中".equals(release.getStatus())) {
            return new GrayDtos.RouteDecision(false, release.getRatio(),
                    "当前放量阶段为「" + release.getStatus() + "」，不分流", release.getGrayVersion());
        }
        if (release.getRatio() <= 0) {
            return new GrayDtos.RouteDecision(false, 0, "放量已暂停（比例 0）", release.getBaselineVersion());
        }

        UserEntity user = actor == null || actor.isBlank() ? null
                : userRepository.findFirstByName(actor).orElse(null);
        String tenantId = user != null && user.getTenantId() != null && !user.getTenantId().isBlank()
                ? user.getTenantId() : tenantScope.currentTenantId();
        String role = user == null ? null : user.getRole();
        String name = user == null ? actor : user.getName();

        // 三级白名单：命中顺序即优先级，先租户后角色再用户，记录命中链路便于排障
        if (hit(release.getWhiteTenants(), tenantId)) {
            return new GrayDtos.RouteDecision(true, release.getRatio(),
                    "命中租户白名单：" + tenantId, release.getGrayVersion());
        }
        if (hit(release.getWhiteRoles(), role)) {
            return new GrayDtos.RouteDecision(true, release.getRatio(),
                    "命中角色白名单：" + role, release.getGrayVersion());
        }
        if (hit(release.getWhiteUsers(), name)) {
            return new GrayDtos.RouteDecision(true, release.getRatio(),
                    "命中用户白名单：" + name, release.getGrayVersion());
        }
        if (release.getRatio() >= 100) {
            return new GrayDtos.RouteDecision(true, 100, "放量比例 100%", release.getGrayVersion());
        }

        // 比例分流：以「对象 + 用户」做一致性哈希，同一用户在同一比例下结果稳定
        int bucket = bucketOf(targetType + ":" + targetId + ":" + (name == null ? "" : name));
        boolean gray = bucket < release.getRatio();
        return new GrayDtos.RouteDecision(gray, release.getRatio(),
                "按比例分流：桶位 " + bucket + " / 比例 " + release.getRatio() + "%",
                gray ? release.getGrayVersion() : release.getBaselineVersion());
    }

    /** 逗号分隔白名单命中判断；白名单为空视为未配置该级 */
    private boolean hit(String list, String value) {
        if (list == null || list.isBlank() || value == null || value.isBlank()) {
            return false;
        }
        String target = value.trim().toLowerCase(Locale.ROOT);
        for (String item : list.split(",")) {
            if (target.equals(item.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 一致性哈希桶位：取 MD5 前 8 位转无符号整数后对 100 取模。
     *
     * <p>不用 String.hashCode 是因为它在不同 JDK 上虽稳定但分布不均，
     * 小流量档位（5%）容易把同一批人反复命中。</p>
     */
    int bucketOf(String key) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(key.getBytes(StandardCharsets.UTF_8));
            int value = 0;
            for (int i = 0; i < 4; i++) {
                value = (value << 8) | (bytes[i] & 0xFF);
            }
            return Math.floorMod(value, 100);
        } catch (Exception e) {
            // MD5 是 JDK 必备算法，走到这里说明运行环境异常，退回字符哈希保证可用
            return Math.floorMod(key.hashCode(), 100);
        }
    }

    /** 拆分逗号分隔文本为列表，空值返回空列表 */
    public static List<String> split(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(text.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /** 合并列表为逗号分隔文本，空列表返回 null，避免库里出现空串 */
    public static String join(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        String joined = values.stream()
                .filter(v -> v != null && !v.isBlank())
                .map(String::trim)
                .distinct()
                .reduce((a, b) -> a + "," + b)
                .orElse("");
        return joined.isEmpty() ? null : joined;
    }
}
