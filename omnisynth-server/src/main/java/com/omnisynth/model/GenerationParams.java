package com.omnisynth.model;

/**
 * 模型生成参数：一次调用里可调的采样与长度约束。
 *
 * <p>各字段均可为 null，表示「不指定，走平台或模型默认值」。这样调用方只需传自己关心的项，
 * 不必为每个入口都填一套完整参数。</p>
 *
 * @param temperature      温度，0-2，越高越发散
 * @param topP             核采样，0-1，与温度二选一调即可
 * @param maxTokens        单次回答的最大输出 tokens
 * @param frequencyPenalty 频率惩罚，-2~2，正值抑制重复用词
 */
public record GenerationParams(Double temperature, Double topP, Integer maxTokens, Double frequencyPenalty) {

    /** 全部走默认值 */
    public static final GenerationParams DEFAULTS = new GenerationParams(null, null, null, null);

    public static GenerationParams of(Double temperature, Integer maxTokens) {
        return new GenerationParams(temperature, null, maxTokens, null);
    }

    /** 把非空参数写入 OpenAI 兼容的请求体；未指定的项不出现，由上游取默认值 */
    public void applyTo(java.util.Map<String, Object> body, double defaultTemperature) {
        body.put("temperature", temperature == null ? defaultTemperature : temperature);
        if (topP != null) {
            body.put("top_p", topP);
        }
        if (maxTokens != null) {
            body.put("max_tokens", maxTokens);
        }
        if (frequencyPenalty != null) {
            body.put("frequency_penalty", frequencyPenalty);
        }
    }
}
