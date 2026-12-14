-- 81: uf_idp_detail 增加采纳标记
-- 背景：2026-12-14 合并「不采用」语义改为行保留留痕（不进正式任务，但记录可见）。
-- adopted=1 正常终稿行（进批次任务）；adopted=0 不采用行（仅档案展示，不进任务）。
-- 存量行默认 1（历史计划全部按采用处理），幂等可重跑。

ALTER TABLE dbo.uf_idp_detail ADD adopted TINYINT NOT NULL CONSTRAINT DF_idp_detail_adopted DEFAULT 1;
GO
