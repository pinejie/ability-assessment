-- 83: 计划软删除（回收站）
-- 背景：2026-12-16（用户定稿）——已结束计划支持逻辑删除进回收站，
--   回收站中的计划视为无效（不占「同人同期唯一」名额，可重新发起同周期计划），
--   可恢复（同人同期撞车时阻断）或物理删除。不限数量、不限时间。
-- 幂等可重跑。

BEGIN TRANSACTION;

-- ① 软删标记：0 正常 / 1 回收站
IF COL_LENGTH('dbo.uf_idp_plan', 'deleted') IS NULL
    ALTER TABLE dbo.uf_idp_plan ADD deleted TINYINT NOT NULL DEFAULT 0;
GO

-- ② 删除时间留痕
IF COL_LENGTH('dbo.uf_idp_plan', 'deleted_time') IS NULL
    ALTER TABLE dbo.uf_idp_plan ADD deleted_time DATETIME NULL;
GO

COMMIT;
