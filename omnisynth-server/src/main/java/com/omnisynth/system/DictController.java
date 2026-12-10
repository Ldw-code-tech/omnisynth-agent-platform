package com.omnisynth.system;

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
import java.util.Map;

/**
 * 字典管理接口：字典类型、字典项的维护与下拉选项供给。
 */
@RestController
@RequestMapping("/api/v1/system/dict")
public class DictController {

    private final DictService dictService;

    public DictController(DictService dictService) {
        this.dictService = dictService;
    }

    /* ============================ 字典类型 ============================ */

    @GetMapping("/types")
    public ApiResult<List<DictDtos.DictTypeView>> listTypes() {
        return ApiResult.ok(dictService.listTypes());
    }

    @PostMapping("/types")
    public ApiResult<DictDtos.DictTypeView> createType(@Valid @RequestBody DictDtos.DictTypeCreateRequest request) {
        return ApiResult.ok(dictService.createType(request));
    }

    @PutMapping("/types/{id}")
    public ApiResult<DictDtos.DictTypeView> updateType(@PathVariable String id,
                                                       @Valid @RequestBody DictDtos.DictTypeUpdateRequest request) {
        return ApiResult.ok(dictService.updateType(id, request));
    }

    /** 删除字典类型：连同其下字典项一并删除 */
    @DeleteMapping("/types/{id}")
    public ApiResult<Void> deleteType(@PathVariable String id) {
        dictService.deleteType(id);
        return ApiResult.ok();
    }

    /* ============================ 字典项 ============================ */

    @GetMapping("/items")
    public ApiResult<List<DictDtos.DictItemView>> listItems(@RequestParam String typeCode) {
        return ApiResult.ok(dictService.listItems(typeCode));
    }

    @PostMapping("/items")
    public ApiResult<DictDtos.DictItemView> createItem(@Valid @RequestBody DictDtos.DictItemCreateRequest request) {
        return ApiResult.ok(dictService.createItem(request));
    }

    @PutMapping("/items/{id}")
    public ApiResult<DictDtos.DictItemView> updateItem(@PathVariable String id,
                                                       @Valid @RequestBody DictDtos.DictItemUpdateRequest request) {
        return ApiResult.ok(dictService.updateItem(id, request));
    }

    @DeleteMapping("/items/{id}")
    public ApiResult<Void> deleteItem(@PathVariable String id) {
        dictService.deleteItem(id);
        return ApiResult.ok();
    }

    /* ============================ 下拉选项 ============================ */

    /** 按编码取启用选项：供业务页面下拉框使用 */
    @GetMapping("/options/{code}")
    public ApiResult<List<DictDtos.DictOption>> options(@PathVariable String code) {
        return ApiResult.ok(dictService.options(code));
    }

    /** 批量按编码取启用选项：key 为字典编码 */
    @PostMapping("/options")
    public ApiResult<Map<String, List<DictDtos.DictOption>>> optionsBatch(@RequestBody DictDtos.DictOptionsRequest request) {
        return ApiResult.ok(dictService.optionsBatch(request.codes()));
    }
}
