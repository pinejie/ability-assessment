-- 82: 复盘区间改「两状态 + 逾期标记」模型
-- 背景：2026-12-15 复盘模型重做（用户定稿）：
--   ① 区间状态归并为两态：0=未复盘、1=已复盘。原「进行中/已逾期」删除，
--      逾期改为独立 overdue 列 + 读取时实时计算兜底。
--   ② overdue：NULL=从未提交过（读侧拿今天 vs review_deadline 实时算）；
--      0/1=提交复盘那一刻判定的逾期结果（逾期已提交 / 按时提交），落库固化。
--   ③ current_period_id（当前区间指针）停用清空——当前节点改为「日期+状态」实时算。
--   ④ 任务结转删除：同一条任务跨区间不再复制副本；
--      存量结转产生的重复副本按组保留（未完成取最新、已完成取最旧且被复盘引用的不删）。
-- 幂等可重跑。

BEGIN TRANSACTION;

-- ① 新增 overdue 列（可空：NULL=未提交过，读侧实时算）
IF COL_LENGTH('dbo.uf_idp_review_period', 'overdue') IS NULL
    ALTER TABLE dbo.uf_idp_review_period ADD overdue TINYINT NULL;
GO

-- ② 状态归并：已提交(2) → 1；未开始(0)/进行中(1)/已逾期(3) → 0
-- 修复（2026-12-15）：原第二行漏了旧「进行中(1)」，导致 3 条进行中区间迁移后
-- 误标为已复盘（如王国栋 2月、唐浩天 1月）。现按「从未提交过本人复盘」判定复位：
-- 旧状态 1 中真正提交过的仍应保持 1，其余复位为 0。
UPDATE dbo.uf_idp_review_period SET status = 1 WHERE status = 2;
UPDATE rp SET rp.status = 0
FROM dbo.uf_idp_review_period rp
WHERE rp.status IN (0, 3)
   OR (rp.status = 1
       AND NOT EXISTS (SELECT 1 FROM dbo.uf_idp_review r
                       WHERE r.period_id = rp.id AND r.reviewer_role = 1));
GO

-- ③ 存量已复盘区间回填 overdue：本人复盘（reviewer_role=1）提交时间 > 截止 → 1，否则 0
UPDATE rp SET rp.overdue = CASE WHEN r.submit_time > CAST(rp.review_deadline AS datetime2) THEN 1 ELSE 0 END
FROM dbo.uf_idp_review_period rp
JOIN dbo.uf_idp_review r ON r.period_id = rp.id AND r.reviewer_role = 1
WHERE rp.status = 1 AND rp.overdue IS NULL;
GO

-- ④ 指针清空（列保留，代码不再读写）
UPDATE dbo.uf_idp_plan SET current_period_id = NULL WHERE current_period_id IS NOT NULL;
GO

-- ⑤ 去结转副本：同 (plan_id, detail_id, 完成态) 的多行副本只保留一份
--    （未完成组保留最新 1 行；已完成组保留最早 1 行，历史复盘明细引用安全）；
--    被复盘明细（uf_idp_review_item）引用的行不删。
;WITH ranked AS (
    SELECT t.id, t.plan_id, t.detail_id, t.period_id,
           CASE WHEN t.status IN (1, 3) THEN 1 ELSE 0 END AS is_done,
           ROW_NUMBER() OVER (PARTITION BY t.plan_id, t.detail_id, CASE WHEN t.status IN (1,3) THEN 1 ELSE 0 END
                              ORDER BY t.id DESC) AS rn_desc,
           ROW_NUMBER() OVER (PARTITION BY t.plan_id, t.detail_id, CASE WHEN t.status IN (1,3) THEN 1 ELSE 0 END
                              ORDER BY t.id ASC) AS rn_asc,
           COUNT(*) OVER (PARTITION BY t.plan_id, t.detail_id, CASE WHEN t.status IN (1,3) THEN 1 ELSE 0 END) AS cnt
    FROM dbo.uf_idp_task t
    WHERE t.detail_id IN (
        SELECT detail_id FROM dbo.uf_idp_task
        GROUP BY plan_id, detail_id
        HAVING COUNT(*) > 1
    )
)
DELETE FROM dbo.uf_idp_task
WHERE id IN (
    SELECT r.id FROM ranked r
    WHERE r.cnt > 1
      AND (
            -- 未完成组：保留最新 1 行（rn_desc=1），删其余
            (r.is_done = 0 AND r.rn_desc > 1)
            -- 已完成组：保留最早 1 行，删其余
            OR (r.is_done = 1 AND r.rn_asc > 1)
          )
      -- 被历史复盘明细引用的行不删（复盘记录按 task_id 关联）
      AND NOT EXISTS (
          SELECT 1 FROM dbo.uf_idp_review_item ri WHERE ri.task_id = r.id
      )
);
GO

COMMIT TRANSACTION;
GO
