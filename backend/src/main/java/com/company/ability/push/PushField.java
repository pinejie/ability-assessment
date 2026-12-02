package com.company.ability.push;

/**
 * 推送渠道在配置页上的一个输入项。
 *
 * <p>与单点登录那套 {@code SsoField} 是同一个思路：页面显示哪几个框，由渠道自己声明，
 * 页面照着渲染 —— 不按渠道名写死「泛微长这样、企微长那样」。加一个渠道只要实现
 * {@link PushChannel#shape()}，页面一行不用改。</p>
 *
 * @param key      表单字段名，与 {@code DimensionIntegrationSaveDTO} 里的字段对应
 * @param label    页面上的标签
 * @param required 是否必填（保存时服务端按这个查，前端也按这个标红星）
 * @param hint     框下面那行说明，写「这一项影响什么」，不写字段含义
 * @param kind     控件形态：文本框 / 数字框 / 目标下拉
 */
public record PushField(String key, String label, boolean required, String hint, Kind kind) {

    /** 控件形态。页面按它决定渲染成输入框还是下拉框 */
    public enum Kind {
        /** 普通文本 */
        TEXT,
        /** 数字（消息类型码这类） */
        NUMBER,
        /** 推送目标下拉，选项来自部署配置里已就绪的目标 */
        TARGET
    }

    /** 必填的目标下拉 */
    public static PushField target(String key, String label, String hint) {
        return new PushField(key, label, true, hint, Kind.TARGET);
    }

    /** 可选的自定义项：本渠道用不上时不填也没事 */
    public static PushField optionalText(String key, String label, String hint) {
        return new PushField(key, label, false, hint, Kind.TEXT);
    }
}
