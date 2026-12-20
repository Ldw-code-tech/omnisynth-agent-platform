package com.omnisynth.auth;

import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.secret.SecretProviderRouter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.naming.Context;
import javax.naming.NamingEnumeration;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import java.util.ArrayList;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;

/**
 * LDAP / Active Directory 认证与组同步（T-M16-04）。
 *
 * <p>两种模式，按配置自动选择：</p>
 * <ul>
 *   <li><b>直绑模式</b>（{@code ldap-bind-dn-pattern} 非空）：用 {@code uid={0},ou=...} 拼 DN
 *       直接绑定，适合 OpenLDAP 且账号 DN 规则固定；</li>
 *   <li><b>搜索模式</b>（配置了 {@code ldap-manager-dn}）：先用服务账号搜索用户真实 DN，
 *       再用用户 DN + 密码绑定，适合 AD（账号 DN 不规则）与需要同步组的场景。</li>
 * </ul>
 *
 * <p>组同步口径：优先读 {@code memberOf}（AD 默认），无该属性时用 {@code group-filter}
 * 反向搜索组（OpenLDAP）。组列表用于 {@link SsoRoleMappingService} 的映射，
 * 一个组都没命中时按最小权限授 {@code sso.default-role}。</p>
 *
 * <p>安全约束：</p>
 * <ul>
 *   <li>过滤模板中的 {@code {0}} 会被 LDAP 转义，防注入；</li>
 *   <li>密码只用于 bind，不落日志、不落库；</li>
 *   <li>绑定失败统一返回 401「账号或密码错误」，不暴露「账号不存在」；</li>
 *   <li>连接/读取超时取 {@code sso.ldap-timeout-ms}，IdP 不可达时抛 502 由上层决定降级。</li>
 * </ul>
 */
@Component
public class LdapAuthenticator {

    private static final Logger log = LoggerFactory.getLogger(LdapAuthenticator.class);

    private static final String AD_GROUP_ATTRIBUTE = "memberOf";

    private final OmniProperties properties;
    private final SecretProviderRouter secretRouter;

    public LdapAuthenticator(OmniProperties properties, SecretProviderRouter secretRouter) {
        this.properties = properties;
        this.secretRouter = secretRouter;
    }

    /** 认证结果：账号、展示名、DN、组列表 */
    public record Result(String account, String displayName, String dn, List<String> groups) {
    }

    /**
     * 用账号密码认证 LDAP。
     *
     * @param account  登录账号（sAMAccountName / uid / mail 均可，由 user-filter 决定）
     * @param password 明文密码，仅用于本次 bind
     * @throws BizException 401 凭据错误 / 502 目录不可达
     */
    public Result authenticate(String account, String password) {
        OmniProperties.Sso config = properties.getSso();
        if (account == null || account.isBlank() || password == null || password.isEmpty()) {
            throw new BizException(400, "账号和密码不能为空");
        }
        if (config.getLdapUrl() == null || config.getLdapUrl().isBlank()) {
            throw new BizException(501, "LDAP 未配置：请先设置 omnisynth.sso.ldap-url");
        }
        Hashtable<String, String> env = baseEnv(config);
        String userDn;
        List<String> groups = new ArrayList<>();
        String displayName = account;
        env.put(Context.SECURITY_AUTHENTICATION, "simple");

        if (config.getLdapManagerDn() != null && !config.getLdapManagerDn().isBlank()) {
            // 搜索模式：服务账号先查真实 DN，再用用户凭据校验
            String managerPassword = secretRouter.resolve(config.getLdapManagerPasswordRef());
            if (managerPassword.isBlank()) {
                throw new BizException(501, "LDAP 服务账号密码未配置，无法搜索用户");
            }
            env.put(Context.SECURITY_PRINCIPAL, config.getLdapManagerDn());
            env.put(Context.SECURITY_CREDENTIALS, managerPassword);
            DirContext context = null;
            try {
                context = new InitialDirContext(env);
                SearchResult found = searchUser(context, config, account);
                if (found == null) {
                    throw new BizException(401, "账号或密码错误");
                }
                userDn = found.getNameInNamespace();
                displayName = attribute(found.getAttributes(), "displayName", "cn", account);
                groups.addAll(readGroups(context, config, found, userDn));
            } catch (BizException e) {
                throw e;
            } catch (Exception e) {
                throw new BizException(502, "LDAP 目录不可达：" + e.getMessage());
            } finally {
                closeQuietly(context);
            }
            env.put(Context.SECURITY_PRINCIPAL, userDn);
            env.put(Context.SECURITY_CREDENTIALS, password);
        } else {
            userDn = config.getLdapBindDnPattern().replace("{0}", escape(account));
            env.put(Context.SECURITY_PRINCIPAL, userDn);
            env.put(Context.SECURITY_CREDENTIALS, password);
        }

        DirContext context = null;
        try {
            context = new InitialDirContext(env);
            // 能建立上下文即绑定成功；同时补一次组同步（直绑模式下也尽量取组）
            if (groups.isEmpty() && config.getLdapGroupBase() != null && !config.getLdapGroupBase().isBlank()) {
                groups.addAll(searchGroupsByFilter(context, config, userDn));
            }
            return new Result(account.trim(), displayName, userDn, groups);
        } catch (BizException e) {
            throw e;
        } catch (javax.naming.AuthenticationException e) {
            throw new BizException(401, "账号或密码错误");
        } catch (Exception e) {
            throw new BizException(502, "LDAP 目录不可达：" + e.getMessage());
        } finally {
            closeQuietly(context);
        }
    }

