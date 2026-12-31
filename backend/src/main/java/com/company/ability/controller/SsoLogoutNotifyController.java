package com.company.ability.controller;

import com.company.ability.security.SsoLogoutRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 统一注销广播接收端（泛微《E9 统一认证中心退出机制》§三）。
 *
 * <p>认证中心注销会话时向业务系统<b>认证时的回调地址</b>广播 POST，参数
 * {@code logoutRequest} 是一段 SAML XML，{@code SessionIndex} 即当初认证用的
 * ticket。本端点解析出 ticket 交给 {@link SsoLogoutRegistry} 拉黑对应 JWT ——
 * 该用户开着不动的页面下一个请求即 401，前端走静默重登。</p>
 *
 * <p><b>只解析两个字段</b>：SessionIndex（ticket，唯一有效输入）和 NameID（用户名，
 * 只用于日志对照）。其余全部按不可信输入对待：正则抽取、HTML 转义后才进日志，
 * 不参与任何逻辑。</p>
 *
 * <p><b>为什么总是 200</b>：认证中心对响应码不敏感（fire-and-forget 广播），
 * 报文无效/票据不认账都照样回 200，避免它重试风暴；处理结果全在日志里。</p>
 */
@Slf4j
@Tag(name = "认证", description = "单点登录（按维度配置选协议）")
@RestController
@RequiredArgsConstructor
public class SsoLogoutNotifyController {

    /** 文档报文里 SessionIndex 的形态；tolerate 命名空间前缀写法差异 */
    private static final Pattern SESSION_INDEX = Pattern.compile(
            "<\\s*(?:[\\w.-]+:)?SessionIndex(?:\\s[^>]*)?>\\s*([^<]+?)\\s*<");

    /** NameID 仅用于日志对照（确认广播对应哪个用户） */
    private static final Pattern NAME_ID = Pattern.compile(
            "<\\s*(?:[\\w.-]+:)?NameID(?:\\s[^>]*)?>\\s*([^<]+?)\\s*<");

    private final SsoLogoutRegistry registry;

    /**
     * 接收统一注销广播。
     *
     * <p>路径刻意挂在 /api/v1/auth/sso/** 下：SecurityConfig 对这段 permitAll，
     * 且静态服务器对 /api/** 整段转发后端 —— 认证中心从 ca.zhongda.cn 打进来的
     * POST 一路可达，前端、鉴权都不挡路。</p>
     *
     * <p>参数只认表单字段 logoutRequest（文档口径），body 里直接是 XML 的写法
     * 兜底兼容。</p>
     */
    @Operation(summary = "统一注销广播接收（泛微认证中心调用）", hidden = true)
    @PostMapping(value = "/api/v1/auth/sso/logout-notify",
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE,
                    MediaType.APPLICATION_XML_VALUE, MediaType.TEXT_XML_VALUE,
                    MediaType.ALL_VALUE})
    public void onLogoutNotify(
            @org.springframework.web.bind.annotation.RequestParam(value = "logoutRequest",
                    required = false)
            String logoutRequest,
            @org.springframework.web.bind.annotation.RequestBody(required = false)
            String rawBody) {
        String xml = logoutRequest != null && !logoutRequest.isBlank()
                ? logoutRequest : rawBody;
        if (xml == null || xml.isBlank()) {
            log.warn("统一注销广播缺报文（logoutRequest 为空）");
            return;
        }
        String ticket = group(SESSION_INDEX, xml);
        String username = group(NAME_ID, xml);
        if (username != null) {
            log.info("收到统一注销广播: user={} ticket={}", username, ticket);
        } else {
            log.warn("收到统一注销广播但报文不可解析: {}",
                    HtmlUtils.htmlEscape(xml.substring(0, Math.min(xml.length(), 300))));
        }
        if (ticket == null) {
            return;
        }
        boolean hit = registry.revokeByTicket(ticket);
        if (!hit) {
            log.info("注销广播对应 ticket={} 本系统无绑定（其它系统登录或重启丢失），跳过",
                    abbreviate(ticket));
        }
    }

    /** 黑名单/绑定条目随 JWT 自然过期淘汰；与其它 @Scheduled 任务同机制 */
    @Scheduled(initialDelay = 600_000L, fixedDelay = 600_000L)
    public void purge() {
        registry.purge();
    }

    private static String group(Pattern pattern, String xml) {
        Matcher m = pattern.matcher(xml);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String abbreviate(String ticket) {
        return ticket.length() <= 12 ? ticket : ticket.substring(0, 12) + "…";
    }
}
