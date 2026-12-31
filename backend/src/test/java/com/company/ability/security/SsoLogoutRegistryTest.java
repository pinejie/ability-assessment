package com.company.ability.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 统一注销登记簿单测：绑定/拉黑/查询/清理的生命周期。
 */
class SsoLogoutRegistryTest {

    @Test
    void bindThenRevoke_invalidatesToken() {
        SsoLogoutRegistry registry = new SsoLogoutRegistry();
        registry.bind("ST-1", "jwt-a", System.currentTimeMillis() + 60_000);

        assertThat(registry.isRevoked("jwt-a")).isFalse();

        assertThat(registry.revokeByTicket("ST-1")).isTrue();
        assertThat(registry.isRevoked("jwt-a")).isTrue();
    }

    @Test
    void revokeUnknownTicket_misses() {
        SsoLogoutRegistry registry = new SsoLogoutRegistry();
        assertThat(registry.revokeByTicket("ST-unknown")).isFalse();
    }

    @Test
    void blankOrNullOrNullTicket_neverMatch() {
        SsoLogoutRegistry registry = new SsoLogoutRegistry();
        assertThat(registry.revokeByTicket(null)).isFalse();
        assertThat(registry.revokeByTicket("  ")).isFalse();
        registry.bind(null, "jwt-x", Long.MAX_VALUE);
        registry.bind("  ", "jwt-x", Long.MAX_VALUE);
        registry.bind("ST-2", null, Long.MAX_VALUE);
        assertThat(registry.revokeByTicket("ST-2")).isFalse();
    }

    @Test
    void rebindSameTicket_newTokenAlive_oldStillBlacklisted() {
        SsoLogoutRegistry registry = new SsoLogoutRegistry();
        registry.bind("ST-3", "jwt-old", System.currentTimeMillis() + 60_000);
        registry.revokeByTicket("ST-3");
        // 同一 ticket 在注销后又兑换（不应发生，但要兜住）：新 token 正常可用
        registry.bind("ST-3", "jwt-new", System.currentTimeMillis() + 60_000);
        assertThat(registry.isRevoked("jwt-new")).isFalse();
        assertThat(registry.isRevoked("jwt-old")).isTrue();
    }

    @Test
    void purge_dropsExpiredBindingsAndStaleRevocations() throws Exception {
        SsoLogoutRegistry registry = new SsoLogoutRegistry();
        long past = System.currentTimeMillis() - 1000;
        registry.bind("ST-expired", "jwt-exp", past);
        registry.purge();
        // 绑定已清，广播再来找不到 —— 符合「JWT 已自然过期，无需拉黑」
        assertThat(registry.revokeByTicket("ST-expired")).isFalse();
    }

    @Test
    void differentTokens_dontCrossMatch() {
        SsoLogoutRegistry registry = new SsoLogoutRegistry();
        registry.bind("ST-4", "jwt-a", System.currentTimeMillis() + 60_000);
        registry.revokeByTicket("ST-4");
        assertThat(registry.isRevoked("jwt-b")).isFalse();
        assertThat(registry.isRevoked("jwt-a")).isTrue();
    }
}
