-- ============================================================
-- 74 维度集成：接入易捷宝 2.0（维度 8 货架投资 / 维度 9 货架科技）
-- ------------------------------------------------------------
-- 背景：这两个维度的单点登录改走易捷宝 2.0（票据模式），不再走泛微。
--       对方文档《易捷宝2.0 单点登录接口说明》v1.0，接口就两个：
--         authorize（浏览器 302 出票） + userinfo（服务端用票换工号）
--
-- 为什么 8 和 9 分开配、不共用一套：
--   对方的 redirect_uri 是逐字符比对的（文档 §3.3 第 2 步），实测也确认了
--   （/sso/callback/9 被拒、/sso/callback/8/ 带尾斜杠被拒、http 版被拒）。
--   一个 client_id 只能备案一个回调地址，所以两个维度必须各有各的回调路径，
--   由 sso_redirect_path 区分；这么做的代价是要对方分别备案两条。
--
-- 为什么回调路径这一列只能在 SQL 里写：
--   配置页的保存逻辑会「忽略页面传来的值、把库里现有的写回去」（见
--   DimensionIntegrationController.save 的注释）—— 它必须和对方备案值逐字符一致，
--   做成输入框等于给了一个「一改就全员登不进来」的开关。所以这里直接写库。
--
-- 为什么 client_secret 不写在这里：
--   表里存的是 AES-GCM 密文（前缀 enc:v1:），密文依赖运行时主密钥，SQL 算不出来；
--   把明文写进脚本又违背「仓库零明文」。这里留 NULL，由超管调
--   PUT /api/v1/assess-dimensions/{8,9}/integration 写入（走应用加密）。
--   在密钥写入之前，这两个维度仍然被视为「未配置」，不影响 3/4/5/7 任何人登录。
--
-- 为什么 push_enabled = 0：
--   对方文档明确「消息推送不在本文范围」。货架科技在岗 215 人里有 202 人没有泛微
--   登录名，往泛微队列里推大概率没人看得到 —— 发出去看着成功、实际等于没发。
--   等业务方明确这两个维度的人在哪套系统收消息，再单独配渠道。
--
-- 幂等：按 dimension_id 逐行判断，已存在则只补「仍是默认/空」的列，不覆盖人工改过的值。
-- 回滚：
--   DELETE FROM dbo.uf_assess_dimension_integration WHERE dimension_id IN (8, 9);
-- ============================================================

USE ecology;
GO

-- 注意：变量必须在<b>每个 GO 批次内</b>各自声明。GO 是批次分隔符，不是注释 ——
-- 上一批里 DECLARE 的变量下一批就看不见了，跨批引用会报「必须声明标量变量」。
-- 这一点在手工执行时不容易发现（SSMS 里逐段执行看着都对），所以这里逐段重复一遍。

-- ---------- 维度 8：货架投资 ----------
DECLARE @authorize VARCHAR(500) = 'http://125.122.14.20:8089/ashx/SsoHandler.ashx?action=authorize';
DECLARE @userinfo  VARCHAR(500) = 'http://125.122.14.20:8089/ashx/SsoHandler.ashx?action=userinfo';
IF NOT EXISTS (SELECT 1 FROM dbo.uf_assess_dimension_integration WHERE dimension_id = 8)
BEGIN
    INSERT INTO dbo.uf_assess_dimension_integration
        (dimension_id, sso_enabled, sso_provider_type, sso_client_id, sso_client_secret,
         sso_base_url, sso_authorize_url, sso_token_url, sso_profile_url,
         sso_userinfo_field, sso_callback_param, sso_token_method, sso_profile_method,
         sso_access_token_field, sso_redirect_path,
         push_enabled, push_channel, push_target, push_extra_json, update_time)
    VALUES
        (8, 1, 'ticket',
         'zdyjb2',                 -- 易捷宝下发的应用标识
         NULL,                     -- 待超管通过接口写入（加密后入库）
         NULL,                     -- 票据模式没有「认证中心根地址」这个概念
         @authorize,
         @userinfo,
         NULL,                     -- 票据模式没有第三个接口
         'workcode',               -- 对方返回裸 JSON {"workcode":"...","name":"..."}
         'ticket',                 -- 回调 URL 里票据的参数名
         'GET',                    -- 文档 §4.1 规定 GET
         NULL,                     -- 没有 access_token 那一步
         NULL,
         '/sso/callback/8',        -- 必须与对方备案值逐字符一致
         0,                        -- 推送本期不做
         'weaver',                 -- 列非空约束，填当前唯一实现
         'oa-8080',
         NULL, SYSDATETIME());
    PRINT '维度 8 已插入易捷宝配置（密钥待写入）';
END
ELSE
    PRINT '维度 8 已有集成配置，跳过插入（不覆盖现有值）';
GO

-- ---------- 维度 9：货架科技 ----------
DECLARE @authorize9 VARCHAR(500) = 'http://125.122.14.20:8089/ashx/SsoHandler.ashx?action=authorize';
DECLARE @userinfo9  VARCHAR(500) = 'http://125.122.14.20:8089/ashx/SsoHandler.ashx?action=userinfo';
IF NOT EXISTS (SELECT 1 FROM dbo.uf_assess_dimension_integration WHERE dimension_id = 9)
BEGIN
    INSERT INTO dbo.uf_assess_dimension_integration
        (dimension_id, sso_enabled, sso_provider_type, sso_client_id, sso_client_secret,
         sso_base_url, sso_authorize_url, sso_token_url, sso_profile_url,
         sso_userinfo_field, sso_callback_param, sso_token_method, sso_profile_method,
         sso_access_token_field, sso_redirect_path,
         push_enabled, push_channel, push_target, push_extra_json, update_time)
    VALUES
        (9, 1, 'ticket',
         'zdyjb2',
         NULL,
         NULL,
         @authorize9,
         @userinfo9,
         NULL,
         'workcode',
         'ticket',
         'GET',
         NULL,
         NULL,
         '/sso/callback/9',        -- 注意：对方当前只备案了 /8，这条需要对方补备案
         0,
         'weaver',
         'oa-8080',
         NULL, SYSDATETIME());
    PRINT '维度 9 已插入易捷宝配置（密钥待写入；回调路径需对方补备案）';
END
ELSE
    PRINT '维度 9 已有集成配置，跳过插入（不覆盖现有值）';
GO

-- ---------- 核对 ----------
SELECT dimension_id, sso_provider_type, sso_client_id,
       CASE WHEN sso_client_secret IS NULL THEN '(未写入)' ELSE '(已写入)' END AS secret_state,
       sso_authorize_url, sso_token_url, sso_redirect_path,
       sso_callback_param, sso_token_method, sso_userinfo_field,
       push_enabled, push_channel
FROM dbo.uf_assess_dimension_integration
WHERE dimension_id IN (8, 9)
ORDER BY dimension_id;
GO
