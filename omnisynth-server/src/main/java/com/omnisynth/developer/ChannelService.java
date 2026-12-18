package com.omnisynth.developer;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * 发布渠道服务（T-M11-01 ~ T-M11-03）。
 *
 * <p><b>设计取舍</b>：渠道不新建密钥表、不新建计量表 —— 鉴权走所属应用的 AppKey，
 * 计量走 {@code os_dev_usage}（keyId = {@code channel:<渠道 ID>}），
 * 因此渠道相关代码只做「配置 + 代码生成 + 域名校验 + 计量转发」，
 * 不重复实现应用与密钥的生命周期。</p>
 */
@Service
public class ChannelService {

    private static final Logger log = LoggerFactory.getLogger(ChannelService.class);

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 计量时写在 DevUsageEntity.keyId 上的渠道前缀 */
    static final String CHANNEL_USAGE_PREFIX = "channel:";

    /** 嵌入形态：iframe */
    public static final String MODE_EMBED = "embed";
    /** 嵌入形态：JS 对话窗 */
    public static final String MODE_WIDGET = "widget";

    private final PublishChannelRepository channelRepository;
    private final DevAppRepository appRepository;
    private final AppKeyRepository keyRepository;
    private final DevUsageRepository usageRepository;
    private final DeveloperService developerService;
    private final OmniProperties properties;

    public ChannelService(PublishChannelRepository channelRepository, DevAppRepository appRepository,
                          AppKeyRepository keyRepository, DevUsageRepository usageRepository,
                          DeveloperService developerService, OmniProperties properties) {
        this.channelRepository = channelRepository;
        this.appRepository = appRepository;
        this.keyRepository = keyRepository;
        this.usageRepository = usageRepository;
        this.developerService = developerService;
        this.properties = properties;
    }

    /* ============================ 配置管理 ============================ */

    @Transactional(readOnly = true)
    public List<ChannelDtos.ChannelView> list(String scope, String baseUrl) {
        List<PublishChannelEntity> rows = "all".equalsIgnoreCase(scope) && developerService.isAdminUser()
                ? channelRepository.findAllByOrderByUpdatedAtDesc()
                : channelRepository.findByOwnerOrderByUpdatedAtDesc(ActorContext.get());
        return rows.stream().map(row -> toView(row, baseUrl)).toList();
    }

    @Transactional
    public ChannelDtos.ChannelView create(ChannelDtos.ChannelRequest request, String baseUrl) {
        requireOwnedApp(request.appId());
        PublishChannelEntity entity = new PublishChannelEntity();
        entity.setId(Ids.next("chn"));
        entity.setAppId(request.appId());
        entity.setName(request.name().trim());
        entity.setMode(normalizeMode(request.mode()));
        entity.setAgentId(blankToNull(request.agentId()));
        entity.setAllowedDomains(joinDomains(request.allowedDomains()));
        entity.setThemeColor(normalizeColor(request.themeColor()));
        entity.setTitle(blankToNull(request.title()));
        entity.setGreeting(blankToNull(request.greeting()));
        entity.setStatus("启用");
        entity.setOwner(ActorContext.get());
        entity.setTenantId("t-1");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        channelRepository.save(entity);
        return toView(entity, baseUrl);
    }

    @Transactional
    public ChannelDtos.ChannelView update(String id, ChannelDtos.ChannelUpdateRequest request, String baseUrl) {
        PublishChannelEntity entity = requireOwnedChannel(id);
        if (request.name() != null && !request.name().isBlank()) {
            entity.setName(request.name().trim());
        }
        if (request.mode() != null && !request.mode().isBlank()) {
            entity.setMode(normalizeMode(request.mode()));
        }
        if (request.agentId() != null) {
            entity.setAgentId(blankToNull(request.agentId()));
        }
        if (request.allowedDomains() != null) {
            entity.setAllowedDomains(joinDomains(request.allowedDomains()));
        }
        if (request.themeColor() != null && !request.themeColor().isBlank()) {
            entity.setThemeColor(normalizeColor(request.themeColor()));
        }
        if (request.title() != null) {
            entity.setTitle(blankToNull(request.title()));
        }
        if (request.greeting() != null) {
            entity.setGreeting(blankToNull(request.greeting()));
        }
        if (request.status() != null && !request.status().isBlank()) {
            entity.setStatus(normalizeStatus(request.status()));
        }
        entity.setUpdatedAt(LocalDateTime.now());
        channelRepository.save(entity);
        return toView(entity, baseUrl);
    }

