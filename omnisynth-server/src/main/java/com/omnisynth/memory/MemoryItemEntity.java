package com.omnisynth.memory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** 记忆条目（T-M4-01）：一条「关于用户的事实」，注入时直接使用 content 文本 */
@Entity
@Table(name = "os_memory_item")
public class MemoryItemEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String versionId;

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 40)
    private String tenantId = "t-1";

    /** preference / background / conclusion / instruction */
    @Column(nullable = false, length = 20)
    private String category = "preference";

    @Column(nullable = false, length = 1000)
    private String content;

    /** 正文 SHA-256 摘要：与 version_id 组成唯一键做去重（content 本身过长，MySQL 无法直接建唯一索引） */
    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash = "";

    /** 归一化检索键：小写去标点，用于相关度词命中 */
    @Column(length = 500)
    private String keywords;

    /** auto 自动抽取 / manual 手动新增 */
    @Column(nullable = false, length = 16)
    private String source = "manual";

    @Column(length = 120)
    private String sourceRef;

    @Column(length = 200)
    private String sourceLabel;

    /** pending 待确认 / active 已生效 / archived 已归档 */
    @Column(nullable = false, length = 16)
    private String status = "active";

    @Column(nullable = false)
    private double importance = 0.5;

    @Column(nullable = false)
    private int hitCount = 0;

    private LocalDateTime lastHitAt;

    @Column(nullable = false)
    private boolean enabled = true;

    /** 被遗忘机制标记为可清理 */
    @Column(nullable = false)
    private boolean stale = false;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getVersionId() {
        return versionId;
    }

    public void setVersionId(String versionId) {
        this.versionId = versionId;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getContentHash() {
        return contentHash;
    }

    public void setContentHash(String contentHash) {
        this.contentHash = contentHash;
    }

    public String getKeywords() {
        return keywords;
    }

    public void setKeywords(String keywords) {
        this.keywords = keywords;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getSourceRef() {
        return sourceRef;
    }

    public void setSourceRef(String sourceRef) {
        this.sourceRef = sourceRef;
    }

    public String getSourceLabel() {
        return sourceLabel;
    }

    public void setSourceLabel(String sourceLabel) {
        this.sourceLabel = sourceLabel;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public double getImportance() {
        return importance;
    }

    public void setImportance(double importance) {
        this.importance = importance;
    }

    public int getHitCount() {
        return hitCount;
    }

    public void setHitCount(int hitCount) {
        this.hitCount = hitCount;
    }

    public LocalDateTime getLastHitAt() {
        return lastHitAt;
    }

    public void setLastHitAt(LocalDateTime lastHitAt) {
        this.lastHitAt = lastHitAt;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isStale() {
        return stale;
    }

    public void setStale(boolean stale) {
        this.stale = stale;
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
