-- ============================================================
-- 78 维度集成：每个维度增加一套「备用登录」配置（集团泛微）
-- ------------------------------------------------------------
-- 背景：一张表此前只存一套单点登录配置。新材维度存的是「新材泛微」的
--   client_id / 密钥，于是从新材泛微门户点进来的票能兑换，从集团泛微
--   门户点进来的票（集团泛微签发）拿新材泛微的密钥兑换必然失败。
--   集团泛微上有全部人员的账号，需求是「人人都能从集团泛微进来」。
--
-- 做法：主配置（原 sso_* 列，一行不动）之外加一组备用列 alt_sso_*。
--   全部允许 NULL：整组为空 = 该维度不提供备用登录，行为与改造前一致。
--   备用配置由入口链接上的 s=alt 参数指定（门户菜单地址由运维加参数），
--   代码里同时用 state 记住本次登录走的是哪一套，回调时找回同一套密钥，
--   防止两套配置错配。
--
-- 为什么照抄主配置的列而不是抽第二张表：
--   备用配置与主配置一一对应（同一维度），读写、缓存、配置页都是同一行；
--   拆表等于把每次保存变成两次、每次读取变成两次联表，收益只有「列少一点」。
--
-- 为什么不灌种子数据：集团泛微的 client_id / 密钥由超管在配置页的
--   「备用登录」组里填写（走密钥三态加密入库），SQL 算不出密文。
--
-- 回调路径 alt_sso_redirect_path 语义与主列一致：空 = /sso/callback。
--   与主配置注册同一个回调地址完全合法（两边是不同的认证中心，各自比对各自的白名单）。
--
-- 幂等：逐列判断，已存在则跳过（中途失败重跑不会重复加列）。
-- 回滚：
--   ALTER TABLE dbo.uf_assess_dimension_integration DROP CONSTRAINT CK_di_alt_token_method;
--   ALTER TABLE dbo.uf_assess_dimension_integration DROP CONSTRAINT CK_di_alt_profile_method;
--   ALTER TABLE dbo.uf_assess_dimension_integration DROP COLUMN
--       alt_sso_provider_type, alt_sso_client_id, alt_sso_client_secret,
--       alt_sso_base_url, alt_sso_authorize_url, alt_sso_token_url, alt_sso_profile_url,
--       alt_sso_userinfo_field, alt_sso_callback_param, alt_sso_token_method,
--       alt_sso_profile_method, alt_sso_access_token_field, alt_sso_redirect_path;
-- ============================================================

USE ecology;
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_provider_type') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_provider_type VARCHAR(32) NULL;
    PRINT '已加列 alt_sso_provider_type';
END
ELSE
    PRINT 'alt_sso_provider_type 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_client_id') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_client_id VARCHAR(128) NULL;
    PRINT '已加列 alt_sso_client_id';
END
ELSE
    PRINT 'alt_sso_client_id 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_client_secret') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_client_secret VARCHAR(512) NULL;   -- enc:v1: + AES-GCM 密文
    PRINT '已加列 alt_sso_client_secret';
END
ELSE
    PRINT 'alt_sso_client_secret 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_base_url') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_base_url VARCHAR(500) NULL;
    PRINT '已加列 alt_sso_base_url';
END
ELSE
    PRINT 'alt_sso_base_url 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_authorize_url') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_authorize_url VARCHAR(500) NULL;
    PRINT '已加列 alt_sso_authorize_url';
END
ELSE
    PRINT 'alt_sso_authorize_url 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_token_url') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_token_url VARCHAR(500) NULL;
    PRINT '已加列 alt_sso_token_url';
END
ELSE
    PRINT 'alt_sso_token_url 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_profile_url') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_profile_url VARCHAR(500) NULL;
    PRINT '已加列 alt_sso_profile_url';
END
ELSE
    PRINT 'alt_sso_profile_url 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_userinfo_field') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_userinfo_field VARCHAR(64) NULL;
    PRINT '已加列 alt_sso_userinfo_field';
END
ELSE
    PRINT 'alt_sso_userinfo_field 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_callback_param') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_callback_param VARCHAR(32) NULL;
    PRINT '已加列 alt_sso_callback_param';
END
ELSE
    PRINT 'alt_sso_callback_param 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_token_method') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_token_method VARCHAR(8) NULL;
    PRINT '已加列 alt_sso_token_method';
END
ELSE
    PRINT 'alt_sso_token_method 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_profile_method') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_profile_method VARCHAR(8) NULL;
    PRINT '已加列 alt_sso_profile_method';
END
ELSE
    PRINT 'alt_sso_profile_method 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_access_token_field') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_access_token_field VARCHAR(64) NULL;
    PRINT '已加列 alt_sso_access_token_field';
END
ELSE
    PRINT 'alt_sso_access_token_field 已存在，跳过';
GO

IF COL_LENGTH('dbo.uf_assess_dimension_integration', 'alt_sso_redirect_path') IS NULL
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD alt_sso_redirect_path VARCHAR(200) NULL;   -- 空则用默认 /sso/callback
    PRINT '已加列 alt_sso_redirect_path';
END
ELSE
    PRINT 'alt_sso_redirect_path 已存在，跳过';
GO

-- 请求方式约束与主列同款（NULL 不受 CHECK 限制，「没配备用」仍合法）
IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = 'CK_di_alt_token_method')
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD CONSTRAINT CK_di_alt_token_method
        CHECK (alt_sso_token_method IS NULL OR alt_sso_token_method IN ('GET', 'POST'));
    PRINT 'CK_di_alt_token_method 已添加';
END
ELSE
    PRINT 'CK_di_alt_token_method 已存在，跳过';
GO

IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = 'CK_di_alt_profile_method')
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD CONSTRAINT CK_di_alt_profile_method
        CHECK (alt_sso_profile_method IS NULL OR alt_sso_profile_method IN ('GET', 'POST'));
    PRINT 'CK_di_alt_profile_method 已添加';
END
ELSE
    PRINT 'CK_di_alt_profile_method 已存在，跳过';
GO

PRINT '78 完成：维度集成备用登录列就绪（整组为空 = 不提供备用登录）';
GO
