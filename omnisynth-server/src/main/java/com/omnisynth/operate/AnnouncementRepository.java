package com.omnisynth.operate;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 公告仓储。
 */
public interface AnnouncementRepository extends JpaRepository<AnnouncementEntity, String> {

    List<AnnouncementEntity> findAllByOrderByPublishedAtDesc();
}
