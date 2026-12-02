-- ============================================================
-- 77 把中达集团的泛微集成配置同步到共用集团泛微的维度
-- ------------------------------------------------------------
-- 背景：国际贸易(4)、美克斯(6)、中达建设(10) 用的就是集团那套泛微，
--       集成配置应与中达集团(3) 逐字一致。原先 4 有一份旧配置（密钥还是旧的），
--       6 和 10 连配置行都没有 —— 这两个维度的人从门户进来会落到默认维度，
--       或者直接登录失败。
--
-- 为什么整列复制、也包括 sso_client_secret：
--   四套维度用的是同一个泛微应用（同一个 client_id），密钥自然是同一个。
--   表里存的是 AES-GCM 密文（enc:v1: 前缀），密文依赖运行时主密钥，
--   SQL 脚本既解不开也不该解 —— 原样把这列搬过去是唯一不需要碰主密钥的做法，
--   全程不产生明文，也就不可能把明文写进库。
--
-- 为什么 sso_redirect_path 跟着同步成 NULL：
--   回调地址是 /sso/callback（泛微那边注册的就是这一个）。登录发起时维度号
--   由服务端写进 state，回调时按 state 还原维度，所以各维度共用一个回调路径是对的。
--   给每个维度配 /sso/callback/4 之类，反而要求对方多注册一套地址。
--
-- 同时清掉中达科技(5) 的集成配置：该维度已删除（deleted=1，业务上不要了），
-- 行留在表里只会让人以为还有一个可登录的维度。
--   loadAll() 带了 d.deleted = 0 的过滤，所以它本来就进不了缓存；
--   这里删掉是为了让表本身与业务现状一致。
--
-- 幂等：可重复执行。同步用「源行覆盖目标行」的方式，跑几次结果都一样。
-- 回滚：
--   DELETE FROM dbo.uf_assess_dimension_integration WHERE dimension_id IN (4, 6, 10);
--   （4 原有的旧配置不再可恢复；如需保留请先备份该行）
-- ============================================================

USE ecology;
GO

DECLARE @src bigint = 3;  -- 中达集团，基准

IF NOT EXISTS (SELECT 1 FROM dbo.uf_assess_dimension_integration WHERE dimension_id = @src)
BEGIN
    RAISERROR('维度 3（中达集团）没有集成配置，无法作为同步基准', 16, 1);
    RETURN;
END

-- 目标维度必须真实存在且未删除：给一个不存在的维度写配置只会变成孤儿行
IF EXISTS (
    SELECT 1
    FROM (VALUES (4), (6), (10)) AS t(id)
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.uf_assess_dimension d WHERE d.id = t.id AND d.deleted = 0
    )
)
BEGIN
    RAISERROR('目标维度 4/6/10 中有不存在的维度，请先核对 uf_assess_dimension', 16, 1);
    RETURN;
END

MERGE dbo.uf_assess_dimension_integration AS tgt
USING (
    -- dimension_id 取目标维度号，其余 18 列全部取自源行；
    -- s.* 会把 3 也带过来，必须显式覆盖，否则三条源行都命中同一行，MERGE 报 8672
    SELECT
        t.id                   AS dimension_id,
        s.sso_enabled,
        s.sso_provider_type,
        s.sso_client_id,
        s.sso_client_secret,
        s.sso_base_url,
        s.sso_authorize_url,
        s.sso_token_url,
        s.sso_profile_url,
        s.sso_userinfo_field,
        s.sso_callback_param,
        s.sso_token_method,
        s.sso_profile_method,
        s.sso_access_token_field,
        s.sso_redirect_path,
        s.push_enabled,
        s.push_channel,
        s.push_target,
        s.push_extra_json
    FROM dbo.uf_assess_dimension_integration s
    CROSS JOIN (VALUES (4), (6), (10)) AS t(id)
    WHERE s.dimension_id = @src
) AS src
    ON tgt.dimension_id = src.dimension_id
WHEN MATCHED THEN UPDATE SET
    sso_enabled            = src.sso_enabled,
    sso_provider_type      = src.sso_provider_type,
    sso_client_id          = src.sso_client_id,
    sso_client_secret      = src.sso_client_secret,
    sso_base_url           = src.sso_base_url,
    sso_authorize_url      = src.sso_authorize_url,
    sso_token_url          = src.sso_token_url,
    sso_profile_url        = src.sso_profile_url,
    sso_userinfo_field     = src.sso_userinfo_field,
    sso_callback_param     = src.sso_callback_param,
    sso_token_method       = src.sso_token_method,
    sso_profile_method     = src.sso_profile_method,
    sso_access_token_field = src.sso_access_token_field,
    sso_redirect_path      = src.sso_redirect_path,
    push_enabled           = src.push_enabled,
    push_channel           = src.push_channel,
    push_target            = src.push_target,
    push_extra_json        = src.push_extra_json,
    update_time            = SYSDATETIME()
WHEN NOT MATCHED THEN INSERT (
    dimension_id, sso_enabled, sso_provider_type, sso_client_id, sso_client_secret,
    sso_base_url, sso_authorize_url, sso_token_url, sso_profile_url,
    sso_userinfo_field, sso_callback_param, sso_token_method, sso_profile_method,
    sso_access_token_field, sso_redirect_path,
    push_enabled, push_channel, push_target, push_extra_json, update_time
) VALUES (
    src.dimension_id, src.sso_enabled, src.sso_provider_type, src.sso_client_id, src.sso_client_secret,
    src.sso_base_url, src.sso_authorize_url, src.sso_token_url, src.sso_profile_url,
    src.sso_userinfo_field, src.sso_callback_param, src.sso_token_method, src.sso_profile_method,
    src.sso_access_token_field, src.sso_redirect_path,
    src.push_enabled, src.push_channel, src.push_target, src.push_extra_json, SYSDATETIME()
);

PRINT '已同步维度 4/6/10 的集成配置到与维度 3 一致';

-- 中达科技：维度已删除，集成配置一并清掉
DELETE FROM dbo.uf_assess_dimension_integration WHERE dimension_id = 5;
PRINT '已清除已删除维度 5（中达科技）的集成配置';
GO

PRINT '77 完成：四维度共用集团泛微，中达科技配置已清除';
GO
