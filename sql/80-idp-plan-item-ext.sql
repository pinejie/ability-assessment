-- 80: uf_idp_plan_item 增加能力项级扩展字段（2026-12-11）
-- 障碍/挑战、需要的支持/资源、衡量达成方式、回顾节点上移到第一部分·能力项级别填写，
-- 第二部分只拆学习内容。幂等可重跑。

IF NOT EXISTS (SELECT 1 FROM syscolumns WHERE id = OBJECT_ID('dbo.uf_idp_plan_item') AND name = 'barriers')
    ALTER TABLE dbo.uf_idp_plan_item ADD barriers NVARCHAR(500) NULL;
GO
IF NOT EXISTS (SELECT 1 FROM syscolumns WHERE id = OBJECT_ID('dbo.uf_idp_plan_item') AND name = 'support_needed')
    ALTER TABLE dbo.uf_idp_plan_item ADD support_needed NVARCHAR(500) NULL;
GO
IF NOT EXISTS (SELECT 1 FROM syscolumns WHERE id = OBJECT_ID('dbo.uf_idp_plan_item') AND name = 'achieve_way')
    ALTER TABLE dbo.uf_idp_plan_item ADD achieve_way NVARCHAR(500) NULL;
GO
IF NOT EXISTS (SELECT 1 FROM syscolumns WHERE id = OBJECT_ID('dbo.uf_idp_plan_item') AND name = 'review_node')
    ALTER TABLE dbo.uf_idp_plan_item ADD review_node NVARCHAR(200) NULL;
GO
