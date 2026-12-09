package com.company.ability.service;

import com.company.ability.exception.BusinessException;
import com.company.ability.service.DimensionIntegrationService.IntegrationRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 配置页读配置必须<b>直读库</b>，不能走缓存（2026-11-27 踩到的真实故障）。
 *
 * <p><b>事故经过</b>：接入易捷宝时用 SQL 直接往表里插了维度 8/9 两行，
 * 然后调保存接口写密钥。保存逻辑有一条「回调路径不能让页面改，把库里现有的写回去」
 * （这条本身是对的，见 {@code DimensionIntegrationController.save}），
 * 但它当时读到的是<b>缓存</b> —— 缓存里还没有这两行，于是 {@code existingRow == null}，
 * 写回去的值就是 NULL。</p>
 *
 * <p>结果：刚配好的 {@code /sso/callback/8} 被自己的一次保存清空，该维度所有人
 * 回调过来都会因为回调地址与对方白名单不一致而被拒（对方逐字符比对）。
 * 更隐蔽的是保存接口返回「保存成功」，没有任何异常。</p>
 *
 * <p>所以这里钉死一条：<b>直接改库之后，{@code find()} 必须能立刻看到</b>。
 * 这条测试不依赖 Mockito 的桩，走的是真实 JdbcTemplate —— 桩会把缓存这层也桩掉，
 * 那样永远测不出这个 bug。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("维度集成配置：find() 直读库，改库后立刻可见")
class DimensionIntegrationFindTest {

    private static final long DIM = 9801L;

    @Autowired
    private DimensionIntegrationService integrationService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("直接 INSERT 一行后 find() 立刻读得到（不受缓存影响）")
    void findSeesRowInsertedDirectly() {
        // 先确认初始状态：没有这一行
        jdbc.update("DELETE FROM uf_assess_dimension_integration WHERE dimension_id = ?", DIM);
        assertEquals(null, integrationService.find(DIM), "前置条件：这一行还不存在");

        jdbc.update("INSERT INTO uf_assess_dimension_integration "
                        + "(dimension_id, sso_enabled, sso_provider_type, sso_client_id, sso_client_secret, "
                        + " sso_authorize_url, sso_token_url, sso_userinfo_field, sso_callback_param, "
                        + " sso_token_method, sso_redirect_path, push_enabled, push_channel) "
                        + "VALUES (?, 1, 'ticket', 'cid', NULL, 'http://p/auth', 'http://p/info', "
                        + "        'workcode', 'ticket', 'GET', '/sso/callback/8', 0, 'weaver')",
                DIM);

        IntegrationRow row = integrationService.find(DIM);

        assertNotNull(row, "直接改库后必须读得到；读不到说明 find() 还在读缓存");
        assertEquals("/sso/callback/8", row.ssoRedirectPath(),
                "回调路径必须读得出来 —— 保存逻辑靠它写回，读不到就会被清成 NULL");
        assertEquals("ticket", row.ssoProviderType());
        assertEquals("http://p/info", row.ssoTokenUrl());
    }

    @Test
    @DisplayName("直接 UPDATE 一行后 find() 立刻反映新值")
    void findReflectsDirectUpdate() {
        jdbc.update("DELETE FROM uf_assess_dimension_integration WHERE dimension_id = ?", DIM);
        jdbc.update("INSERT INTO uf_assess_dimension_integration "
                        + "(dimension_id, sso_enabled, sso_provider_type, sso_client_id, sso_client_secret, "
                        + " sso_authorize_url, sso_token_url, sso_userinfo_field, sso_callback_param, "
                        + " sso_token_method, sso_redirect_path, push_enabled, push_channel) "
                        + "VALUES (?, 1, 'ticket', 'cid', NULL, 'http://p/auth', 'http://p/info', "
                        + "        'workcode', 'ticket', 'GET', '/sso/callback/8', 0, 'weaver')",
                DIM);
        assertEquals("/sso/callback/8", integrationService.find(DIM).ssoRedirectPath());

        jdbc.update("UPDATE uf_assess_dimension_integration SET sso_redirect_path = ? WHERE dimension_id = ?",
                "/sso/callback/9", DIM);

        assertEquals("/sso/callback/9", integrationService.find(DIM).ssoRedirectPath(),
                "改库之后必须看到新值，否则保存逻辑会拿旧值覆盖");
    }

    @Test
    @DisplayName("没有这一行时返回 null，不抛异常（配置页据此显示「尚未配置」）")
    void findReturnsNullWhenAbsent() {
        jdbc.update("DELETE FROM uf_assess_dimension_integration WHERE dimension_id = ?", DIM);

        assertEquals(null, integrationService.find(DIM));
    }

    // ==================== 备用登录（sql/78）====================

    private static final String ALT_COLUMNS =
            "alt_sso_provider_type, alt_sso_client_id, alt_sso_client_secret, alt_sso_base_url, "
                    + "alt_sso_authorize_url, alt_sso_token_url, alt_sso_userinfo_field, "
                    + "alt_sso_callback_param, alt_sso_token_method, alt_sso_redirect_path";

