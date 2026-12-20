package com.omnisynth.prompt;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * 专家资产（T-M6-05）：方法论 + SOP + 推荐工具/技能组合。
 *
 * <p>专家不是可执行体，而是「领域人设包」：被 {@code @专家} 指定时，
 * 把方法论与 SOP 拼进系统提示词，并带上推荐技能清单，由调用方决定是否执行技能。</p>
 */
@Entity
@Table(name = "os_expert")
public class ExpertEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId = "t-1";

    @Column(nullable = false, length = 80)
    private String name;

    /** {@code @} 别名：不含空格，保证 {@code @财务} 唯一命中 */
    @Column(nullable = false, length = 80)
    private String alias;

    @Column(length = 300)
    private String avatar;

    @Column(nullable = false, length = 40)
    private String category = "通用";

    @Column(length = 400)
    private String description;

    @Column(columnDefinition = "TEXT")
    private String methodology;

    @Column(columnDefinition = "TEXT")
    private String sop;

    /** 逗号分隔的工具名 */
    @Column(length = 1000)
    private String tools;

    /** 逗号分隔的技能别名 */
    @Column(length = 1000)
    private String skills;

    @Column(length = 64)
    private String promptTemplateId;

    @Column(length = 600)
    private String greeting;

    /** 草稿 / 待审批 / 已发布 / 已下架 */
    @Column(nullable = false, length = 16)
    private String status = "草稿";

    @Column(length = 64)
    private String owner;

    @Column(nullable = false)
    private boolean builtin = false;

    @Column(nullable = false)
    private int usageCount = 0;

    @Column(nullable = false)
    private double rating = 0;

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

    public String getAlias() {
        return alias;
    }

    public void setAlias(String alias) {
        this.alias = alias;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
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

    public String getMethodology() {
        return methodology;
    }

    public void setMethodology(String methodology) {
        this.methodology = methodology;
    }

    public String getSop() {
        return sop;
    }

    public void setSop(String sop) {
        this.sop = sop;
    }

    public String getTools() {
        return tools;
    }

    public void setTools(String tools) {
        this.tools = tools;
    }

    public String getSkills() {
        return skills;
    }

    public void setSkills(String skills) {
        this.skills = skills;
    }

    public String getPromptTemplateId() {
        return promptTemplateId;
    }

    public void setPromptTemplateId(String promptTemplateId) {
        this.promptTemplateId = promptTemplateId;
    }

    public String getGreeting() {
        return greeting;
    }

    public void setGreeting(String greeting) {
        this.greeting = greeting;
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

    public boolean isBuiltin() {
        return builtin;
    }

    public void setBuiltin(boolean builtin) {
        this.builtin = builtin;
    }

    public int getUsageCount() {
        return usageCount;
    }

    public void setUsageCount(int usageCount) {
        this.usageCount = usageCount;
    }

    public double getRating() {
        return rating;
    }

    public void setRating(double rating) {
        this.rating = rating;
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
