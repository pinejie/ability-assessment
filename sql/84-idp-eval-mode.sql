-- 84: 责任人评价方式（两模式）+ 触发批次 + 待办忽略
-- 背景：2026-12-17（用户定稿）——评价触发时机由发起计划时选定：
--   模式 1「每次复盘」：区间复盘按时提交（逾期补填不触发）时开放一轮评价；
--   模式 2「复盘结束后评价」：全部区间复盘完成（自然结束）或 HR 手动强制结束时开放一轮。
--   评价与封存解耦：计划结束后评价仍可提交，提交后不可改。
--   待办按「一次触发」一条（计划×触发批次）；责任人可忽略（按人按批次）。
-- 幂等可重跑。存量计划由用户自行清空重测，不做兼容回填。

BEGIN TRANSACTION;

-- ① 计划上的评价方式：1 每次复盘 / 2 复盘结束后评价（默认 1）
IF COL_LENGTH('dbo.uf_idp_plan', 'eval_mode') IS NULL
    ALTER TABLE dbo.uf_idp_plan ADD eval_mode TINYINT NOT NULL DEFAULT 1;
GO

-- ② 评价触发批次：评价待办/入口的唯一键。
--    mode 1 一行=一个区间（复盘提交触发）；mode 2 一行=计划结束（period_id 记末区间）。
--    不存"责任人名单"——可评人按 uf_idp_task.owner_ids 现算。
IF OBJECT_ID('dbo.uf_idp_eval_trigger') IS NULL
BEGIN
    CREATE TABLE dbo.uf_idp_eval_trigger (
        id BIGINT IDENTITY PRIMARY KEY,
        dimension_id BIGINT NOT NULL,
        plan_id BIGINT NOT NULL,
        mode TINYINT NOT NULL,
        period_id BIGINT NOT NULL,
        trigger_time DATETIME NOT NULL DEFAULT SYSDATETIME(),
        CONSTRAINT UX_idp_eval_trigger UNIQUE (plan_id, period_id, mode)
    );
END
GO

-- ③ 待办忽略：责任人不想评某条触发批次，点了忽略就不再出现在待办。
--    新触发批次照常出新待办；忽略不删触发批次，「我负责的」页仍可主动去评。
IF OBJECT_ID('dbo.uf_idp_eval_ignore') IS NULL
BEGIN
    CREATE TABLE dbo.uf_idp_eval_ignore (
        id BIGINT IDENTITY PRIMARY KEY,
        dimension_id BIGINT NOT NULL,
        plan_id BIGINT NOT NULL,
        trigger_id BIGINT NOT NULL,
        user_id BIGINT NOT NULL,
        ignore_time DATETIME NOT NULL DEFAULT SYSDATETIME(),
        CONSTRAINT UX_idp_eval_ignore UNIQUE (trigger_id, user_id)
    );
END
GO

COMMIT;
