package com.omnisynth.common;

/**
 * 统一响应包。
 *
 * <p>前后端契约：{@code code=0} 表示成功，非 0 表示业务失败；
 * HTTP 状态码始终与 code 保持一致（200 / 4xx / 5xx），便于网关与监控统一识别。</p>
 *
 * @param code    业务码：0 成功
 * @param message 提示信息
 * @param data    业务数据
 */
public record ApiResult<T>(int code, String message, T data) {

    public static <T> ApiResult<T> ok(T data) {
        return new ApiResult<>(0, "success", data);
    }

    public static ApiResult<Void> ok() {
        return new ApiResult<>(0, "success", null);
    }

    public static <T> ApiResult<T> fail(int code, String message) {
        return new ApiResult<>(code, message, null);
    }
}
