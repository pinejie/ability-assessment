package com.company.ability.service;

/**
 * 单点登录的「套别」：一个维度可以有两套登录配置（sql/78）。
 *
 * <p><b>为什么要有一个套别参数</b>：主套是维度自己的认证方（如新材泛微），
 * 备用套是集团泛微（人人都有账号）。从哪个门户进来，就用哪一套的密钥兑换票据 ——
 * 入口链接上的 {@code s=alt} 就是这个选择，服务端在 state 里再记一份，
 * 回调时以 state 记的为准（服务端签发的最可信）。</p>
 *
 * <p><b>只有一个备用值</b>：请求里带了其它值一律按主套处理，不为「以后可能再加第三套」
 * 留字符串解析的口子 —— 真有第三套时，加常量、改归一逻辑、补校验，是一处显式改动，
 * 比现在就支持任意字符串更不容易错配密钥。</p>
 */
public final class SsoVariant {

    /** 主套：维度自己配置的那一套（历史行为，s 参数缺省时的走向） */
    public static final String MAIN = "main";

    /** 备用套：集团泛微那一套，入口链接带 s=alt 时启用 */
    public static final String VARIANT_ALT = "alt";

    private SsoVariant() {
    }

    /**
     * 归一外部传来的套别：只有 {@code alt} 算备用，其余（null / main / 乱填的值）
     * 全部按主套处理。乱填按主套而不是报错，是因为门户旧链接不带任何套别参数，
     * 这条路径必须零改动地继续工作。
     */
    public static boolean isAlt(String variant) {
        return VARIANT_ALT.equals(variant);
    }
}
