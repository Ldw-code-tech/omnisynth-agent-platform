package com.omnisynth.system;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 字典管理接口的请求与响应模型（字典类型与字典项）。
 */
public final class DictDtos {

    private DictDtos() {
    }

    /** 字典类型视图：附带字典项数量，便于列表页展示 */
    public record DictTypeView(
            String id,
            String code,
            String name,
            String description,
            String status,
            int itemCount,
            String createdAt,
            String updatedAt
    ) {
    }

    /** 字典类型创建请求 */
    public record DictTypeCreateRequest(
            @NotBlank @Pattern(regexp = "^[a-z][a-z0-9_]{1,59}$", message = "字典编码需小写字母开头，2-60 位小写字母、数字或下划线")
            String code,
            @NotBlank @Size(max = 60) String name,
            @Size(max = 200) String description,
            @Size(max = 10) String status
    ) {
    }

    /** 字典类型更新请求：编码创建后不可改，避免前端按编码缓存的选项失效 */
    public record DictTypeUpdateRequest(
            @NotBlank @Size(max = 60) String name,
            @Size(max = 200) String description,
            @Size(max = 10) String status
    ) {
    }

    /** 字典项视图 */
    public record DictItemView(
            String id,
            String typeCode,
            String label,
            String value,
            int sortOrder,
            String status,
            String description,
            String createdAt,
            String updatedAt
    ) {
    }

    /** 字典项创建请求 */
    public record DictItemCreateRequest(
            @NotBlank @Size(max = 60) String typeCode,
            @NotBlank @Size(max = 60) String label,
            @NotBlank @Size(max = 60) String value,
            @NotNull Integer sortOrder,
            @Size(max = 10) String status,
            @Size(max = 200) String description
    ) {
    }

    /** 字典项更新请求 */
    public record DictItemUpdateRequest(
            @NotBlank @Size(max = 60) String label,
            @NotBlank @Size(max = 60) String value,
            @NotNull Integer sortOrder,
            @Size(max = 10) String status,
            @Size(max = 200) String description
    ) {
    }

    /** 下拉选项（供各业务页面按编码取用，仅返回启用项） */
    public record DictOption(String label, String value) {
    }

    /** 批量按编码取选项：一次请求多个字典编码，减少页面首屏请求数 */
    public record DictOptionsRequest(List<String> codes) {
    }
}
