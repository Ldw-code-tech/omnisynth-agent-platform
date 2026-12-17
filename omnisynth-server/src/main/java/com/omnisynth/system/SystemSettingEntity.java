package com.omnisynth.system;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 平台级系统设置（单行表，固定主键 "global"）。
 *
 * <p>承载品牌与合规类全局配置：平台名称、副标题、LOGO、登录欢迎语、
 * 页脚版权文案、备案号与联系邮箱。前端登录页与门户在登录前即可读取，
 * 因此 GET 接口在安全配置中放行匿名访问，写接口仍要求管理员权限。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_system_setting")
public class SystemSettingEntity {

    /** 固定单行主键，保证配置全局唯一 */
    @Id
    @Column(length = 20)
    private String id = "global";

    /** 平台名称（侧栏品牌区、面包屑、登录页、门户导航与浏览器标题） */
    @Column(nullable = false, length = 40)
    private String platformName = "万象智合";

    /** 平台副标题（品牌区第二行小字，如 OmniSynth） */
    @Column(length = 60)
    private String platformSubtitle = "OmniSynth";

    /** LOGO：图片 data URI（前端上传前已压缩），为空时回退显示平台名称首字 */
    @Column(columnDefinition = "text")
    private String logo;

    /** 登录页视觉图片：图片 data URI（前端上传前已压缩），为空时回退默认 CSS 插画 */
    @Column(columnDefinition = "text")
    private String loginVisual;

    /** 登录页欢迎语（品牌介绍区副文案） */
    @Column(length = 200)
    private String loginSlogan;

    /** 门户页脚版权文案 */
    @Column(length = 120)
    private String footerText;

    /** ICP 备案号（页脚展示） */
    @Column(length = 60)
    private String beianNo;

    /** 平台联系邮箱 */
    @Column(length = 80)
    private String contactEmail;

    private LocalDateTime updatedAt;
}