    @Transactional
    public void delete(String id) {
        channelRepository.delete(requireOwnedChannel(id));
    }

    /* ============================ 公开读取（嵌入侧） ============================ */

    /**
     * 读取渠道的公开配置。停用或不存在时统一 404，避免暴露渠道清单。
     */
    @Transactional(readOnly = true)
    public ChannelDtos.EmbedConfig config(String channelId) {
        PublishChannelEntity entity = channelRepository.findById(channelId)
                .filter(row -> "启用".equals(row.getStatus()))
                .orElseThrow(() -> BizException.notFound("渠道不存在或已停用：" + channelId));
        return new ChannelDtos.EmbedConfig(entity.getId(), entity.getName(), entity.getMode(),
                entity.getAgentId(), entity.getThemeColor(), entity.getTitle(), entity.getGreeting(),
                keyRepository.findByAppIdOrderByCreatedAtDesc(entity.getAppId()).stream()
                        .anyMatch(key -> "启用".equals(key.getStatus())),
                splitDomains(entity.getAllowedDomains()));
    }

    /**
     * 域名白名单校验（T-M11-02）。
     *
     * <p>白名单为空表示不限制；非空时要求来源域名精确匹配或为其子域
     * （{@code example.com} 允许 {@code a.example.com}）。缺少来源头时按不通过处理，
     * 因为渠道嵌入的默认场景就是跨站加载。</p>
     *
     * @param allowed 已配置的域名列表
     * @param origin  浏览器上报的来源，通常是 Origin 或 Referer
     */
    public boolean originAllowed(List<String> allowed, String origin) {
        if (allowed == null || allowed.isEmpty()) {
            return true;
        }
        String host = hostOf(origin);
        if (host == null) {
            return false;
        }
        String target = host.toLowerCase(Locale.ROOT);
        return allowed.stream().map(item -> item.toLowerCase(Locale.ROOT))
                .anyMatch(item -> target.equals(item) || target.endsWith("." + item));
    }

    /** 从 Origin / Referer 中提取主机名，解析失败返回 null */
    String hostOf(String origin) {
        if (origin == null || origin.isBlank()) {
            return null;
        }
        String value = origin.trim();
        int scheme = value.indexOf("://");
        if (scheme >= 0) {
            value = value.substring(scheme + 3);
        }
        int slash = value.indexOf('/');
        if (slash >= 0) {
            value = value.substring(0, slash);
        }
        int at = value.indexOf('@');
        if (at >= 0) {
            value = value.substring(at + 1);
        }
        int port = value.indexOf(':');
        if (port >= 0) {
            value = value.substring(0, port);
        }
        return value.isBlank() ? null : value;
    }

    /**
     * 渠道会话计量：记录一次渠道调用，累加渠道与所属应用的调用量。
     *
     * <p>计量走 {@code os_dev_usage} 的 keyId = {@code channel:<渠道 ID>}，
     * 与开发者账单同一张表同一口径，不再单独维护渠道统计表。</p>
     */
    @Transactional
    public void recordCall(String channelId, long tokens) {
        channelRepository.findById(channelId).ifPresent(channel -> {
            channel.setCalls(channel.getCalls() + 1);
            channel.setUpdatedAt(LocalDateTime.now());
            channelRepository.save(channel);
            try {
                developerService.recordChannelUsage(channel.getAppId(), CHANNEL_USAGE_PREFIX + channelId, tokens);
            } catch (Exception e) {
                // 计量失败不阻断嵌入侧对话
                log.warn("渠道调用计量失败，channelId={}，原因：{}", channelId, e.getMessage());
            }
        });
    }

    /* ============================ 代码生成 ============================ */

    /**
     * 生成 iframe 嵌入片段（T-M11-02）。
     *
     * <p>沙箱环境带 {@code sandbox="allow-scripts allow-same-origin allow-forms"}，
     * 避免嵌入页面拿到宿主页面的 DOM；尺寸用 100% × 640px，由宿主自适应。</p>
     */
    public String embedHtml(PublishChannelEntity entity, String baseUrl) {
        String src = baseUrl + "/embed/" + entity.getId();
        return "<iframe\n"
                + "  src=\"" + src + "\"\n"
                + "  title=\"" + escapeAttr(orDefault(entity.getTitle(), entity.getName())) + "\"\n"
                + "  style=\"width:100%;height:640px;border:1px solid #E5E6EB;border-radius:8px;\"\n"
                + "  loading=\"lazy\"\n"
                + "  sandbox=\"allow-scripts allow-same-origin allow-forms\"\n"
                + "  allow=\"clipboard-write\"\n"
                + "></iframe>";
    }

