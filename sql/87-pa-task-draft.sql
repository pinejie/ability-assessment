-- 87: 发起测评草稿（2026-12-26）
-- 背景：发起页要选年度/被测人/岗位 + 360 按能力项逐项选人，耗时且易误关页面；
--   加自动暂存（改动后前端防抖保存，不校验、不落任务），进页弹「恢复 / 丢弃」。
-- 口径：一人（维度 + 发起人）一份，重复保存覆盖；发起成功或点丢弃即删；
--   年度已关闭的草稿视为过期，恢复接口直接返回空（前端按无草稿处理）。
-- 幂等可重跑。

BEGIN TRANSACTION;

IF OBJECT_ID('dbo.uf_pa_task_draft', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.uf_pa_task_draft (
        id              BIGINT IDENTITY(1,1) NOT NULL,
        dimension_id    BIGINT        NOT NULL,
        creator_id      BIGINT        NOT NULL,       -- 发起人（HrmResource.id），草稿按人隔离
        year            INT           NOT NULL,       -- 草稿归属年度（年度关闭即过期）
        payload_json    NVARCHAR(MAX) NOT NULL,       -- 整份表单快照（年度/人员/岗位/360 逐项名单，含姓名）
        update_time     DATETIME2     NOT NULL CONSTRAINT DF_pa_task_draft_ut DEFAULT SYSDATETIME(),
        CONSTRAINT PK_uf_pa_task_draft PRIMARY KEY (id)
    );
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_pa_task_draft' AND object_id = OBJECT_ID('dbo.uf_pa_task_draft'))
    CREATE UNIQUE INDEX UX_pa_task_draft ON dbo.uf_pa_task_draft(dimension_id, creator_id);
GO

COMMIT;
