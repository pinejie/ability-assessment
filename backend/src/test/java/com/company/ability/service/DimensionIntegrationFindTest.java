package com.company.ability.service;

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
}
