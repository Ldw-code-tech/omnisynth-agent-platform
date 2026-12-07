package com.omnisynth.search;

import com.omnisynth.common.ApiResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 全局搜索接口。
 */
@RestController
@RequestMapping("/api/v1/search")
public class SearchController {

    private final SearchService searchService;

    public SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    @GetMapping
    public ApiResult<SearchDtos.SearchResult> search(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "5") int limit) {
        return ApiResult.ok(searchService.search(keyword, limit));
    }
}
