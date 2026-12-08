package com.omnisynth.system;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 系统管理基础数据初始化。
 *
 * <p>权限点、内置角色与租户是系统运行的元数据，首次启动时写入；
 * 已存在则跳过，保证重复启动幂等。</p>
 */
@Component
@Order(20)
public class SystemBootstrap implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SystemBootstrap.class);

    private final RoleRepository roleRepository;
    private final PermissionRepository permissionRepository;
    private final TenantRepository tenantRepository;

    public SystemBootstrap(RoleRepository roleRepository, PermissionRepository permissionRepository,
                           TenantRepository tenantRepository) {
        this.roleRepository = roleRepository;
        this.permissionRepository = permissionRepository;
        this.tenantRepository = tenantRepository;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (permissionRepository.count() == 0) {
            seedPermissions();
        }
        if (roleRepository.count() == 0) {
            seedRoles();
        }
        // 增量回填：组件管理 / MCP 服务 / MCP Server 构建器已迁入开发者中心，
        // 存量库的 developer 角色需要补 developer 模块，否则迁移后这三个页面不可见（幂等）
        roleRepository.findByRoleKey("developer").ifPresent(role -> {
            String json = role.getModulesJson();
            if (json != null && !json.contains("\"developer\"")) {
                // 保留最后一个元素的闭合引号，仅在 ] 前追加新元素，避免破坏 JSON 结构
                String updated = json.endsWith("\"]") && json.contains("[")
                        ? json.substring(0, json.length() - 1) + ",\"developer\"]"
                        : "[\"home\",\"square\",\"create\",\"developer\"]";
                role.setModulesJson(updated);
                roleRepository.save(role);
                log.info("developer 角色已回填 developer 模块可见性");
            }
        });
        if (tenantRepository.count() == 0) {
            seedTenants();
        }
    }

    /** 权限点目录：菜单 / 使用 / 管理三类 */
    private void seedPermissions() {
        String[][] items = {
                {"menu:home", "工作台首页", "菜单", "首页", "查看平台总览与快捷入口", "1"},
                {"menu:square", "智能体广场", "菜单", "广场", "浏览与订阅智能体", "2"},
                {"menu:workbench", "智能体工作台", "菜单", "工作台", "创建与编排智能体", "3"},
                {"menu:knowledge", "知识库", "菜单", "知识库", "管理知识库与文档", "4"},
                {"menu:mcp", "MCP 网关", "菜单", "集成", "管理企业系统接入", "5"},
                {"menu:models", "模型管理", "菜单", "集成", "管理模型台账与路由", "6"},
                {"menu:governance", "治理中心", "菜单", "治理", "审计、密钥与风险事件", "7"},
                {"menu:operations", "运营中心", "菜单", "运营", "租户、SLA 与公告", "8"},
                {"menu:system", "系统管理", "菜单", "系统", "用户、角色、权限与租户", "9"},
                {"use:agent", "使用智能体", "使用", "广场", "调用已授权智能体", "10"},
                {"use:knowledge", "检索知识库", "使用", "知识库", "检索授权范围内的知识", "11"},
                {"manage:agent", "管理智能体", "管理", "工作台", "创建、发布与下线智能体", "12"},
                {"manage:workflow", "编排工作流", "管理", "工作台", "编排与调试工作流", "13"},
                {"manage:knowledge", "管理知识库", "管理", "知识库", "上传、删除知识文档", "14"},
                {"manage:mcp", "管理 MCP", "管理", "集成", "注册与启停企业系统", "15"},
                {"manage:model", "管理模型", "管理", "集成", "启停模型与调整路由", "16"},
                {"manage:user", "管理用户", "管理", "系统", "新建、停用与重置用户", "17"},
                {"manage:role", "管理角色", "管理", "系统", "配置角色权限", "18"},
                {"manage:tenant", "管理租户", "管理", "系统", "新建与停用租户", "19"},
                {"manage:audit", "审计与治理", "管理", "治理", "查看审计、处置风险事件", "20"}
        };
        for (String[] row : items) {
            PermissionEntity entity = new PermissionEntity();
            entity.setPermissionKey(row[0]);
            entity.setName(row[1]);
            entity.setType(row[2]);
            entity.setModule(row[3]);
            entity.setDescription(row[4]);
            entity.setSort(Integer.parseInt(row[5]));
            permissionRepository.save(entity);
        }
        log.info("权限点初始化完成：{} 项", items.length);
    }

    /** 内置角色：与前端 RoleKey 口径一致 */
    private void seedRoles() {
        createRole("admin", "平台管理员", "平台最高权限，负责系统、治理与运营管理",
                "[\"全部智能体\"]",
                "[\"全部资产\",\"系统管理\",\"治理中心\",\"运营中心\"]",
                "[\"home\",\"square\",\"work\",\"create\",\"govern\",\"operate\",\"developer\",\"system\"]",
                "[\"menu:home\",\"menu:square\",\"menu:workbench\",\"menu:knowledge\",\"menu:mcp\","
                        + "\"menu:models\",\"menu:governance\",\"menu:operations\",\"menu:system\","
                        + "\"use:agent\",\"use:knowledge\",\"manage:agent\",\"manage:workflow\","
                        + "\"manage:knowledge\",\"manage:mcp\",\"manage:model\",\"manage:user\","
                        + "\"manage:role\",\"manage:tenant\",\"manage:audit\"]");
        createRole("developer", "智能体开发者", "负责智能体与工作流的开发、调试与发布",
                "[\"本部门智能体\",\"已上线公共智能体\"]",
                "[\"我的智能体\",\"我参与的工作流\",\"本部门知识库\"]",
                "[\"home\",\"square\",\"create\",\"developer\"]",
                "[\"menu:home\",\"menu:square\",\"menu:workbench\",\"menu:knowledge\",\"menu:mcp\","
                        + "\"menu:models\",\"use:agent\",\"use:knowledge\",\"manage:agent\","
                        + "\"manage:workflow\",\"manage:knowledge\",\"manage:mcp\",\"manage:model\"]");
        createRole("operator", "平台运营", "负责广场运营、租户服务与公告发布",
                "[\"全部已上线智能体\"]",
                "[\"广场运营\",\"租户服务\",\"公告与培训\"]",
                "[\"home\",\"square\",\"operate\",\"govern\"]",
                "[\"menu:home\",\"menu:square\",\"menu:operations\",\"menu:governance\","
                        + "\"use:agent\",\"manage:tenant\",\"manage:audit\"]");
        createRole("user", "普通用户", "使用已授权智能体完成日常工作",
                "[\"已上线且授权给我的智能体\"]",
                "[\"我的会话\",\"我的任务\"]",
                "[\"home\",\"square\"]",
                "[\"menu:home\",\"menu:square\",\"use:agent\",\"use:knowledge\"]");
        createRole("auditor", "安全审计员", "审计操作留痕、数据分级与风险处置",
                "[\"授权审计范围内的智能体\"]",
                "[\"审计日志\",\"风险事件\",\"数据分级\"]",
                "[\"home\",\"govern\"]",
                "[\"menu:home\",\"menu:governance\",\"use:agent\",\"manage:audit\"]");
    }

    private void createRole(String key, String name, String description,
                            String usage, String manage, String modules, String permissions) {
        RoleEntity entity = new RoleEntity();
        entity.setRoleKey(key);
        entity.setName(name);
        entity.setDescription(description);
        entity.setUsageJson(usage);
        entity.setManageJson(manage);
        entity.setModulesJson(modules);
        entity.setPermissionsJson(permissions);
        entity.setBuiltin(true);
        roleRepository.save(entity);
    }

    /** 租户：与用户种子中的 tenantId 对齐 */
    private void seedTenants() {
        createTenant("t-1", "集团总部", "旗舰版", 500, 320, 1286000, "正常", LocalDate.now().plusYears(1));
        createTenant("t-2", "华东分公司", "专业版", 200, 130, 386000, "正常", LocalDate.now().plusMonths(8));
        createTenant("t-3", "客户服务中心", "标准版", 100, 88, 152000, "即将到期", LocalDate.now().plusMonths(1));
    }

    private void createTenant(String id, String name, String plan, int seats, int usedSeats,
                              long calls, String status, LocalDate expireAt) {
        TenantEntity entity = new TenantEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setPlan(plan);
        entity.setSeats(seats);
        entity.setUsedSeats(usedSeats);
        entity.setCalls(calls);
        entity.setStatus(status);
        entity.setExpireAt(expireAt);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        tenantRepository.save(entity);
    }
}
