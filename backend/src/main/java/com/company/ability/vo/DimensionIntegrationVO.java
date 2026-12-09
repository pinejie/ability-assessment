package com.company.ability.vo;

import lombok.Data;

/**
 * 维度集成配置（登录 + 推送）的读模型。
 *
 * <p><b>密钥永远不回显</b>：{@code clientSecret} 在这个 VO 里只承载「有没有配」这一个信息 ——
 * 有值时写 {@link #SECRET_MASK}，没配时为 null。把密文或明文吐给前端等于把密钥暴露在
 * 浏览器历史、代理日志、开发者工具里，而这些地方都不该有它。</p>
 *
 * <p>保存时前端把 {@link #SECRET_MASK} 原样传回来，表示「不修改」——
 * 与「清空」是两个不同的意思。详见 {@code DimensionIntegrationSaveDTO}。</p>
 */
@Data
public class DimensionIntegrationVO {

    /** 密钥占位符：前端原样回传表示不修改 */
    public static final String SECRET_MASK = "__UNCHANGED__";

    private Long dimensionId;

    /** 维度名称，弹窗标题用，省一次查询 */
    private String dimensionName;

    // ===== 登录 =====
    private Boolean ssoEnabled;
    private String ssoProviderType;
    private String ssoClientId;
    /** 已配置时恒为 {@link #SECRET_MASK}，未配置为 null */
    private String ssoClientSecret;
    private String ssoBaseUrl;
    private String ssoAuthorizeUrl;
    private String ssoTokenUrl;
    private String ssoProfileUrl;
    private String ssoUserinfoField;
    /** 回调参数名；库里没配就是 null（不再用协议默认值填进来） */
    private String ssoCallbackParam;
    /** GET / POST；库里没配就是 null */
    private String ssoTokenMethod;
    private String ssoProfileMethod;
    /** 兑换响应里取票据的字段名；库里没配就是 null */
    private String ssoAccessTokenField;
    private String ssoRedirectPath;

    // ===== 备用登录（sql/78，集团泛微）=====
    // 整组可空：altSsoProviderType 为 null = 该维度没配备用登录，页面据此显示「未配置」。
    // 密钥规则与主套一致：配了返回 SECRET_MASK，没配为 null，绝不回显真实值。
    private String altSsoProviderType;
    private String altSsoClientId;
    private String altSsoClientSecret;
    private String altSsoBaseUrl;
    private String altSsoAuthorizeUrl;
    private String altSsoTokenUrl;
    private String altSsoProfileUrl;
    private String altSsoUserinfoField;
    private String altSsoCallbackParam;
    private String altSsoTokenMethod;
    private String altSsoProfileMethod;
    private String altSsoAccessTokenField;
    private String altSsoRedirectPath;

    /** 备用协议在配置页上的形态；备用没配置时为 null，页面据此隐藏备用表单 */
    private com.company.ability.security.provider.SsoShape altSsoShape;

    /**
     * 备用登录实际会用的完整回调地址。备用注册在集团泛微一侧，回调地址与主套独立，
     * 要把这里的值交给集团泛微登记白名单。备用没配置时为 null。
     */
    private String altCallbackUrl;

    // ===== 协议固定路径（只读，仅供「用根地址重新填」这个按钮代填） =====
    //
    // 2026-11-25 删掉了原来那一组「协议默认值」字段（defaultCallbackParam /
    // defaultTokenMethod / defaultProfileMethod / defaultAccessTokenField /
    // defaultUserinfoField）。它们只用来在输入框里做 placeholder，而 placeholder
    // 让用户以为「这栏已经有值了」，于是库里一直空着也能一路保存。现在不回了：
    // 页面上每个必填框都必须真的有字。
    //
    // 剩下这三个路径不参与登录取值，只让「用根地址重新填」按钮把三个地址一次代填进输入框。
    // null＝本协议没有固定路径（标准 OAuth2 / 票据模式），按钮不出现。
    private String defaultAuthorizePath;
    private String defaultTokenPath;
    private String defaultProfilePath;

    /**
     * 当前协议在配置页上的形态：用哪几个地址、要不要 access_token 那一步。
     *
     * <p><b>为什么整块回给前端，而不是让前端按协议名写死</b>：页面原来写死三行地址框，
     * 接第二个协议时就会出现「页面有个框、协议里没这个接口」。形态跟着协议走，
     * 前端只负责照着渲染，新增协议不用改页面。</p>
     */
    private com.company.ability.security.provider.SsoShape ssoShape;

    /**
     * 该维度<b>实际</b>会用的完整回调地址，如 {@code https://ca.zhongda.cn/sso/callback/4}。
     *
     * <p>给三方注册回调白名单时要用精确值，原来只能自己拿「站点根 + 相对路径」手拼。
     * 这里由服务端拼好（与真正发起登录时用的是同一份逻辑），页面上直接显示、可复制。</p>
     *
     * <p>站点根（{@code assess.fill-base-url}）没配时为 null —— 不编造域名。</p>
     */
    private String callbackUrl;

    // ===== 推送 =====
    private Boolean pushEnabled;
    private String pushChannel;
    /** 推送目标名（部署里配好的，如 oa-8080）；null＝用该渠道默认目标 */
    private String pushTarget;
    private String pushExtraJson;

    /**
     * 当前渠道在配置页上的形态：要哪几个框、有哪些可选目标、能不能用。
     *
     * <p>页面照着它渲染推送块，不按渠道名写死。拿不到时（渠道未实现）页面显示
     * 「该渠道没有实现」，而不是留一个能保存的假表单。</p>
     */
    private com.company.ability.push.PushShape pushShape;

    /** 该维度是否已有配置行；false 时页面提示「尚未配置，点击填写」 */
    private Boolean configured;
}
