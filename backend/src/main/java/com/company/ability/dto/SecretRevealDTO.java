package com.company.ability.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 「查看已保存密钥」的入参。
 *
 * <p>只允许点名这个字段 —— 用白名单而不是让前端传任意列名，
 * 因为这里返回的是解密后的明文：一旦列名可控，就等于给了一个
 * 「读任意配置列」的接口，将来这张表再加别的敏感字段会被顺带读走。</p>
 *
 * <p><b>2026-11-27 起只剩 client_secret</b>：原来还有 {@code push_secret}，
 * 但那一列从来没有任何代码读过（推送走的是维度配置的渠道 + 部署里的连接信息）。
 * 读一个用不上的密钥只会让人以为它有效。列的删除在 sql/72。</p>
 */
@Data
public class SecretRevealDTO {

    /** 要查看的密钥字段：主套 sso_client_secret / 备用 alt_sso_client_secret */
    @NotBlank(message = "字段名不能为空")
    @Pattern(regexp = "sso_client_secret|alt_sso_client_secret",
            message = "字段名只能是 sso_client_secret 或 alt_sso_client_secret")
    private String field;
}
