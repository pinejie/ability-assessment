package com.company.ability.security.provider;

import com.company.ability.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 票据模式适配器单测：地址拼装、形态声明、错误翻译。
 *
 * <p>真实兑换要连对方系统，不在单测覆盖范围（靠联调 §9 清单）。
 * 这里只测「不依赖网络也能确定对错」的部分 —— 而这些恰好是最容易写错的地方：
 * 多带一个 response_type、回调参数名用成 code、把 workcode 写成 id。</p>
 */
class TicketProviderTest {

    private final TicketProvider provider = new TicketProvider(new ObjectMapper());

    private static ProviderConfig config(String authorizeUrl, String tokenUrl, String userinfoField) {
        return new ProviderConfig(
                "ticket", "client-1", "secret-1",
                null,                       // 票据模式没有「认证中心根地址」这个概念
                authorizeUrl, tokenUrl,
                null,                       // 没有第三个地址
                userinfoField,
                null, null, null, null,
                "https://ca.example.com/sso/callback/7", 7L);
    }

    /** 配全了兑换所需各项的配置（走真实 exchange 用） */
    private static ProviderConfig exchangeable(String tokenUrl) {
        return new ProviderConfig(
                "ticket", "client-1", "secret-1", null,
                "https://p/authorize", tokenUrl, null,
                "workcode",
                "ticket", "GET", null, null,
                "https://ca.example.com/sso/callback/8", 8L);
    }

    @Test
    @DisplayName("类型标识为 ticket")
    void type() {
        assertEquals("ticket", provider.providerType());
        assertEquals(TicketProvider.TYPE, provider.providerType());
    }

    @Test
    @DisplayName("发起地址带 client_id / redirect_uri / state，且不带 response_type")
    void authorizeUrl() {
        String url = provider.buildAuthorizeUrl(
                config("https://portal.example.com/api/sso/authorize", "https://portal.example.com/api/sso/userinfo", null),
                "abc123");

        assertTrue(url.startsWith("https://portal.example.com/api/sso/authorize?"), url);
        assertTrue(url.contains("client_id=client-1"), url);
        assertTrue(url.contains("state=abc123"), url);
        // 回调地址必须编码，否则其中的 :// 会被对方截断
        assertTrue(url.contains("redirect_uri=https%3A%2F%2Fca.example.com%2Fsso%2Fcallback%2F7"), url);
        // response_type 是 OAuth2 的参数，票据模式没有；多传只会给对方添一个没定义的入参
        assertFalse(url.contains("response_type"), "票据模式不该带 response_type: " + url);
    }

    @Test
    @DisplayName("对方地址自带 query 时用 & 拼接，不出现第二个 ?")
    void authorizeUrlWithExistingQuery() {
        String url = provider.buildAuthorizeUrl(
                config("https://portal.example.com/api/sso/authorize?tenant=t1", "https://x/userinfo", null), "s");

        assertEquals(1, url.chars().filter(c -> c == '?').count(), "只应有一个问号: " + url);
        assertTrue(url.contains("?tenant=t1&"), url);
    }

    @Test
    @DisplayName("state 为空时不拼空的 state 参数")
    void authorizeUrlWithoutState() {
        String url = provider.buildAuthorizeUrl(
                config("https://p/authorize", "https://p/userinfo", null), null);

        assertFalse(url.contains("state="), url);
    }

    @Test
    @DisplayName("入口带来的 token 原样透传到 authorize 的 query（易捷宝 §3.2）")
    void passthroughTokenGoesToQuery() {
        String url = provider.buildAuthorizeUrl(
                config("https://portal.example.com/api/sso/authorize", "https://p/userinfo", null),
                "abc123", "8c1f3a9e5b2d47f0a6c8e1d3b5f7029c");

        assertTrue(url.contains("&token=8c1f3a9e5b2d47f0a6c8e1d3b5f7029c"), url);
        // 必须是 query 参数，不能是别的地方（文档 §6.1：浏览器 302 带不了自定义请求头）
        assertTrue(url.startsWith("https://portal.example.com/api/sso/authorize?"), url);
    }

