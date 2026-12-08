package com.omnisynth.catalog;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 组件中心与原子库接口。
 */
@RestController
@RequestMapping("/api/v1")
public class CatalogController {

    private final CatalogService catalogService;

    public CatalogController(CatalogService catalogService) {
        this.catalogService = catalogService;
    }

    /* ============================ 组件 ============================ */

    @GetMapping("/components")
    public ApiResult<List<CatalogDtos.ComponentView>> components(@RequestParam(required = false) String category) {
        return ApiResult.ok(catalogService.listComponents(category));
    }

    @PostMapping("/components")
    public ApiResult<CatalogDtos.ComponentView> createComponent(
            @Valid @RequestBody CatalogDtos.ComponentRequest request) {
        return ApiResult.ok(catalogService.createComponent(request));
    }

    @PutMapping("/components/{id}")
    public ApiResult<CatalogDtos.ComponentView> updateComponent(
            @PathVariable String id, @Valid @RequestBody CatalogDtos.ComponentRequest request) {
        return ApiResult.ok(catalogService.updateComponent(id, request));
    }

    @DeleteMapping("/components/{id}")
    public ApiResult<Void> deleteComponent(@PathVariable String id) {
        catalogService.deleteComponent(id);
        return ApiResult.ok();
    }

    /* ============================ 原子 ============================ */

    @GetMapping("/atoms")
    public ApiResult<List<CatalogDtos.AtomView>> atoms(@RequestParam(required = false) String category) {
        return ApiResult.ok(catalogService.listAtoms(category));
    }

    @PostMapping("/atoms")
    public ApiResult<CatalogDtos.AtomView> createAtom(@Valid @RequestBody CatalogDtos.AtomRequest request) {
        return ApiResult.ok(catalogService.createAtom(request));
    }

    @PutMapping("/atoms/{id}")
    public ApiResult<CatalogDtos.AtomView> updateAtom(@PathVariable String id,
                                                      @Valid @RequestBody CatalogDtos.AtomRequest request) {
        return ApiResult.ok(catalogService.updateAtom(id, request));
    }

    @DeleteMapping("/atoms/{id}")
    public ApiResult<Void> deleteAtom(@PathVariable String id) {
        catalogService.deleteAtom(id);
        return ApiResult.ok();
    }

    @GetMapping("/catalog/stats")
    public ApiResult<CatalogDtos.StatsView> stats() {
        return ApiResult.ok(catalogService.stats());
    }
}
