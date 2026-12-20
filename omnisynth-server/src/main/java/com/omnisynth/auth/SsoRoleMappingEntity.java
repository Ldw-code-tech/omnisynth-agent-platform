package com.omnisynth.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** IdP 角色/组 → 平台角色映射（T-M16-05），唯一键 (protocol, idp_group, role_key) */
@Entity
@Table(name = "os_sso_role_mapping")
public class SsoRoleMappingEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** oidc / saml / ldap，* 表示全部协议生效 */
    @Column(nullable = false, length = 16)
    private String protocol = "*";

    /** IdP 侧角色名或组名 */
    @Column(nullable = false, length = 200)
    private String idpGroup;

    /** 平台角色 key，必须存在于 os_role */
    @Column(nullable = false, length = 30)
    private String roleKey;

    @Column(nullable = false, length = 40)
    private String tenantId = "t-1";

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(length = 300)
    private String description;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getProtocol() {
        return protocol;
    }

    public void setProtocol(String protocol) {
        this.protocol = protocol;
    }

    public String getIdpGroup() {
        return idpGroup;
    }

    public void setIdpGroup(String idpGroup) {
        this.idpGroup = idpGroup;
    }

    public String getRoleKey() {
        return roleKey;
    }

    public void setRoleKey(String roleKey) {
        this.roleKey = roleKey;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
