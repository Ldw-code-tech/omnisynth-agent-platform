package com.omnisynth.operate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 平台公告。
 *
 * <p>用于发布平台公告、版本更新与培训通知，是运营中心对外触达的统一入口。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_announcement")
public class AnnouncementEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 160)
    private String title;

    /** 平台公告 / 版本更新 / 培训通知 */
    @Column(length = 20)
    private String type = "平台公告";

    @Column(length = 40)
    private String publisher;

    @Column(columnDefinition = "TEXT")
    private String content;

    @Column(nullable = false)
    private LocalDateTime publishedAt;
}
