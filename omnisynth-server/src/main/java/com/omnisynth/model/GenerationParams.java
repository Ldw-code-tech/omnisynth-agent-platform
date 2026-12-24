package com.omnisynth.model;

/**
 * 模型生成参数：一次调用里可调的采样约束。
 *
 * <p>平台侧不限制输出长度：{@code maxTokens} 恒为 null，请求体里不会出现 {@code max_tokens}，
 * 能输出多长由模型自身上下文窗口决定。各字段为 null 表示不指定。</p>
 *
 * @param temperature      温度，0-2，越高越发散
 * @param topP             核采样，0-1，与温度二选一调即可
 * @param maxTokens        仅作兼容保留，平台不再下发该参数
 * @param frequencyPenalty 频率惩罚，-2~2，正值抑制重复用词
 */
public record GenerationParams(Double temperature, Double topP, Integer maxTokens, Double frequencyPenalty) {

    /** 全部走默认值 */
    public static final GenerationParams DEFAULTS = new GenerationParams(null, null, null, null);

    /** 只指定采样参数（温度 / Top P / 频率惩罚），输出长度交给模型 */
    public static GenerationParams of(Double temperature, Double topP, Double frequencyPenalty) {
        return new GenerationParams(temperature, topP, null, frequencyPenalty);
    }

    /** 把非空参数写入 OpenAI 兼容的请求体；未指定的项不出现，由上游取默认值 */
    public void applyTo(java.util.Map<String, Object> body, double defaultTemperature) {
        body.put("temperature", temperature == null ? defaultTemperature : temperature);
        if (topP != null) {
            body.put("top_p", topP);
        }
        if (frequencyPenalty != null) {
            body.put("frequency_penalty", frequencyPenalty);
        }
    }
}
