package com.company.ability.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 统一注销登记簿：泛微票据（ticket）↔ 本系统 JWT 的绑定 + 已注销 JWT 黑名单。
 *
 * <p><b>解决什么</b>：本系统登录态是自签 JWT，泛微认证中心注销会话时并不知道这些
 * JWT 的存在。泛微《E9 统一认证中心退出机制》约定：认证中心注销时会向业务系统
 * 认证时的回调地址广播 POST（logoutRequest 报文，SessionIndex = 当初认证用的
 * ticket）。因此登录成功时把 ticket 和签发的 JWT 绑定记下，广播到达时按 ticket
 * 反查 JWT 拉黑 —— 被拉黑的 JWT 在 {@link JwtAuthFilter} 处直接判无效，
 * 前端收到 401 走既有的静默重登链路。开着不动的页面从此即时失效，
 * 不再受 JWT 30 分钟自然过期的约束。</p>
 *
 * <p><b>内存实现的边界</b>：条目随 JWT 自然过期淘汰，量级 = 在线人数，几百条封顶；
 * 重启丢绑定，代价只是「重启前签发的 JWT 少了即时注销能力」，仍有自然过期兜底，
 * 可接受。多实例部署时黑名单需共享存储 —— 当前单实例，不预作抽象。</p>
 *
 * <p><b>绑定为什么可覆盖</b>：同一 ticket 正常只兑一次；若同一 ticket 出现二次兑换
 * （不应发生），以最后一次为准 —— 与「最后登录的会话存活」直觉一致。</p>
 */
@Slf4j
@Component
public class SsoLogoutRegistry {

    /** ticket -> 该 ticket 兑换出的 JWT 及其自然过期时刻（登录时写，注销/过期时删） */
    private final Map<String, Binding> bindings = new ConcurrentHashMap<>();

    /** JWT -> 拉黑时刻（注销时从绑定移入）。JwtAuthFilter 每请求查这里 */
    private final Map<String, Long> revokedTokens = new ConcurrentHashMap<>();

    private record Binding(String token, long expiresAtMs) {}

    /** 登录成功时绑定：这个 ticket 兑换出了哪个 JWT，JWT 何时自然过期 */
    public void bind(String ticket, String token, long expiresAtMs) {
        if (ticket == null || ticket.isBlank() || token == null) {
            return;
        }
        bindings.put(ticket, new Binding(token, expiresAtMs));
    }

    /**
     * 收到注销广播：按 ticket 找到绑定，把对应 JWT 移入黑名单。
     *
     * @return 是否拉黑到 JWT。false = 本系统没用这个 ticket 登录过（广播来自其它
     *         接入系统，或重启丢了绑定），记 debug 即可
     */
    public boolean revokeByTicket(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return false;
        }
        Binding binding = bindings.remove(ticket);
        if (binding == null) {
            return false;
        }
        revokedTokens.put(binding.token(), System.currentTimeMillis());
        log.info("统一注销生效: ticket={} 签发的 JWT 已拉黑", abbreviate(ticket));
        return true;
    }

    /** JWT 是否已被注销拉黑（JwtAuthFilter 每请求调用，ConcurrentHashMap O(1)） */
    public boolean isRevoked(String token) {
        return !revokedTokens.isEmpty() && revokedTokens.containsKey(token);
    }

    /** 定期清理：JWT 自然过期、广播早已发过的条目删掉，防两个 map 无界增长 */
    public synchronized void purge() {
        long now = System.currentTimeMillis();
        bindings.values().removeIf(b -> b.expiresAtMs() < now);
        // 黑名单比 JWT 多留 2 小时：跨过一次签发周期，迟到广播也能命中
        revokedTokens.values().removeIf(t -> t < now - 2 * 3600_000L);
    }

    private static String abbreviate(String ticket) {
        return ticket.length() <= 12 ? ticket : ticket.substring(0, 12) + "…";
    }
}
