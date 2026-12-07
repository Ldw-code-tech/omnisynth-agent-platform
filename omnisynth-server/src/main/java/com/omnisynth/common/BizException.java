package com.omnisynth.common;

/**
 * 业务异常。
 *
 * <p>用于表达可预期的业务失败（参数不合法、状态不允许、资源不存在等），
 * 由全局异常处理器转换为统一响应包，避免在 Controller 中重复写 try/catch。</p>
 */
public class BizException extends RuntimeException {

    /** 业务码，同时作为 HTTP 状态码返回 */
    private final int code;

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public static BizException badRequest(String message) {
        return new BizException(400, message);
    }

    public static BizException notFound(String message) {
        return new BizException(404, message);
    }

    public static BizException conflict(String message) {
        return new BizException(409, message);
    }

    public int getCode() {
        return code;
    }
}
