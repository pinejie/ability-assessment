package com.company.ability.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 泛微 OAuth2 单点登录配置（对应 oa.sso.*）
 */
@Data
@Component
@ConfigurationProperties(prefix = "oa.sso")
public class OaSsoProperties {

    /** 泛微访问地址，如 http://xcx.zhongda.cn:8080 */
    private String baseUrl;

    /** 应用标识 client_id */
    private String clientId;

    /** 应用密钥 client_secret，只从环境变量读取 */
    private String clientSecret;

    /** 注册到泛微的回调地址，必须与注册值完全一致 */
    private String redirectUri;

    /** state 有效期（秒） */
    private long stateTtlSeconds = 300;
}