    private void insertRowWithAlt() {
        jdbc.update("DELETE FROM uf_assess_dimension_integration WHERE dimension_id = ?", DIM);
        seedDimension();
        integrationService.invalidate();
        jdbc.update("INSERT INTO uf_assess_dimension_integration "
                        + "(dimension_id, sso_enabled, sso_provider_type, sso_client_id, sso_client_secret, "
                        + " sso_authorize_url, sso_token_url, sso_userinfo_field, sso_callback_param, "
                        + " sso_token_method, sso_redirect_path, push_enabled, push_channel, "
                        + " " + ALT_COLUMNS + ") "
                        + "VALUES (?, 1, 'ticket', 'cid', NULL, 'http://p/auth', 'http://p/info', "
                        + "        'workcode', 'ticket', 'GET', '/sso/callback/8', 0, 'weaver', "
                        + "        'weaver', 'group-cid', 'alt-secret-plain', 'http://group', "
                        + "        'http://group/sso/oauth2.0/authorize', 'http://group/sso/oauth2.0/accessToken', "
                        + "        'workcode', 'ticket', 'GET', '/sso/callback/8')",
                DIM);
        integrationService.invalidate();
    }

    /**
     * loginConfig / callbackParamOf 走缓存，而缓存加载 SQL 与 uf_assess_dimension 内连
     * （只认 status=1 且未删除的维度）—— 没有维度主表那行，集成表插了也读不到，
     * 表现为「维度 9801 未配置单点登录」。
     */
    private void seedDimension() {
        jdbc.update("MERGE INTO uf_assess_dimension (id, dimension_name, status, deleted) "
                + "KEY(id) VALUES (?, '备用登录测试维度', 1, 0)", DIM);
    }

    @Test
    @DisplayName("loginConfig 按 variant 取套：主套拿主列，alt 拿备用列，互不串")
    void loginConfigRoutesByVariant() {
        insertRowWithAlt();
        // 主套：主列的值（主套 secret 为 NULL 也算「配置过但没密钥」——主套能用与否
        // 不在本测试范围，这里只钉 variant 取列取对了；主套密钥补上才走得通）
        jdbc.update("UPDATE uf_assess_dimension_integration SET sso_client_secret = 'plain' "
                + "WHERE dimension_id = ?", DIM);
        integrationService.invalidate();
        var main = integrationService.loginConfig(DIM, null);
        assertEquals("ticket", main.providerType());
        assertEquals("cid", main.clientId());
        assertEquals("http://p/auth", main.authorizeUrl());

        // 备用：备用列的值
        var alt = integrationService.loginConfig(DIM, "alt");
        assertEquals("weaver", alt.providerType());
        assertEquals("group-cid", alt.clientId());
        assertEquals("http://group/sso/oauth2.0/authorize", alt.authorizeUrl());

        // 乱填的套别按主套处理：备用只有一个合法值，不猜
        var weird = integrationService.loginConfig(DIM, "group");
        assertEquals("ticket", weird.providerType());
    }

    @Test
    @DisplayName("备用未配置（整组空）→ alt 报明确错误，主套不受影响")
    void altNotConfiguredRejected() {
        jdbc.update("DELETE FROM uf_assess_dimension_integration WHERE dimension_id = ?", DIM);
        jdbc.update("INSERT INTO uf_assess_dimension_integration "
                        + "(dimension_id, sso_provider_type, sso_client_id, sso_client_secret, "
                        + " sso_authorize_url, sso_token_url, sso_userinfo_field, sso_callback_param, "
                        + " sso_token_method, push_enabled, push_channel) "
                        + "VALUES (?, 'ticket', 'cid', NULL, 'http://p/auth', 'http://p/info', "
                        + "        'workcode', 'ticket', 'GET', 0, 'weaver')",
                DIM);
        seedDimension();
        integrationService.invalidate();

        // 主套没配密钥（NULL）也会报，但报的是主套缺密钥的话术
        try {
            integrationService.loginConfig(DIM, null);
        } catch (BusinessException e) {
            assertTrue(e.getMessage().contains("未配置完整"), "主套报主套的话术: " + e.getMessage());
        }
        // 备用报「没有配置备用登录」，指向配置页的备用组
        BusinessException e = assertThrows(BusinessException.class,
                () -> integrationService.loginConfig(DIM, "alt"));
        assertTrue(e.getMessage().contains("没有配置备用登录"), e.getMessage());
    }

    @Test
    @DisplayName("备用只有密钥、缺 client_id → alt 报「未配置完整」，不是「没有配置」")
    void altHalfConfiguredRejected() {
        insertRowWithAlt();
        jdbc.update("UPDATE uf_assess_dimension_integration SET alt_sso_client_id = NULL WHERE dimension_id = ?", DIM);
        integrationService.invalidate();

        BusinessException e = assertThrows(BusinessException.class,
                () -> integrationService.loginConfig(DIM, "alt"));
        assertTrue(e.getMessage().contains("未配置完整"), e.getMessage());
    }

    @Test
    @DisplayName("callbackParamOf 按 variant 取套：备用未配置返回 null（前端按 ticket/code 兜底）")
    void callbackParamRoutesByVariant() {
        insertRowWithAlt();
        assertEquals("ticket", integrationService.callbackParamOf(DIM, "alt"));

        jdbc.update("UPDATE uf_assess_dimension_integration "
                + "SET alt_sso_provider_type = NULL, alt_sso_callback_param = NULL WHERE dimension_id = ?", DIM);
        integrationService.invalidate();
        assertEquals(null, integrationService.callbackParamOf(DIM, "alt"));
    }
}