    @Test
    @DisplayName("没有 token 时不拼 token 参数（不补空值，也不写 token=）")
    void noPassthroughMeansNoTokenParam() {
        assertFalse(provider.buildAuthorizeUrl(
                config("https://p/authorize", "https://p/userinfo", null), "s", null).contains("token="));
        assertFalse(provider.buildAuthorizeUrl(
                config("https://p/authorize", "https://p/userinfo", null), "s", "   ").contains("token="));
    }

    @Test
    @DisplayName("token 只是一次性凭证，不影响 state / redirect_uri 的拼装")
    void passthroughDoesNotDisturbOtherParams() {
        String url = provider.buildAuthorizeUrl(
                config("https://p/authorize", "https://p/userinfo", null), "s", "T1");

        assertTrue(url.contains("client_id=client-1"), url);
        assertTrue(url.contains("state=s"), url);
        assertTrue(url.contains("redirect_uri=https%3A%2F%2Fca.example.com%2Fsso%2Fcallback%2F7"), url);
        assertTrue(url.contains("token=T1"), url);
    }

    @Test
    @DisplayName("默认实现（泛微/OAuth2）忽略透传参数，行为与改造前一致")
    void defaultImplementationIgnoresPassthrough() {
        IdentityProvider plain = new IdentityProvider() {
            @Override public String providerType() { return "plain"; }
            @Override public String buildAuthorizeUrl(ProviderConfig c, String s) { return "base?state=" + s; }
            @Override public String exchange(ProviderConfig c, String ticket) { return "x"; }
        };

        assertEquals("base?state=s", plain.buildAuthorizeUrl(null, "s", "SHOULD_BE_IGNORED"));
    }

