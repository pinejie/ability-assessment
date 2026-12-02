package com.company.ability.security.provider;

import java.util.List;

/**
 * 单点登录协议适配器。
 *
 * <p><b>它只回答一个问题</b>：手里这张票，是谁的？
 * 至于这人能不能进系统（在不在岗、有没有匹配记录），不归它管 ——
 * 那是 {@code SsoLoginServiceImpl} 的事。这条边界让每个 Provider 都能独立单测，
 * 不需要准备人员表。</p>
 *
 * <p><b>为什么按类型注册而不是按配置实例化</b>：一个 Provider 实现对应一种协议，
 * 参数（client_id / 密钥 / 网址）每次调用时传进来。这样同一个协议接三个不同系统，
 * 只需要三行配置、一个实现类。反过来（一个系统一个实现）会退化成复制粘贴。</p>
 *
 * <p><b>新增一种协议要做的事</b>：
 * <ol>
 *   <li>实现本接口，{@link #providerType()} 返回一个新的类型名</li>
 *   <li>加进 {@code IdentityProviderRegistry}（Spring 自动收集 {@code @Component}）</li>
 *   <li>在数据库里把某个维度的 {@code sso_provider_type} 配成它</li>
 * </ol>
 * 业务代码一行不动。</p>
 */
public interface IdentityProvider {

    /**
     * 协议类型标识，与 {@code uf_assess_dimension_integration.sso_provider_type} 对应。
     * 必须是稳定的字符串（会存进数据库）。
     */
    String providerType();

    /**
     * 拼装跳转到对方认证中心的地址（浏览器 302 用）。
     *
     * @param config 该维度的登录配置
     * @param state  一次性随机串，用于防 CSRF 并携带回跳路径；对方会原样带回
     */
    String buildAuthorizeUrl(ProviderConfig config, String state);

    /**
     * 带<b>透传参数</b>的发起地址（易捷宝 2.0 的 {@code token} 就是这样要的）。
     *
     * <p><b>为什么单开一个重载、而不是把参数塞进 {@link ProviderConfig}</b>：
     * 这个值来自<b>本次点击</b>的入口链接，每次都不一样，用完即弃；
     * ProviderConfig 描述的是「这个维度怎么配的」，是长期的、静态的。
     * 把一次性的请求值放进配置对象，等于让所有读配置的地方都得想一想
     * 「这个字段这次有没有意义」—— 那正是配置类腐化的开始。</p>
     *
     * <p><b>默认实现直接忽略它</b>：泛微与标准 OAuth2 的 authorize 都没有这个口子，
     * 给它们加一个没定义过的 query 参数，好的实现会忽略、严格的实现会判参数错误。
     * 只有协议自己知道要不要带、带成什么名字，所以由协议覆盖。</p>
     *
     * <p><b>只能放 query，不能放请求头</b>（易捷宝文档 §6.1）：authorize 是浏览器 302
     * 跳过去的，浏览器发起的跳转带不了自定义请求头。这是 HTTP 协议层面的限制，
     * 不是实现选择。</p>
     *
     * @param passthrough 入口链接上带的一次性凭证；null 或空表示本次没有，不拼这个参数
     */
    default String buildAuthorizeUrl(ProviderConfig config, String state, String passthrough) {
        return buildAuthorizeUrl(config, state);
    }

    /**
     * 用回调拿到的票据换出身份值。
     *
     * <p>返回的是「对方系统里的用户标识」—— <b>契约上必须是工号</b>。
     * 拿到之后由 {@code SsoLoginServiceImpl} 去 {@code HrmResource.workcode} 查人，
     * 这一列全系统唯一，不再按维度配置切换。Provider 只负责把工号取出来。</p>
     *
     * @param config 该维度的登录配置
     * @param ticket 回调携带的临时票据（各协议叫法不同：ticket / code）
     * @return 工号，非空
     * @throws com.company.ability.exception.BusinessException 兑换失败（票据过期、对方报错等）
     */
    String exchange(ProviderConfig config, String ticket);

    /**
     * 拼装统一注销地址。不需要统一注销的协议返回 null。
     */
    default String buildLogoutUrl(ProviderConfig config) {
        return null;
    }

    /**
     * 本协议返回身份值的<b>字段是否由协议固定</b>。
     *
     * <p>返回非 null 表示「这个协议的响应结构是标准化的，工号永远在那一层」——
     * 泛微 profile 就是这样（文档 §1.3：{@code attributes.workcode}）。
     * 这时配置里的 {@code sso_userinfo_field} 不参与取身份值，配置页也不显示这个输入框：
     * 让每个维度手填一个不可能填错、也不该有第二个答案的值，只是多一处能配错的地方。</p>
     *
     * <p>返回 null 表示各家字段名不一样（标准 OAuth2 / OIDC 的 claim、票据模式自定义的
     * JSON），必须逐维度问对方、再显式填。</p>
     *
     * <p><b>不管哪种协议，返回的都必须是工号</b>：本系统认人只认
     * {@code HrmResource.workcode}。第三方接入时这条要写进对接文档的验收项 ——
     * 对方想用登录名、手机号还是身份证登录都可以，但<b>兑换出来的必须是工号</b>。</p>
     */
    default String fixedIdentityField() {
        return null;
    }

