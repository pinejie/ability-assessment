-- sql/88: 年度自动催办开关（2026-12-29）
--
-- 需求：HR 不想逐任务手动点催办。年度加 auto_remind 开关，打开后由每日定时任务
-- 自动给该年度下所有「未提交的评价人」发催办提醒（含已完成任务里未交的自评）。
--
-- 口径：
--   * 挂在年度上不挂在任务上 —— 自动催办是「这一年的测评都自动催」的业务意愿，
--     按任务逐个开等于把工作量从点催办按钮换成点开关按钮，等于没做。
--   * 默认 0（关）：存量年度行为不变，HR 想用再去开。
--   * 关闭年度（status=1）后即使 auto_remind=1 也不再催 —— 年度关闭 = 数据定稿，
--     与评价页「年度已关闭不能再提交」同一道闸（口径见 PaFillServiceImpl）。

ALTER TABLE dbo.uf_assess_period ADD auto_remind INT NOT NULL CONSTRAINT DF_assess_period_auto_remind DEFAULT (0);
GO
