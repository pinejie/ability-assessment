package com.company.ability.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 登录鉴权总开关（对应 assess.auth.*）
 * 默认关闭，关闭时所有接口保持放行，行为与改造前一致。
 */
@Data
@Component
@ConfigurationProperties(prefix = "assess.auth")
public class AuthProperties {

    /** 是否开启全局登录拦截 */
    private boolean enabled = false;

    /** 登录态 Cookie 名 */
    private String cookieName = "ASSESS_TOKEN";

    /** 允许携带凭证跨域访问的前端来源；默认开发地址，上线时按实际域名调整 */
    private List<String> allowedOrigins = List.of(
            "http://localhost:3000",
            "http://172.18.28.206:3000");
}
