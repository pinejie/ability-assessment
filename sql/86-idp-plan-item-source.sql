-- 86: 能力项来源双通道（2026-12-25，Q-4）
-- 背景：业务部门提出能力项可能测评模型里没有——来源扩双通道（测评选择 + 手工填写）。
--   uf_idp_plan_item 增 item_source（1=测评选择 / 2=手工填写，显式来源标记，便于统计
--   手填项反哺模型更新）。手填项 item_id=0、当前等级「暂无」、目标等级用同岗位模型档位、
--   复盘人工评不联动测评（业务已知悉）。
-- 防重：废弃 UNIQUE(plan_id, item_id)（手填项 item_id 全 0 会互相撞约束），防重改应用层
--   按 item_name 去首尾空格比对（跨来源同拦）；手填名撞候选列表拦截引导回列表选择。
--   手填名重复拦截在提交时做（IdpFillService.submitPart1）。
-- 幂等可重跑。

BEGIN TRANSACTION;

IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID('dbo.uf_idp_plan_item') AND name = 'item_source')
    ALTER TABLE dbo.uf_idp_plan_item ADD item_source TINYINT NOT NULL CONSTRAINT DF_idp_plan_item_src DEFAULT 1;
GO
-- 存量数据全是测评带出的（手填通道本次才开），回填 1；DEFAULT 已兜住新增行
IF EXISTS (SELECT 1 FROM dbo.uf_idp_plan_item WHERE item_source = 0)
    UPDATE dbo.uf_idp_plan_item SET item_source = 1 WHERE item_source = 0;
GO
-- 废弃 (plan_id, item_id) 唯一索引：手填项 item_id 全 0，两条手填就撞约束存不进去
IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_idp_plan_item_item' AND object_id = OBJECT_ID('dbo.uf_idp_plan_item'))
    DROP INDEX UX_idp_plan_item_item ON dbo.uf_idp_plan_item;
GO

COMMIT;
