package com.omnisynth.planner.tools;

/**
 * 工具异常（T-M2-05 / T-M2-09）。
 *
 * <p>两类失败分开抛，执行器据此走不同路径：</p>
 * <ul>
 *   <li>{@code retryable=true}：临时性失败（网络抖动、沙箱忙），
 *       执行器做指数退避重试；</li>
 *   <li>{@code retryable=false}：确定性失败（参数非法、文件不存在、命令被安全拦截），
 *       重试没有意义，直接进入降级或人工介入。</li>
 * </ul>
 */
public class ToolException extends RuntimeException {

    /** 是否值得重试 */
    private final boolean retryable;

    public ToolException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public ToolException(String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }

    /** 快捷构造：可重试错误（网络类） */
    public static ToolException retryable(String message) {
        return new ToolException(message, true);
    }

    /** 快捷构造：确定性错误（参数 / 资源不存在 / 被拦截） */
    public static ToolException fatal(String message) {
        return new ToolException(message, false);
    }
}
