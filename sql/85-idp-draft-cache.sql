-- 85: 发展计划填写能力项级暂存（2026-12-19）
-- 背景：填写页一个能力项 3 条数据、4 个字段，能力项多时页面很长；
--   加「保存本项」按能力项暂存未填完的内容（不校验必填、不锁页、不推进状态、不写 log）。
--   正式提交仍走 uf_idp_draft（原样不动）；提交成功时清掉本人的暂存行。
--   一行 = 计划 × 填写身份 × 能力项，重复保存覆盖该能力项（其他能力项不动）。
-- 幂等可重跑。

BEGIN TRANSACTION;

IF OBJECT_ID('dbo.uf_idp_draft_cache', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.uf_idp_draft_cache (
        id              BIGINT IDENTITY(1,1) NOT NULL,
        dimension_id    BIGINT        NOT NULL,
        plan_id         BIGINT        NOT NULL,
        author_role     TINYINT       NOT NULL,       -- 1 本人 / 2 上级
        item_id         BIGINT        NOT NULL,       -- 能力项（uf_idp_plan_item.item_id）
        detail_json     NVARCHAR(MAX) NOT NULL,       -- 该能力项下 3 条行数据（明细数组，同 uf_idp_draft 结构，允许空值）
        update_time     DATETIME2     NOT NULL CONSTRAINT DF_idp_draft_cache_ut DEFAULT SYSDATETIME(),
        CONSTRAINT PK_uf_idp_draft_cache PRIMARY KEY (id)
    );
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_idp_draft_cache' AND object_id = OBJECT_ID('dbo.uf_idp_draft_cache'))
    CREATE UNIQUE INDEX UX_idp_draft_cache ON dbo.uf_idp_draft_cache(plan_id, author_role, item_id);
GO

COMMIT;