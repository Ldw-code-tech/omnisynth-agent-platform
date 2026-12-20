package com.omnisynth.prompt;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * 模板调试对比记录（T-M6-04）。
 *
 * <p>一次调试 = 一条记录：同一输入在多模板 / 多模型下的输出并排保存，
 * 保存的是「当时看到的结果」，后续模板改版不会影响历史对比。</p>
 */
@Entity
@Table(name = "os_prompt_debug_run")
public class PromptDebugRunEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId = "t-1";

    @Column(nullable = false, length = 120)
    private String title;

    /** 调试输入：用户问题原文 */
    @Column(columnDefinition = "TEXT")
    private String input;

    /** 变量值：每行 key=value */
    @Column(columnDefinition = "TEXT")
    private String variables;

    /** 对比结果：每行一段「模板@模型 | 耗时 | 输出」，不做 JSON 列以兼容 H2/MySQL */
    @Column(columnDefinition = "TEXT")
    private String results;

    /** 参与对比的模板 id，逗号分隔 */
    @Column(length = 1000)
    private String templateIds;

    /** 参与对比的模型 ref，逗号分隔 */
    @Column(length = 1000)
    private String modelRefs;

    @Column(length = 64)
    private String owner;

    private LocalDateTime createdAt;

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

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getInput() {
        return input;
    }

    public void setInput(String input) {
        this.input = input;
    }

    public String getVariables() {
        return variables;
    }

    public void setVariables(String variables) {
        this.variables = variables;
    }

    public String getResults() {
        return results;
    }

    public void setResults(String results) {
        this.results = results;
    }

    public String getTemplateIds() {
        return templateIds;
    }

    public void setTemplateIds(String templateIds) {
        this.templateIds = templateIds;
    }

    public String getModelRefs() {
        return modelRefs;
    }

    public void setModelRefs(String modelRefs) {
        this.modelRefs = modelRefs;
    }

    public String getOwner() {
        return owner;
    }

    public void setOwner(String owner) {
        this.owner = owner;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
