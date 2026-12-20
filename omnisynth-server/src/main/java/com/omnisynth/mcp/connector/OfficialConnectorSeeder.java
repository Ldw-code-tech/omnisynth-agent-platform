package com.omnisynth.mcp.connector;

import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 首批官方连接器预置（T-M8-06）。
 *
 * <p>连接器目录冷启动必须有内容，否则用户第一次进入看到空目录。
 * 这里按 {@code code} 判重写入，运营改过的记录不会被覆盖，重启幂等。</p>
 *
 * <p>预置的三个连接器只提供元数据与工具模板：授权端点留空表示
 * 真实 IdP 由企业自行配置，此时平台如实降级为 API Key 授权，
 * 不伪造任何 OAuth 地址。</p>
 */
@Component
@Order(21)
public class OfficialConnectorSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OfficialConnectorSeeder.class);

    private final ConnectorRepository connectorRepository;
    private final TenantScope tenantScope;

    public OfficialConnectorSeeder(ConnectorRepository connectorRepository, TenantScope tenantScope) {
        this.connectorRepository = connectorRepository;
        this.tenantScope = tenantScope;
    }

    @Override
    public void run(ApplicationArguments args) {
        int created = 0;
        created += seed("wecom", "企业微信", "办公", "腾讯",
                "把企业微信的消息、日程、待办与通讯录接入智能体，任务可直接给同事发消息、约会议",
                "企", "oauth2", "snsapi_base contact:read message:send",
                """
                send_message|发送应用消息给指定成员|POST
                create_schedule|创建日程并邀请参与人|POST
                list_todo|查询本人待办清单|GET
                search_contact|按姓名搜索通讯录成员|GET""");
        created += seed("wechat_mp", "微信公众号", "内容", "腾讯",
                "接入公众号图文素材与草稿箱，支持批量拉取素材、生成草稿并提交发布",
                "公", "oauth2", "material:read draft:write",
                """
                list_material|拉取图文素材列表|GET
                get_article|读取指定图文正文|GET
                create_draft|新建图文草稿|POST""");
        created += seed("baidu_pan", "百度网盘", "存储", "百度",
                "接入网盘文件能力，让智能体可以列出目录、下载文档并回写处理结果",
                "盘", "apikey", "file:read file:write",
                """
                list_files|列出指定目录下的文件|GET
                download_file|下载文件到工作空间|GET
                upload_file|上传工作空间文件到网盘|POST""");
        if (created > 0) {
            log.info("官方连接器预置写入 {} 条，连接器目录冷启动非空", created);
        }
    }

    private int seed(String code, String name, String category, String vendor, String description,
                     String logoText, String authType, String defaultScopes, String toolTemplate) {
        String tenantId = tenantScope.currentTenantId();
        if (connectorRepository.findByTenantIdAndCode(tenantId, code).isPresent()) {
            return 0;
        }
        ConnectorEntity entity = new ConnectorEntity();
        entity.setId(Ids.next("cnc"));
        entity.setTenantId(tenantId);
        entity.setCode(code);
        entity.setName(name);
        entity.setCategory(category);
        entity.setVendor(vendor);
        entity.setDescription(description);
        entity.setLogoText(logoText);
        entity.setAuthType(authType);
        // authorizeUrl / tokenUrl 留空：真实 IdP 由企业配置，未配置时如实降级为 API Key
        entity.setDefaultScopes(defaultScopes);
        entity.setBuiltin(true);
        entity.setStatus("调试中");
        entity.setToolTemplate(toolTemplate);
        entity.setOwner("system");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        connectorRepository.save(entity);
        return 1;
    }

    /** 便于单测直接校验预置清单 */
    static List<String> builtinCodes() {
        return List.of("wecom", "wechat_mp", "baidu_pan");
    }
}
