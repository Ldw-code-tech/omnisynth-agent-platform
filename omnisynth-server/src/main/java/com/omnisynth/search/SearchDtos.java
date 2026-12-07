package com.omnisynth.search;

import java.util.List;

/**
 * 全局搜索响应模型。
 */
public final class SearchDtos {

    private SearchDtos() {
    }

    /** 搜索结果项：统一描述不同资产类型 */
    public record SearchHit(String type, String id, String title, String subtitle,
                            String status, String updatedAt) {
    }

    public record SearchResult(String keyword, int total, List<SearchHit> hits) {
    }
}
