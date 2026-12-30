-- sql/89: 能力项评价主体来源标记（2026-12-29）
--
-- 需求：评价主体的分类体系不变（仍只有 rater_leader / rater_360 两个开关），
-- 但原文里写「分管领导」「下属/下级」的项，360 测评人有确定的人可查：
--   * 分管领导 → 「中达集团部门矩阵」(Matrixtable_4.bmfgld) 按被测人部门取
--   * 下属     → HrmResource.managerid = 被测人 的直接下属
-- 发起测评时要按标记把人自动带出来预填，所以标记必须落库。
--
-- 口径：
--   * 纯标记列：只用于发起页带人 + 页面徽标，不参与算分、不改变分类 ——
--     标记错的极端后果只是「发起页多预填/少预填几个人」，HR 可改。
--   * 0=无特殊来源 1=分管领导 2=下属 3=两者；按 rater_text 原文判定（判定代码在装配器）。
--   * 默认 0：存量数据行为不变；下次重新导入/覆盖时按新口径回填。
--   * 手工建的能力项（岗位能力模型页新增）该列保持 0，除非将来在页面加输入入口。

ALTER TABLE dbo.uf_pa_item ADD rater_source INT NOT NULL CONSTRAINT DF_pa_item_rater_source DEFAULT (0);
GO

-- 快照行同步带一列：发起时的模型快照要原样带上标记，撤回重发/跨年对比才有据可查
ALTER TABLE dbo.uf_pa_sheet_item ADD rater_source INT NOT NULL CONSTRAINT DF_pa_sheet_item_rater_source DEFAULT (0);
GO
