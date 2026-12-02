-- ============================================================
-- 76 维度 9（货架科技）从易捷宝 2.0 改接易捷宝 1.0
-- ------------------------------------------------------------
-- 背景：sql/74 把维度 8/9 都接成了易捷宝 2.0。对方 2026-11-27 的接口说明 §7.3/§7.4
--       明确这是两套独立系统：
--         易捷宝 2.0 → 维度 8，{BASE}=http://125.122.14.20:8089，client_id=zdyjb2
--         易捷宝 1.0 → 维度 9，{BASE}=http://125.124.239.11:8086，client_id=zdyjb
--       也就是说维度 9 之前一直拿着 2.0 的 client_id 去登录、拿着 2.0 的 key 去推送。
--
-- 为什么必须换 userinfo 地址（文档 §7.4 原话）：
--   票据保存在各自服务器的进程缓存里，1.0 签发的 ticket 只能回 1.0 的 {BASE} 兑换，
--   拿去 2.0 兑换必然返回 TICKET_EXPIRED。所以 client_id 一换，两个地址必须跟着换，
--   不能只改 client_id。
--
-- 为什么 push_target 也要换：
--   两套系统的钉钉 key 不同（文档 §7.4 第 7 项），混用等于拿错钥匙开锁 ——
--   对方直接拒绝，表现为「密钥校验失败」。目标名分开，谁配错一眼能看出来。
--
-- 为什么 client_secret 不在这里写：
--   表里存的是 AES-GCM 密文（enc:v1: 前缀），密文依赖运行时主密钥，SQL 算不出来；
--   明文写进脚本又违背「仓库零明文」。这一列由一次性脚本加密后单独写入（见 §回滚下方说明）。
--   在它写入之前，维度 9 仍是「未配置」状态（client_id 已是 1.0 的，但密钥还是 2.0 的，登不进去）。
--
-- 幂等：只按 dimension_id 定位，重复执行结果相同。
-- 回滚：
--   UPDATE dbo.uf_assess_dimension_integration
--      SET sso_client_id='zdyjb2',
--          sso_authorize_url='http://125.122.14.20:8089/ashx/SsoHandler.ashx?action=authorize',
--          sso_token_url='http://125.122.14.20:8089/ashx/SsoHandler.ashx?action=userinfo',
--          push_target='yijiebao-ding', update_time=SYSDATETIME()
--    WHERE dimension_id = 9;
--   （client_secret 需同步换回 2.0 的，否则兑换必然 INVALID_SECRET）
-- ============================================================

USE ecology;
GO

UPDATE dbo.uf_assess_dimension_integration
   SET sso_client_id      = 'zdyjb',
       sso_authorize_url  = 'http://125.124.239.11:8086/ashx/SsoHandler.ashx?action=authorize',
       sso_token_url      = 'http://125.124.239.11:8086/ashx/SsoHandler.ashx?action=userinfo',
       push_target        = 'yijiebao-ding-1',
       update_time        = SYSDATETIME()
 WHERE dimension_id = 9;
PRINT '76 完成：维度 9 改接易捷宝 1.0（client_id=zdyjb，client_secret 需另行加密写入）';
GO

-- 维度 8 保持易捷宝 2.0 不动 —— 这里只做一次确认，不改值。
IF (SELECT sso_client_id FROM dbo.uf_assess_dimension_integration WHERE dimension_id = 8) = 'zdyjb2'
    PRINT '维度 8 仍是易捷宝 2.0（zdyjb2），未改动';
ELSE
    PRINT '警告：维度 8 的 client_id 不是 zdyjb2，请人工核对';
GO
