package com.omnisynth.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** SSO / LDAP 登录流水（T-M16-05 / T-M16-06），用于映射追溯与降级可视化 */
@Entity
@Table(name = "os_sso_login_log")
public class SsoLoginLogEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 16)
    private String protocol;

    @Column(length = 120)
    private String account;

    /** 已开通 / 未开通 / 已停用 */
    @Column(length = 20)
    private String accountStatus;

    @Column(length = 1000)
    private String idpGroups;

    @Column(length = 30)
    private String mappedRole;

    @Column(nullable = false)
    private boolean degraded = false;

    @Column(length = 300)
    private String degradeReason;

    @Column(nullable = false)
    private boolean success = false;

    @Column(length = 500)
    private String detail;

    @Column(nullable = false, length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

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

    public String getAccount() {
        return account;
    }

    public void setAccount(String account) {
        this.account = account;
    }

    public String getAccountStatus() {
        return accountStatus;
    }

    public void setAccountStatus(String accountStatus) {
        this.accountStatus = accountStatus;
    }

    public String getIdpGroups() {
        return idpGroups;
    }

    public void setIdpGroups(String idpGroups) {
        this.idpGroups = idpGroups;
    }

    public String getMappedRole() {
        return mappedRole;
    }

    public void setMappedRole(String mappedRole) {
        this.mappedRole = mappedRole;
    }

    public boolean isDegraded() {
        return degraded;
    }

    public void setDegraded(boolean degraded) {
        this.degraded = degraded;
    }

    public String getDegradeReason() {
        return degradeReason;
    }

    public void setDegradeReason(String degradeReason) {
        this.degradeReason = degradeReason;
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