    /** 生成 JS SDK 片段（T-M11-03）：一行 script 即可挂载右下角对话按钮 */
    public String sdkScript(PublishChannelEntity entity, String baseUrl) {
        return "<script\n"
                + "  src=\"" + baseUrl + "/sdk/omnisynth-embed.js\"\n"
                + "  data-channel=\"" + entity.getId() + "\"\n"
                + "  data-title=\"" + escapeAttr(orDefault(entity.getTitle(), entity.getName())) + "\"\n"
                + "  data-color=\"" + escapeAttr(orDefault(entity.getThemeColor(), "#165DFF")) + "\"\n"
                + "  defer\n"
                + "></script>";
    }

    /* ============================ 内部工具 ============================ */

    private PublishChannelEntity requireOwnedChannel(String id) {
        PublishChannelEntity entity = channelRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("渠道不存在：" + id));
        if (!entity.getOwner().equals(ActorContext.get()) && !developerService.isAdminUser()) {
            throw new BizException(403, "只能操作自己创建的渠道");
        }
        return entity;
    }

    private void requireOwnedApp(String appId) {
        appRepository.findById(appId)
                .orElseThrow(() -> BizException.notFound("应用不存在：" + appId));
        developerService.assertOwnedApp(appId);
    }

    private String normalizeMode(String mode) {
        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            return MODE_EMBED;
        }
        if (!MODE_EMBED.equals(value) && !MODE_WIDGET.equals(value)) {
            throw BizException.badRequest("渠道形态只支持 embed 或 widget：" + mode);
        }
        return value;
    }

    private String normalizeStatus(String status) {
        String value = status.trim();
        if (!"启用".equals(value) && !"停用".equals(value)) {
            throw BizException.badRequest("渠道状态只支持「启用」或「停用」：" + status);
        }
        return value;
    }

    private String normalizeColor(String color) {
        if (color == null || color.isBlank()) {
            return "#165DFF";
        }
        String value = color.trim();
        if (!value.matches("^#[0-9a-fA-F]{6}$")) {
            throw BizException.badRequest("主题色需为 #RRGGBB 格式：" + color);
        }
        return value;
    }

    /** 域名统一小写、去掉协议与路径，非法项直接拒绝，避免白名单形同虚设 */
    private String joinDomains(List<String> domains) {
        if (domains == null || domains.isEmpty()) {
            return "";
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String item : domains) {
            if (item == null || item.isBlank()) {
                continue;
            }
            String host = hostOf(item);
            if (host == null || !host.matches("^[a-zA-Z0-9.-]+$")) {
                throw BizException.badRequest("域名格式不正确：" + item);
            }
            unique.add(host.toLowerCase(Locale.ROOT));
        }
        return String.join(",", unique);
    }

    private List<String> splitDomains(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String item : raw.split(",")) {
            if (!item.isBlank()) {
                result.add(item.trim());
            }
        }
        return result;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    /** 嵌入代码写进 HTML 属性，需转义引号避免截断 */
    private String escapeAttr(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private ChannelDtos.ChannelView toView(PublishChannelEntity entity, String baseUrl) {
        String base = resolveBaseUrl(baseUrl);
        String appName = appRepository.findById(entity.getAppId())
                .map(DevAppEntity::getName).orElse("");
        return new ChannelDtos.ChannelView(entity.getId(), entity.getAppId(), appName, entity.getName(),
                entity.getMode(), entity.getAgentId(), splitDomains(entity.getAllowedDomains()),
                entity.getThemeColor(), entity.getTitle(), entity.getGreeting(), entity.getStatus(),
                entity.getCalls(), embedHtml(entity, base), sdkScript(entity, base),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT));
    }

    /** 优先用配置的对外地址，未配置时用当前请求站点 */
    String resolveBaseUrl(String requestBase) {
        String configured = properties.getChannel() == null ? null : properties.getChannel().getPublicBaseUrl();
        if (configured != null && !configured.isBlank()) {
            return stripTrailingSlash(configured.trim());
        }
        String fallback = requestBase == null || requestBase.isBlank()
                ? "http://localhost:8080" : requestBase.trim();
        return stripTrailingSlash(fallback);
    }

    private String stripTrailingSlash(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
