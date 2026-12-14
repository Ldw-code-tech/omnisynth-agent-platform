package com.omnisynth.engine;

import com.omnisynth.planner.TaskPlan;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 外部发送类动作识别闸（T-M14-06）。
 *
 * <h3>为什么要有这一层</h3>
 * <p>「不可逆」和「外部可见」是两件不同的事，风险性质也不同：</p>
 * <ul>
 *   <li><b>不可逆</b>（如沙箱里执行代码）：影响面在系统内部，出错可以重建环境；</li>
 *   <li><b>外部可见</b>（如发邮件、发消息、调外部 API 推送）：一旦发出就追不回来，
 *       代表的是「组织的对外表态」，这是 T-M14-06 要求 100% 人工确认的根本原因。</li>
 * </ul>
 * <p>因此识别规则不能只看工具自带的 {@code irreversible()} 标记，还必须能
 * 按工具名 / 参数特征认出「会打到外部去」的动作。本类把这些判定收敛到一处，
 * 一期工作流与二期任务都走同一套口径，避免「同一种动作在两个入口一处拦一处放行」。</p>
 *
 * <h3>判定顺序</h3>
 * <ol>
 *   <li>计划显式标记 {@code risky=true}：优先级最高，规划器或用户已认定有风险；</li>
 *   <li>工具名命中外部发送名单（{@link #EXTERNAL_SEND_TOOLS}）；</li>
 *   <li>工具名包含外部发送关键字（如 {@code *_send}、{@code *_publish}、{@code *_notify}）；</li>
 *   <li>参数特征命中：出现收件人、外部地址、Webhook 等键名。</li>
 * </ol>
 * <p>命中任一条即判定需要人工确认，<b>没有「白名单绕过」通道</b> —— 这是
 * 「不可绕过」验收标准的前提。</p>
 */
@Component
public class HitlGate {

    /**
     * 外部发送类工具名（精确匹配）。
     *
     * <p>当前内置工具集中还没有真正的发送动作，这里是面向后续扩展的登记表：
     * 一旦引入 {@code mail_send}、{@code im_send} 这类工具，只需在此登记即可被拦截，
     * 不需要改动执行器。名字用下划线小写，与 {@code BuiltinTool#name()} 保持一致。</p>
     */
    private static final Set<String> EXTERNAL_SEND_TOOLS = Set.of(
            "mail_send", "email_send", "im_send", "sms_send",
            "webhook_push", "notify_send", "publish_post", "http_post"
    );

    /**
     * 外部发送类工具名关键字（包含匹配）。
     *
     * <p>用「动词后缀」识别，而不是维护穷举清单：新增 {@code dingtalk_send}
     * 这类工具时无需登记也能被拦住。宁可多拦一次（用户确认一下即可），
     * 也不能漏放一次对外发送。</p>
     */
    private static final List<String> EXTERNAL_SEND_KEYWORDS = List.of(
            "_send", "send_", "_push", "push_", "_publish", "_notify", "_dispatch",
            "_upload_public", "post_message", "send_message", "send_mail", "send_email"
    );

    /**
     * 参数键名特征：出现这些键说明动作会打到系统外部。
     *
     * <p>覆盖收件人、外部 URL、Webhook、外部手机号等。键名比较时忽略大小写与下划线。</p>
     */
    private static final List<String> EXTERNAL_ARG_KEYS = List.of(
            "to", "recipient", "recipients", "cc", "bcc", "receiver",
            "webhook", "webhookurl", "callbackurl", "externalurl",
            "phone", "mobileno", "email", "mailto"
    );

    /**
     * 判定该方法步骤是否需要人工确认（T-M14-06 + T-M2-08 共用入口）。
     *
     * @param step      计划步骤
     * @param irreversible 工具自带的不可逆标记（工具未注册时传 false）
     * @param args      工具实参（模型步骤 / 知识步骤传空即可）
     * @return 判定结果；{@link RiskVerdict#hitlRequired()} 为 true 时必须拦截
     */
    public RiskVerdict evaluate(TaskPlan.PlanStep step, boolean irreversible, Map<String, Object> args) {
        // ① 计划显式标记：最高优先级，规划器或用户已认定高风险
        if (step.risky()) {
            return RiskVerdict.hitl("计划已标记为高风险步骤");
        }

        // ② 不可逆动作：一旦执行无法回滚，同样需要人工确认
        if (irreversible) {
            return RiskVerdict.hitl("该工具为不可逆动作，执行后无法回滚");
        }

        // ③ 工具名精确命中外部发送名单
        String toolName = normalize(step.toolName());
        if (!toolName.isEmpty() && EXTERNAL_SEND_TOOLS.contains(toolName)) {
            return RiskVerdict.hitl("该工具会向外部发送内容（" + step.toolName() + "），发出后无法撤回");
        }

        // ④ 工具名包含发送类关键字：覆盖未登记的新工具
        for (String keyword : EXTERNAL_SEND_KEYWORDS) {
            if (!toolName.isEmpty() && toolName.contains(keyword)) {
                return RiskVerdict.hitl("工具名表明这是外部发送动作（" + step.toolName() + "），需要人工确认");
            }
        }

        // ⑤ 参数特征：出现收件人 / 外部地址 / Webhook 等键名
        String hitKey = firstExternalArgKey(args);
        if (hitKey != null) {
            return RiskVerdict.hitl("工具参数包含外部发送字段「" + hitKey + "」，需要人工确认");
        }

        return RiskVerdict.pass();
    }

    /**
     * 判定结果。
     *
     * @param hitlRequired 是否需要人工确认
     * @param reason       拦截原因（前端确认卡片直接展示，必须让人看懂「为什么拦」）
     */
    public record RiskVerdict(boolean hitlRequired, String reason) {

        public static RiskVerdict hitl(String reason) {
            return new RiskVerdict(true, reason);
        }

        public static RiskVerdict pass() {
            return new RiskVerdict(false, null);
        }
    }

    /** 找出第一个命中外部发送特征的参数键（返回原始键名，便于提示） */
    private String firstExternalArgKey(Map<String, Object> args) {
        if (args == null || args.isEmpty()) {
            return null;
        }
        for (String rawKey : args.keySet()) {
            String normalized = normalize(rawKey).replace("_", "");
            if (normalized.isEmpty()) {
                continue;
            }
            for (String candidate : EXTERNAL_ARG_KEYS) {
                String target = candidate.replace("_", "");
                // 完全相等或作为后缀出现（如 receiverEmail）都算命中
                if (normalized.equals(target) || normalized.endsWith(target)) {
                    return rawKey;
                }
            }
        }
        return null;
    }

    /** 统一小写并去空白：工具名与参数键名比较前的归一化 */
    private String normalize(String text) {
        return text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
    }
}
