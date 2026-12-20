package com.omnisynth.prompt;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** 提示词模板（T-M6-01）：可复用、可版本化、带 {@code {{变量}}} 占位符的提示词资产 */
@Entity
@Table(name = "os_prompt_template")
public class PromptTemplateEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId = "t-1";

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 40)
    private String category = "通用";

    @Column(length = 400)
    private String description;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    /** 逗号分隔的变量名清单 */
    @Column(length = 1000)
    private String variables;

    /** 变量默认值：每行 key=value */
    @Column(columnDefinition = "TEXT")
    private String defaultValues;

    /** 模板自带的人设提示（可选） */
    @Column(columnDefinition = "TEXT")
    private String systemHint;

    @Column(nullable = false, length = 20)
    private String version = "v1.0";

    /** 草稿 / 待审批 / 已发布 / 已下架 */
    @Column(nullable = false, length = 16)
    private String status = "草稿";

    @Column(length = 64)
    private String owner;

    @Column(nullable = false)
    private boolean publicFlag = false;

    @Column(nullable = false)
    private int usageCount = 0;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getVariables() {
        return variables;
    }

    public void setVariables(String variables) {
        this.variables = variables;
    }

    public String getDefaultValues() {
        return defaultValues;
    }

    public void setDefaultValues(String defaultValues) {
        this.defaultValues = defaultValues;
    }

    public String getSystemHint() {
        return systemHint;
    }

    public void setSystemHint(String systemHint) {
        this.systemHint = systemHint;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getOwner() {
        return owner;
    }

    public void setOwner(String owner) {
        this.owner = owner;
    }

    public boolean isPublicFlag() {
        return publicFlag;
    }

    public void setPublicFlag(boolean publicFlag) {
        this.publicFlag = publicFlag;
    }

    public int getUsageCount() {
        return usageCount;
    }

    public void setUsageCount(int usageCount) {
        this.usageCount = usageCount;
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
