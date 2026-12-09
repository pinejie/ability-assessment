package com.company.ability.service;

import com.company.ability.security.LoginUser;

/**
 * 单点登录服务：发起跳转 / 处理回调。
 *
 * <p>与改造前的差别只有一处：多了 {@code dimensionId} 参数。
 * 原来只有泛微一套配置，从 {@code application.yml} 读；现在配置在维度上，
 * 所以发起和回调都要指明是哪个维度。
 * 它的用途仅限于<b>找到正确的配置行</b> —— 认证完成后，这个参数不再参与任何判断，
 * 用户属于哪个维度由人员表反查（见 {@code DimensionIntegrationService.resolveDimension}）。</p>
 */
public interface SsoLoginService {

    /**
     * 生成跳转到认证中心的 authorize 地址（内部签发 state，走主套配置）。
     *
     * @param dimensionId 维度 ID；null 表示用默认维度（兜底泛微门户里不带维度号的旧链接）
     * @param from        登录完成后前端回跳路径（站内相对路径，可为空）
     */
    String buildLoginRedirectUrl(Long dimensionId, String from);

    /**
     * 同上，外加一个<b>原样透传</b>给对方的凭证。
     *
     * <p>入口链接形如 {@code /api/v1/auth/sso/login?p=8&token=T}：这个 {@code token} 是
     * 易捷宝 2.0 钉钉端生成的 60 秒一次性凭证，本端不解析、不存储，只负责带到 authorize 的
     * query 上（为什么只能放 query，见 {@code IdentityProvider#buildAuthorizeUrl} 的说明）。
     * 不带的后果是对方认不出用户、把已登录的人再赶去登录一次 —— 不报错，只是体验差。</p>
     *
     * <p><b>是否使用由协议决定</b>：泛微与标准 OAuth2 的入口没有这个参数，
     * 它们的 Provider 走默认实现直接忽略，行为与改造前完全一致。</p>
     *
     * @param passthrough 入口带来的一次性凭证；null/空表示没有
     */
    String buildLoginRedirectUrl(Long dimensionId, String from, String passthrough);

    /**
     * 按套别发起登录。
     *
     * <p><b>套别是什么</b>：一个维度可以有两套登录配置 —— 主套（维度自己的认证方，
     * 如新材泛微）与备用套（集团泛微，sql/78，人人都有账号）。入口链接带
     * {@code s=alt} 表示本次从集团泛微门户进来，用备用套的密钥兑换票据。
     * 不带或缺省 = 主套，所有旧链接零影响。套别随 state 记一份，
     * 回调时找回同一套（见 {@code SsoStateService}）。</p>
     *
     * @param variant 套别：null / main = 主套，alt = 备用套
     */
    String buildLoginRedirectUrl(Long dimensionId, String from, String passthrough, String variant);

    /**
     * 处理回调：校验 state → 按该维度配置的协议兑换出身份值 →
     * 按该维度配置的匹配字段查在职人员 → 签发本系统 JWT
     *
     * @param dimensionId 维度 ID；null 表示用默认维度
     * @param ticket      回调携带的临时票据
     * @param state       发起时签发的 state
     * @return 登录结果（token + 用户 + 回跳地址）
     */
    SsoLoginResult authenticate(Long dimensionId, String ticket, String state);

    /**
     * 同上，外加发起时记录的登录套别。
     *
     * <p><b>回调时优先信 state 里记的</b>：state 是服务端签发的，它说这次登录走备用套，
     * 就必须用备用套的密钥兑换 —— 前端再传一次反而可能错。{@code variant} 只在
     * state 缺省（门户菜单直链 authorize，无本端发起动作）时兜底。</p>
     *
     * @param variant 调用方显式传来的套别（可为空）；state 里记的优先
     */
    SsoLoginResult authenticate(Long dimensionId, String ticket, String state, String variant);

    /**
     * 登出地址：按该维度配置拼出对方认证中心的统一注销地址。
     *
     * @param dimensionId 维度 ID；null 表示用默认维度
     * @return 注销地址；该协议不支持统一注销时返回 null
     */
    String buildLogoutUrl(Long dimensionId);

    /**
     * 登出地址，按套别取对应那套配置的认证中心。
     *
     * @param variant 套别：null / main = 主套，alt = 备用套
     */
    String buildLogoutUrl(Long dimensionId, String variant);

    /**
     * 该维度回调 URL 里携带票据的参数名（泛微 ticket / 标准 OAuth2 code），主套。
     *
     * <p>前端回调页要用它决定去 URL 里取哪个参数。维度没配置或维度不存在时返回 null，
     * 前端按「依次试 ticket、code」兜底 —— 泛微门户里挂出去的旧链接不带维度号，
     * 这条路径必须还能走通。</p>
     *
     * @param dimensionId 维度 ID；null 表示用默认维度
     */
    String callbackParamOf(Long dimensionId);

    /**
     * 同上，按套别取。备用套没配置时返回 null，前端照旧兜底。
     *
     * @param variant 套别：null / main = 主套，alt = 备用套
     */
    String callbackParamOf(Long dimensionId, String variant);

    /**
     * 登录结果
     *
     * @param token    本系统 JWT
     * @param user     登录用户
     * @param redirect 前端回跳路径（已校验，仅站内相对路径）
     */
    record SsoLoginResult(String token, LoginUser user, String redirect) {
    }
}