    /** JNDI 上下文既不实现 AutoCloseable，也不允许用 try-with-resources，统一手工关闭 */
    private void closeQuietly(DirContext context) {
        if (context != null) {
            try {
                context.close();
            } catch (Exception e) {
                log.debug("关闭 LDAP 上下文失败：{}", e.getMessage());
            }
        }
    }

    /** 连通性探测：用服务账号搜一次基准 DN，供设置页展示 */
    public boolean probe() {
        OmniProperties.Sso config = properties.getSso();
        if (config.getLdapUrl() == null || config.getLdapUrl().isBlank()) {
            return false;
        }
        Hashtable<String, String> env = baseEnv(config);
        String password = secretRouter.resolve(config.getLdapManagerPasswordRef());
        if (config.getLdapManagerDn() != null && !config.getLdapManagerDn().isBlank() && !password.isBlank()) {
            env.put(Context.SECURITY_PRINCIPAL, config.getLdapManagerDn());
            env.put(Context.SECURITY_CREDENTIALS, password);
        } else {
            env.put(Context.SECURITY_AUTHENTICATION, "none");
        }
        DirContext context = null;
        try {
            context = new InitialDirContext(env);
            SearchControls controls = new SearchControls();
            controls.setSearchScope(SearchControls.OBJECT_SCOPE);
            controls.setCountLimit(1);
            String base = config.getLdapUserBase() == null || config.getLdapUserBase().isBlank()
                    ? "" : config.getLdapUserBase();
            NamingEnumeration<SearchResult> results = context.search(base, "(objectClass=*)", controls);
            if (results != null) {
                results.close();
            }
            return true;
        } catch (Exception e) {
            log.debug("LDAP 探测失败：{}", e.getMessage());
            return false;
        } finally {
            closeQuietly(context);
        }
    }

    /* ============================================================
     * 内部搜索实现
     * ============================================================ */

    private Hashtable<String, String> baseEnv(OmniProperties.Sso config) {
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(Context.PROVIDER_URL, config.getLdapUrl());
        env.put("com.sun.jndi.ldap.connect.timeout",
                String.valueOf(Math.max(500, config.getLdapTimeoutMs())));
        env.put("com.sun.jndi.ldap.read.timeout",
                String.valueOf(Math.max(500, config.getLdapTimeoutMs())));
        env.put(Context.REFERRAL, "ignore");
        return env;
    }