    // ==================== 关于「协议默认值」 ====================
    //
    // 这里原来有四个方法：defaultCallbackParam / defaultTokenMethod /
    // defaultProfileMethod / defaultAccessTokenField，配置留空时就用它们兜底。
    // 2026-11-25 删掉了。理由不是「多几个方法麻烦」，而是那套兜底让必填形同虚设：
    // 配置页上四个框可以一直空着，登录照样能跑，于是没人知道库里那一栏其实是空的；
    // 等到对方换了参数名（ticket → code，GET → POST），表现是「回调地址缺少票据」，
    // 查配置页却发现那一栏「有东西」（那是 placeholder，不是值）。
    // 现在这四个值必须逐维度显式填写，读不到就报「维度 X 的某栏未配置」。
    //
    // 三个固定路径方法保留：它们不参与登录取值，只供配置页的「用根地址重新填」按钮
    // 省一次手工输入 —— 按下去是把值<b>写进输入框</b>，用户看得见、也能改，
    // 与「服务端偷偷兜底」是两回事。

    // ==================== 三个接口的固定路径 ====================
    //
    // 泛微的认证接口路径是固定的（/sso/oauth2.0/authorize 等），配了站点根就能一次把
    // 三个地址算出来填进输入框。标准 OAuth2 / OIDC 没有「固定路径」这回事 ——
    // 路径由对方给的 discovery 文档或应用注册页决定，每家都不一样，猜不出来。
    // 所以接口默认返回 null（＝本协议无法推导），需要协议自己覆盖。

    /** 发起认证接口在根地址下的固定路径；null 表示本协议无法由根地址推导 */
    default String defaultAuthorizePath() {
        return null;
    }

    /** 票据兑换接口的固定路径；null 同上 */
    default String defaultTokenPath() {
        return null;
    }

    /** 用户信息接口的固定路径；null 同上 */
    default String defaultProfilePath() {
        return null;
    }

    // ==================== 配置页形态 ====================

    /**
     * 本协议在配置页上需要哪些字段、怎么称呼、哪些必填。
     *
     * <p><b>默认实现覆盖「标准 OAuth2 / OIDC 那种没有固定路径」的形态</b>：
     * 三个接口全部手填、全部必填、没有可按下让系统代填的路径。泛微这种路径固定的，
     * 自己覆盖这个方法提供三个 path（只用于「用根地址重新填」这个省手工的按钮）。</p>
     *
     * <p><b>{@code derivableFromBase} 为什么不让人手填</b>：它和三个 {@code default*Path()}
     * 说的是同一件事 —— 有固定路径才推得出来。分成两个地方写，迟早出现
     * 「声明说推不出来、但路径方法返回了非空」这种自相矛盾。这里直接从路径方法推。</p>
     */
    default SsoShape shape() {
        boolean derivable = defaultAuthorizePath() != null
                && defaultTokenPath() != null
                && defaultProfilePath() != null;
        return new SsoShape(
                List.of(
                        SsoField.required("authorizeUrl", "发起认证地址",
                                "浏览器 302 到这里，由对方判断登录态并出票。"),
                        SsoField.required("tokenUrl", "票据兑换地址",
                                "服务端直连，用票据换访问凭证。"),
                        SsoField.required("profileUrl", "用户信息地址",
                                "服务端直连，用访问凭证换用户标识。")),
                true,
                derivable);
    }

    /**
     * 把「可能留空的地址」展开成实际会请求的完整 URL。
     *
     * <p><b>为什么这个展开放在协议上、并且对外公开</b>：配置页要显示的就是「点下去会打到哪」。
     * 如果页面自己在前端拼一遍、真正发请求时后端再拼一遍，两份逻辑迟早不一致 ——
     * 那时页面上显示的地址是对的，请求打到的地址是错的，排查会非常费劲。
     * 只留这一个实现，两边都调它。</p>
     *
     * @param explicitUrl 配置里填的完整地址（可空）
     * @param baseUrl     认证中心根地址（可空）
     * @param path        该协议在这个接口上的固定路径（可空＝本协议无法推导）
     * @return 完整地址；两条路都走不通时返回 null（页面就显示为空）
     */
    default String resolveUrl(String explicitUrl, String baseUrl, String path) {
        if (explicitUrl != null && !explicitUrl.isBlank()) {
            return explicitUrl.trim();
        }
        if (path == null || baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        String trimmed = baseUrl.trim();
        if (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed + path;
    }
}
