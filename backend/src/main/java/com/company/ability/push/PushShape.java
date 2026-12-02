package com.company.ability.push;

import java.util.List;

/**
 * 一个推送渠道在配置页上的全部可描述信息。
 *
 * <p><b>为什么要有这个</b>：原来页面上的推送块是写死的四个框（渠道 / agentId / 密钥 / 扩展 JSON），
 * 而其中只有「渠道」有真实消费端，另外三个从来没有任何代码读过 —— 页面上填了也没用。
 * 现在改成「渠道自己声明要哪几个框」，页面照着渲染：
 * 泛微只要一个「推送到哪套 泛微」，将来接企微再加「corpId / agentId / secret」，
 * 页面一行不用改。</p>
 *
 * <p><b>ready 那两项是给运维看的</b>：渠道的实现类在不在、服务器有没有给它配好数据库连接，
 * 是两件不同的事。后者只能由部署配置决定，页面上无法填。分开报出来，
 * 才能回答「为什么这个维度配了推送却不发消息」——这是日常被问得最多的一句。</p>
 *
 * @param fields   本渠道需要的输入项，页面按顺序渲染
 * @param targets  当前部署里已就绪的目标名（如 {@code oa-8080}），供目标下拉框使用
 * @param ready    本渠道在当前部署里能不能用（实现类存在 <b>且</b> 至少配好一个目标）
 * @param readyHint 不能用的原因，ready=true 时为 null
 */
public record PushShape(List<PushField> fields, List<String> targets, boolean ready, String readyHint) {

    /** 本渠道声明的字段里，按 key 取 */
    public PushField field(String key) {
        for (PushField f : fields) {
            if (f.key().equals(key)) {
                return f;
            }
        }
        return null;
    }

    public boolean uses(String key) {
        return field(key) != null;
    }
}
