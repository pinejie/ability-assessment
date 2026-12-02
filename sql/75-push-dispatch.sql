-- ============================================================
-- 75 推送队列支持「后端自己发」的渠道（易捷宝钉钉工作通知）
-- ------------------------------------------------------------
-- 背景（2026-11-27）：
--   维度 8「货架投资」、9「货架科技」要收能力测评消息，但这两家的员工在泛微里
--   没有账号（502 条人事记录里 loginid 全是空），往泛微队列表写等于扔进黑洞。
--   易捷宝给了一个 HTTP 接口，按工号发钉钉工作通知 —— 这条链路必须由测评后端自己发。
--
--   而改造前后端<b>根本没有发送器</b>：泛微那条是写库、由 OA 里的 PushMsgJob 取走发。
--   所以这次补的是「队列里的非泛微行由谁取」这个缺口。
--
-- 改什么：
--   + target          VARCHAR(64)   投递目标名（push.<渠道>.targets.<名字>），NULL=用默认目标
--   + extra_json      NVARCHAR(4000) 渠道专有参数的快照（按钮文字这类，投递时要读）
--   + retry_count     INT NOT NULL DEFAULT 0
--   + next_retry_time DATETIME2     NULL=立刻可发；> 现在=退避中
--   + IX_pushmsg_dispatch (channel, status, next_retry_time)
--
-- 为什么 extra_json 要落库、不能只留在维度配置里：
--   维度配置是「现在怎么配」，队列是「这条消息当时该怎么发」。人改配置的时候，
--   昨天入队还没发出去的消息不该跟着改口味。泛微侧靠 msgType 在入队时就定死了，
--   这个渠道的按钮文字同理，必须随行走。
--
-- 为什么用 next_retry_time 而不是单独一张重试表：
--   队列行就是这条消息的全部状态。拆表后「这条到底发了没、试了几次」要 JOIN 才答得出，
--   而这正是出问题时第一个被问的问题。
--
-- 兼容：新列全部可空或带默认值，存量 65 行 channel='weaver' 不受影响
--       （PushMsgJob 的 SQL 显式列出列名，不吃这几列）。
-- 幂等：列/索引已存在时跳过。
-- 回滚：
--   DROP INDEX IX_pushmsg_dispatch ON dbo.uf_push_msg;
--   ALTER TABLE dbo.uf_push_msg DROP COLUMN next_retry_time, retry_count, extra_json, target;
--   UPDATE dbo.uf_assess_dimension_integration
--      SET push_enabled = 0, push_channel = 'weaver', push_target = 'oa-8080'
--    WHERE dimension_id IN (8, 9);
-- ============================================================

USE ecology;
GO

IF NOT EXISTS (SELECT 1 FROM sys.columns
               WHERE object_id = OBJECT_ID('dbo.uf_push_msg') AND name = 'target')
BEGIN
    ALTER TABLE dbo.uf_push_msg ADD target VARCHAR(64) NULL;
    PRINT 'uf_push_msg.target 已添加';
END
ELSE
    PRINT 'uf_push_msg.target 已存在，跳过';
GO

IF NOT EXISTS (SELECT 1 FROM sys.columns
               WHERE object_id = OBJECT_ID('dbo.uf_push_msg') AND name = 'extra_json')
BEGIN
    ALTER TABLE dbo.uf_push_msg ADD extra_json NVARCHAR(4000) NULL;
    PRINT 'uf_push_msg.extra_json 已添加';
END
ELSE
    PRINT 'uf_push_msg.extra_json 已存在，跳过';
GO

IF NOT EXISTS (SELECT 1 FROM sys.columns
               WHERE object_id = OBJECT_ID('dbo.uf_push_msg') AND name = 'retry_count')
BEGIN
    ALTER TABLE dbo.uf_push_msg
        ADD retry_count INT NOT NULL CONSTRAINT DF_pushmsg_retry_count DEFAULT 0;
    PRINT 'uf_push_msg.retry_count 已添加（默认 0）';
END
ELSE
    PRINT 'uf_push_msg.retry_count 已存在，跳过';
GO

IF NOT EXISTS (SELECT 1 FROM sys.columns
               WHERE object_id = OBJECT_ID('dbo.uf_push_msg') AND name = 'next_retry_time')
BEGIN
    ALTER TABLE dbo.uf_push_msg ADD next_retry_time DATETIME2 NULL;
    PRINT 'uf_push_msg.next_retry_time 已添加';
END
ELSE
    PRINT 'uf_push_msg.next_retry_time 已存在，跳过';
GO

-- 发送器每 30 秒捞一批「本渠道、待发、到点了」的行。三列顺序按过滤顺序排：
-- 先按 channel 收窄（多渠道路由），再 status，最后才是时间 —— 前两列等值，第三列范围扫描。
IF NOT EXISTS (SELECT 1 FROM sys.indexes
               WHERE name = 'IX_pushmsg_dispatch' AND object_id = OBJECT_ID('dbo.uf_push_msg'))
BEGIN
    CREATE INDEX IX_pushmsg_dispatch ON dbo.uf_push_msg (channel, status, next_retry_time);
    PRINT 'IX_pushmsg_dispatch 已创建';
END
ELSE
    PRINT 'IX_pushmsg_dispatch 已存在，跳过';
GO

PRINT '75 结构部分完成：队列表支持自投递渠道';
GO

-- ------------------------------------------------------------
-- 维度 8 / 9 改走易捷宝钉钉。
-- 只改推送三项，登录那几项（sql/74 的票据配置与回调路径）一个字不动。
-- 幂等：重复执行结果相同。
-- ------------------------------------------------------------
UPDATE dbo.uf_assess_dimension_integration
   SET push_enabled = 1,
       push_channel = 'yijiebao',
       push_target = 'yijiebao-ding',
       push_extra_json = NULL,
       update_time = SYSDATETIME()
 WHERE dimension_id IN (8, 9);
PRINT '75 完成：维度 8 / 9 推送改为 yijiebao（目标 yijiebao-ding）';
GO