    private SearchResult searchUser(DirContext context, OmniProperties.Sso config, String account)
            throws Exception {
        String filter = config.getLdapUserFilter().replace("{0}", escape(account));
        SearchControls controls = new SearchControls();
        controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        controls.setCountLimit(2);
        controls.setReturningAttributes(new String[]{"displayName", "cn", "sAMAccountName", "mail",
                AD_GROUP_ATTRIBUTE});
        String base = config.getLdapUserBase() == null ? "" : config.getLdapUserBase();
        NamingEnumeration<SearchResult> results = context.search(base, filter, controls);
        try {
            if (!results.hasMore()) {
                return null;
            }
            return results.next();
        } finally {
            if (results != null) {
                results.close();
            }
        }
    }

    /** 读 memberOf（AD）；无该属性时用 group-filter 反向搜索 */
    private List<String> readGroups(DirContext context, OmniProperties.Sso config,
                                    SearchResult result, String userDn) {
        List<String> groups = new ArrayList<>();
        Attributes attributes = result.getAttributes();
        Attribute memberOf = attributes.get(config.getLdapGroupAttribute() == null
                ? AD_GROUP_ATTRIBUTE : config.getLdapGroupAttribute());
        if (memberOf != null) {
            try {
                NamingEnumeration<?> values = memberOf.getAll();
                while (values.hasMore()) {
                    groups.add(commonName(String.valueOf(values.next())));
                }
            } catch (Exception e) {
                log.debug("memberOf 读取失败：{}", e.getMessage());
            }
        }
        if (groups.isEmpty() && config.getLdapGroupBase() != null
                && !config.getLdapGroupBase().isBlank()) {
            groups.addAll(searchGroupsByFilter(context, config, userDn));
        }
        return groups;
    }

    /** OpenLDAP 反向搜索：组过滤模板中 {0} 替换为用户 DN */
    private List<String> searchGroupsByFilter(DirContext context, OmniProperties.Sso config,
                                              String userDn) {
        List<String> groups = new ArrayList<>();
        try {
            String filter = config.getLdapGroupFilter().replace("{0}", escape(userDn));
            SearchControls controls = new SearchControls();
            controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
            controls.setCountLimit(200);
            controls.setReturningAttributes(new String[]{"cn"});
            NamingEnumeration<SearchResult> results = context.search(config.getLdapGroupBase(), filter, controls);
            try {
                while (results.hasMore()) {
                    groups.add(attribute(results.next().getAttributes(), "cn", "cn", ""));
                }
            } finally {
                if (results != null) {
                    results.close();
                }
            }
        } catch (Exception e) {
            log.debug("组反向搜索失败：{}", e.getMessage());
        }
        return groups.stream().filter(g -> !g.isBlank()).toList();
    }

    private String attribute(Attributes attributes, String primary, String fallback, String defaultValue) {
        for (String name : new String[]{primary, fallback}) {
            try {
                Attribute attribute = attributes.get(name);
                if (attribute != null && attribute.get() != null) {
                    return String.valueOf(attribute.get()).trim();
                }
            } catch (Exception e) {
                // 属性不存在属于常见情况，忽略
            }
        }
        return defaultValue;
    }

    /** AD 的 memberOf 是完整 DN，取第一个 CN= 作为组名 */
    static String commonName(String dn) {
        if (dn == null) {
            return "";
        }
        for (String part : dn.split(",")) {
            String trimmed = part.trim();
            if (trimmed.toLowerCase(Locale.ROOT).startsWith("cn=")) {
                return trimmed.substring(3).trim();
            }
        }
        return dn.trim();
    }

    /** RFC 4515 转义：防止账号里的 * ( ) \ 改变过滤语义 */
    static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (char c : value.toCharArray()) {
            switch (c) {
                case '\\' -> builder.append("\\5c");
                case '*' -> builder.append("\\2a");
                case '(' -> builder.append("\\28");
                case ')' -> builder.append("\\29");
                case '\u0000' -> builder.append("\\00");
                default -> builder.append(c);
            }
        }
        return builder.toString();
    }
}
