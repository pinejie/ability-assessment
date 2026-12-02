-- ============================================================
-- 72 推送目标改为「部署名」，撤掉三个没人读的推送列
-- ------------------------------------------------------------
-- 背景（2026-11-27）：
--   1) 第二套泛微（新 OA，:7080）要接收测评的消息，它跑在另一台库里。
--      逐维度的推送配置必须能表达「推到哪一套」，而原来只有一个 push_channel，
--      表达不了「同一个 weaver 渠道，连不同的库」。
--   2) push_agent_id / push_secret 两列<b>从来没有被任何代码读过</b>。
--      页面上摆着这两个框，填了不生效 —— 这比没有这两个框更糟：
--      人以为自己配好了，出问题时不会往「这一项本来就不生效」上想。
--
-- 改什么：
--   + push_target  VARCHAR(64) NULL   目标名，对应部署配置 push.weaver.targets.<名字>
--   - push_agent_id / push_secret     删除（无消费端）
--
-- 为什么目标只存名字、不存连接信息：
--   数据库账号密码一旦能被人从页面上填，等于把泛微的库钥匙开放给任何一个能打开
--   配置页的人。而且"连哪台机器"是运维事实，不是业务配置。名字存库、连接存部署。
--
-- 为什么默认值不是空：
--   存量维度全部推老泛微，行为必须与升级前完全一致。默认 'oa-8080' 让它们
--   一行不改就落在原来的目标上；新维度在页面上选。
--
-- 幂等：列已存在/已不存在时跳过。
-- 回滚：
--   ALTER TABLE dbo.uf_assess_dimension_integration ADD push_agent_id VARCHAR(64) NULL;
--   ALTER TABLE dbo.uf_assess_dimension_integration ADD push_secret VARCHAR(512) NULL;
--   ALTER TABLE dbo.uf_assess_dimension_integration DROP CONSTRAINT DF_di_push_target;
--   ALTER TABLE dbo.uf_assess_dimension_integration DROP COLUMN push_target;
--   （删掉的两个列是历史值，回滚后为空，无法还原原值 —— 它们本来也没被读过）
-- ============================================================

USE ecology;
GO

IF NOT EXISTS (SELECT 1 FROM sys.columns
               WHERE object_id = OBJECT_ID('dbo.uf_assess_dimension_integration') AND name = 'push_target')
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration
        ADD push_target VARCHAR(64) NULL
            CONSTRAINT DF_di_push_target DEFAULT 'oa-8080';
    PRINT 'push_target 已添加（默认 oa-8080＝老泛微）';
END
ELSE
    PRINT 'push_target 已存在，跳过';
GO

-- 存量行若为 NULL（加列前就存在的行不会自动吃到默认值，取决于 SQL Server 版本行为），补成老泛微。
-- 这一句必须是幂等的 UPDATE 而不是依赖默认值：默认值只对<b>之后</b>插入的行生效。
UPDATE dbo.uf_assess_dimension_integration
   SET push_target = 'oa-8080'
 WHERE push_target IS NULL OR LTRIM(RTRIM(push_target)) = '';
PRINT '存量行的 push_target 已补为 oa-8080';
GO

-- 删两个没有消费端的列。DF 约束要先摘掉，否则 DROP COLUMN 会因为默认值约束失败。
IF EXISTS (SELECT 1 FROM sys.columns
           WHERE object_id = OBJECT_ID('dbo.uf_assess_dimension_integration') AND name = 'push_agent_id')
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration DROP COLUMN push_agent_id;
    PRINT 'push_agent_id 已删除（无任何代码读取）';
END
ELSE
    PRINT 'push_agent_id 不存在，跳过';
GO

IF EXISTS (SELECT 1 FROM sys.columns
           WHERE object_id = OBJECT_ID('dbo.uf_assess_dimension_integration') AND name = 'push_secret')
BEGIN
    DECLARE @df sysname;
    SELECT @df = dc.name
      FROM sys.default_constraints dc
      JOIN sys.columns c ON c.object_id = dc.parent_object_id AND c.column_id = dc.parent_column_id
     WHERE dc.parent_object_id = OBJECT_ID('dbo.uf_assess_dimension_integration')
       AND c.name = 'push_secret';
    IF @df IS NOT NULL
        EXEC('ALTER TABLE dbo.uf_assess_dimension_integration DROP CONSTRAINT ' + @df);
    ALTER TABLE dbo.uf_assess_dimension_integration DROP COLUMN push_secret;
    PRINT 'push_secret 已删除（无任何代码读取）';
END
ELSE
    PRINT 'push_secret 不存在，跳过';
GO

PRINT '72 完成：推送按目标名分流，配置页不再有假配置项';