    @Test
    @DisplayName("发起地址没配：报可操作的错，指明该填哪一栏，而不是拼出 null?...")
    void missingAuthorizeUrlFailsClearly() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> provider.buildAuthorizeUrl(config(null, "https://p/userinfo", null), "s"));

        assertTrue(e.getMessage().contains("维度 7"), "应指明是哪个维度: " + e.getMessage());
        assertTrue(e.getMessage().contains("sso_authorize_url"), e.getMessage());
        assertTrue(e.getMessage().contains("没有固定路径"), "应说清为什么不能用根地址推导: " + e.getMessage());
    }

    @Test
    @DisplayName("票据兑换地址没配：同样报错，不拿 null 去请求")
    void missingTokenUrlFailsClearly() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> provider.exchange(config("https://p/authorize", null, null), "T"));

        assertTrue(e.getMessage().contains("sso_token_url"), e.getMessage());
    }

    @Test
    @DisplayName("票据为空：直接拒，不发一次注定失败的请求")
    void blankTicketRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> provider.exchange(config("https://p/authorize", "https://p/userinfo", null), "  "));

        assertTrue(e.getMessage().contains("票据"), e.getMessage());
    }

    @Test
    @DisplayName("票据模式的形态：两个地址、都要填、都推不出来、没有 access_token 这一步")
    void shape() {
        SsoShape shape = provider.shape();

        assertThat(shape.fields()).extracting(SsoField::key)
                .containsExactly("authorizeUrl", "tokenUrl");
        assertThat(shape.fields()).allMatch(SsoField::required);
        // 没有 access_token 这一步：配置页据此不显示「access_token 字段名」「用户信息请求方式」
        assertFalse(shape.accessTokenStep());
        // 推不出来：配置页据此不显示认证中心根地址框和「用根地址重新填」（留着只会让人以为填了有用）
        assertFalse(shape.derivableFromBase());
        // 票据模式没有「用户信息地址」这个概念，页面不该出现这个框
        assertFalse(shape.uses("profileUrl"));
    }

    @Test
    @DisplayName("三个固定路径都是 null：本协议无法由根地址推导任何地址")
    void noFixedPaths() {
        assertNull(provider.defaultAuthorizePath());
        assertNull(provider.defaultTokenPath());
        assertNull(provider.defaultProfilePath());
        // 因此 resolveUrl 在没配完整地址时返回 null，页面就显示空框
        assertNull(provider.resolveUrl(null, "https://portal.example.com", provider.defaultTokenPath()));
    }

    @Test
    @DisplayName("兑换请求方式没配：报明确一条，不再静默按 GET 走")
    void missingTokenMethodFailsClearly() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> provider.exchange(config("https://p/authorize", "https://p/userinfo", "workcode"), "T"));

        assertTrue(e.getMessage().contains("维度 7"), e.getMessage());
        assertTrue(e.getMessage().contains("sso_token_method"), e.getMessage());
    }

    @Test
    @DisplayName("不支持统一注销：不拼注销地址（规范里 logout 是可选项）")
    void noLogoutUrl() {
        assertNull(provider.buildLogoutUrl(config("https://p/authorize", "https://p/userinfo", null)));
    }

    // ==================== 兑换失败的真实形态（2026-11-27 实测） ====================
    //
    // 这三条不连外网：用 JDK 自带的 HttpServer 起一个假「对方系统」，让它按实测到的
    // 三种真实响应回话。之所以值得单独测，是因为文档写的那套（401 + JSON 错误码）
    // 和实际不一样，而按文档写出来的错误处理会让线上所有失败都显示成「无法解析」。

    /**
     * 起一个只回一种响应的假对方系统，跑完断言后自动关掉。
     *
     * @param status   返回的 HTTP 状态
     * @param body     响应体
     * @param location 3xx 时的 Location 头；null 表示不带
     */
    private void withFakePeer(int status, String body, String location,
                              java.util.function.Consumer<String> assertion) throws Exception {
        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/userinfo", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            if (location != null) {
                ex.getResponseHeaders().add("Location", location);
            }
            byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                ex.getResponseBody().write(bytes);
            }
            ex.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/userinfo";
            assertion.accept(url);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("密钥不对时对方 302 到登录页：报「对方不认可这次调用」并带出跳转目标，不跟随")
    void redirectMeansCredentialsRejected() throws Exception {
        withFakePeer(302, "", "http://peer/loginV.htm?ReturnUrl=x", url -> {
            BusinessException e = assertThrows(BusinessException.class,
                    () -> provider.exchange(exchangeable(url), "T"));

            // 跟随了就会拿到 200 + HTML，报「无法解析」—— 那正是要避免的
            assertFalse(e.getMessage().contains("无法解析"), "不该再报无法解析: " + e.getMessage());
            assertTrue(e.getMessage().contains("未认可"), e.getMessage());
            // 跳转地址要写出来：运维看到 loginV.htm 就知道是凭证问题
            assertTrue(e.getMessage().contains("loginV.htm"), e.getMessage());
            assertEquals(401, e.getCode());
        });
    }

    @Test
    @DisplayName("参数错误时对方回纯文本：把原文带出来，不再说「无法解析」")
    void plainTextErrorBodyIsSurfaced() throws Exception {
        withFakePeer(400, "错误的请求", null, url -> {
            BusinessException e = assertThrows(BusinessException.class,
                    () -> provider.exchange(exchangeable(url), "T"));

            assertTrue(e.getMessage().contains("错误的请求"), "应带出对方原文: " + e.getMessage());
            assertEquals(401, e.getCode());
        });
    }

    @Test
    @DisplayName("对方回 HTML 登录页（200）：说清是登录页而不是身份信息，不倾倒整页 HTML")
    void htmlBodyIsSummarized() throws Exception {
        String html = "<!DOCTYPE html><html><head><title>登录</title></head><body>"
                + "x".repeat(500) + "</body></html>";
        withFakePeer(200, html, null, url -> {
            BusinessException e = assertThrows(BusinessException.class,
                    () -> provider.exchange(exchangeable(url), "T"));

            assertTrue(e.getMessage().contains("HTML"), e.getMessage());
            assertTrue(e.getMessage().contains("登录页"), e.getMessage());
            // 不能把整页 HTML 塞进用户能看到的提示里
            assertFalse(e.getMessage().contains("<html"), e.getMessage());
            assertTrue(e.getMessage().length() < 300, "提示不该过长: " + e.getMessage().length());
        });
    }

    @Test
    @DisplayName("正常兑换：跳到对方系统拿回裸 JSON 里的工号")
    void happyPathReturnsWorkcode() throws Exception {
        withFakePeer(200, "{\"workcode\":\"2024188\",\"name\":\"张三\"}", null, url -> {
            String identity = provider.exchange(exchangeable(url), "T");

            assertEquals("2024188", identity);
        });
    }
}
