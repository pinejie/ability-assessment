-- ============================================================
-- 79 建表：人才发展管理（IDP，uf_idp_*）
-- ------------------------------------------------------------
-- 依据：《project/2027/人才发展/02-架构设计.md》v0.2.3 §4（口径对齐 01 需求 v0.3.3，
--       待定项 2026-12-12 全部清零）
--
-- 背景（为什么在测评工程里加一套新表族）：
--   IDP = 人才发展计划（draft → 双填 → 合并 → 区间复盘执行 → 结束），
--   与测评共用同一后端服务、同一前端、同一泛微 ecology 库，
--   作为独立有界模块：独立子包 com.company.ability.idp + 独立表族 uf_idp_*。
--   不写任何 uf_pa_*/uf_assess_* 表；只读 uf_pa_item/uf_pa_item_level 与 HrmResource。
--
-- 与需求口径的对应（见 02 文档 §3/§4）：
--   · 状态机 7 态：0 待上级填写 / 1 双方填写中 / 2 待合并 / 3 执行中 / 4 已结束 / 5 已作废 / 6 已驳回（子态并入 1/2）
--   · 总进度 = 已完成复盘区间数 ÷ 总区间数（区间制，Q2 2026-12-12 定）；
--     区间允许跳选（v0.2.2：区间集合由勾选/填写确定，可留空窗，不强制铺满周期）
--   · 任务与明细拆 1:N：明细（T5）是计划构成档案；批次任务（T6）按区间滚动生成/结转，
--     内容快照不可变（只允许 status/finish_date/status_time/status_source 变更）
--   · 任务状态四枚举（Q9）：0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成（2/3 由服务层按日期判定）
--   · 责任人 owner_ids JSON 数组，尾带逗号格式 [123,456,]（Q-3：
--     LIKE '%,123,%' 精确匹配，避免 [123] 误命中 [1234]）；责任人可跨维度
--   · 培养对象限本维度（Q6，服务层校验）；dimension_id 由租户拦截器注入
--   · plan_name 三模板系统生成（Q7）：年度/季度/自定义，不带岗位名
--   · 能力项数量不限（Q8）；岗位 = 泛微 jobtitle（Q-1）；当前等级按人查最近出分测评（Q-2）
--   · 结束原因 end_type：1 周期到（末区间验收完成）/ 2 提前完成 / 3 手动 / 4 离职终止
--
-- 隔离：全部带 dimension_id，已登记 MyBatisPlusConfig.TENANT_TABLES（10 张），
--       由租户拦截器自动拼 WHERE / INSERT 填充。责任人 owner_ids 可跨维度，
--       但明细/任务行本身仍归属计划的 dimension_id。
--
-- 幂等：建表用 IF OBJECT_ID(...) IS NULL，建索引用 sys.indexes 存在性判断，
--       两者分开写（表已存在但索引缺失时重跑可补齐索引）。
-- 回滚：DROP 10 张 uf_idp_*（脚本只新建，不动既有对象）。
-- ============================================================

USE ecology;
GO

-- ------------------------------------------------------------
-- T1 uf_idp_plan 计划主表
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_plan', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_plan (
    id                   BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id         BIGINT        NOT NULL,
    resource_id          BIGINT        NOT NULL,      -- 培养对象（限本维度，服务层校验）
    leader_resource_id   BIGINT        NOT NULL,      -- 直接上级（发起时快照 HrmResource.managerid，HR 可改）
    department_id        BIGINT        NULL,
    department_name      NVARCHAR(100) NULL,          -- 快照
    post_id              BIGINT        NULL,          -- 泛微岗位 id（jobtitle）
    post_name            NVARCHAR(100) NULL,          -- 泛微岗位名快照（Q-1：岗位=泛微）
    plan_name            NVARCHAR(200) NOT NULL,      -- 三模板系统生成（Q7）
    period_type          TINYINT       NOT NULL,      -- 1 年度 / 2 季度 / 3 自定义
    period_year          INT           NULL,          -- 年度/季度用；自定义为 NULL
    period_no            INT           NULL,          -- 季度序号 1-4；年度/自定义为 NULL
    period_start         DATE          NOT NULL,
    period_end           DATE          NOT NULL,
    review_strategy      TINYINT       NOT NULL,      -- 1 按月 / 2 按周 / 3 自定义（区间允许跳选）
    status               TINYINT       NOT NULL CONSTRAINT DF_idp_plan_status DEFAULT 0,
                          -- 0 待上级填写 / 1 双方填写中 / 2 待合并 / 3 执行中 / 4 已结束 / 5 已作废
    total_period_count   INT           NOT NULL CONSTRAINT DF_idp_plan_tpc DEFAULT 0,   -- 总区间数（=实际勾选/填写区间数）
    done_period_count    INT           NOT NULL CONSTRAINT DF_idp_plan_dpc DEFAULT 0,   -- 已验收区间数
    total_progress       DECIMAL(5,2)  NOT NULL CONSTRAINT DF_idp_plan_tp DEFAULT 0,    -- done/total*100
    current_period_id    BIGINT        NULL,          -- 当前进行中的区间（展示与提醒判断）
    remind_period_no     INT           NULL,          -- 已发过提醒的区间序号（幂等标记）
    end_type             TINYINT       NULL,          -- 1 周期到 / 2 提前完成 / 3 手动 / 4 离职终止
    end_reason           NVARCHAR(500) NULL,          -- 手动结束必填
    merged_time          DATETIME2     NULL,
    finish_time          DATETIME2     NULL,
    create_by            BIGINT        NOT NULL,      -- 发起 HR
    create_time          DATETIME2     NOT NULL CONSTRAINT DF_idp_plan_ct DEFAULT SYSDATETIME(),
    update_time          DATETIME2     NOT NULL CONSTRAINT DF_idp_plan_ut DEFAULT SYSDATETIME(),
    CONSTRAINT PK_uf_idp_plan PRIMARY KEY (id)
);
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_idp_plan_res' AND object_id = OBJECT_ID('dbo.uf_idp_plan'))
    CREATE INDEX IX_idp_plan_res ON dbo.uf_idp_plan(dimension_id, resource_id, status);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_idp_plan_leader' AND object_id = OBJECT_ID('dbo.uf_idp_plan'))
    CREATE INDEX IX_idp_plan_leader ON dbo.uf_idp_plan(leader_resource_id, status);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_idp_plan_status' AND object_id = OBJECT_ID('dbo.uf_idp_plan'))
    CREATE INDEX IX_idp_plan_status ON dbo.uf_idp_plan(status, period_end);
GO

-- ------------------------------------------------------------
-- T2 uf_idp_goal 绩效目标（sort 1-3，上级提交第一部分时整组覆盖写入）
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_goal', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_goal (
    id             BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id   BIGINT        NOT NULL,
    plan_id        BIGINT        NOT NULL,
    sort           INT           NOT NULL,              -- 1-3
    content        NVARCHAR(500) NOT NULL,
    CONSTRAINT PK_uf_idp_goal PRIMARY KEY (id)
);
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_idp_goal' AND object_id = OBJECT_ID('dbo.uf_idp_goal'))
    CREATE UNIQUE INDEX UX_idp_goal ON dbo.uf_idp_goal(plan_id, sort);
GO

-- ------------------------------------------------------------
-- T3 uf_idp_plan_item 第一部分·优先发展能力项（数量不限，Q8）
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_plan_item', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_plan_item (
    id                  BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id        BIGINT        NOT NULL,
    plan_id             BIGINT        NOT NULL,
    sort                INT           NOT NULL,       -- 组内展示序号（不限 1-5）
    item_id             BIGINT        NOT NULL,       -- uf_pa_item.id；手填（未配模型）存 0
    item_name           NVARCHAR(200) NOT NULL,       -- 快照（手填时即手填名）
    current_level_name  NVARCHAR(50)  NULL,           -- 当前等级快照（按人查最近出分测评，查不到=暂无）
    target_level_name   NVARCHAR(50)  NOT NULL,       -- 目标等级（名称快照，D3）
    CONSTRAINT PK_uf_idp_plan_item PRIMARY KEY (id)
);
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_idp_plan_item_sort' AND object_id = OBJECT_ID('dbo.uf_idp_plan_item'))
    CREATE UNIQUE INDEX UX_idp_plan_item_sort ON dbo.uf_idp_plan_item(plan_id, sort);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_idp_plan_item_item' AND object_id = OBJECT_ID('dbo.uf_idp_plan_item'))
    CREATE UNIQUE INDEX UX_idp_plan_item_item ON dbo.uf_idp_plan_item(plan_id, item_id);
GO

-- ------------------------------------------------------------
-- T4 uf_idp_draft 双方发展计划草稿快照（留痕核心：detail_json 整份快照，
--     UNIQUE(plan_id, author_role) 重复提交覆盖更新；UNIQUE 不含 dimension_id——
--     plan_id 已含维度归属）
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_draft', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_draft (
    id                  BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id        BIGINT        NOT NULL,
    plan_id             BIGINT        NOT NULL,
    author_role         TINYINT       NOT NULL,       -- 1 本人 / 2 上级
    author_resource_id  BIGINT        NOT NULL,
    detail_json         NVARCHAR(MAX) NOT NULL,       -- 提交时整份表单快照（明细数组）
    submit_time         DATETIME2     NOT NULL CONSTRAINT DF_idp_draft_st DEFAULT SYSDATETIME(),
    CONSTRAINT PK_uf_idp_draft PRIMARY KEY (id)
);
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_idp_draft' AND object_id = OBJECT_ID('dbo.uf_idp_draft'))
    CREATE UNIQUE INDEX UX_idp_draft ON dbo.uf_idp_draft(plan_id, author_role);
GO

-- ------------------------------------------------------------
-- T5 uf_idp_detail 最终计划明细（档案：合并生效时生成，不承担任务状态）
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_detail', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_detail (
    id             BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id   BIGINT        NOT NULL,
    plan_id        BIGINT        NOT NULL,
    item_id        BIGINT        NOT NULL,             -- uf_pa_item.id（手填能力项存 0）
    item_name      NVARCHAR(200) NULL,                 -- 快照
    target_level_name NVARCHAR(50) NULL,               -- 快照（随 plan_item 带出）
    category       TINYINT       NOT NULL,             -- 1 在岗历练 / 2 他人辅导 / 3 课堂学习
    content        NVARCHAR(MAX) NOT NULL,             -- 具体行动/学习内容（多行）
    measure        NVARCHAR(500) NOT NULL,             -- 衡量标准（SMART）
    due_date       DATE          NOT NULL,             -- 完成时间（批次任务 plan_due_date 默认来源）
    owner_ids      NVARCHAR(500) NOT NULL,             -- 责任人 [123,456,]（尾逗号；可跨维度；至少 1 人）
    barriers       NVARCHAR(500) NULL,                 -- 障碍/挑战
    support_needed NVARCHAR(500) NULL,                 -- 需要的支持/资源
    achieve_way    NVARCHAR(500) NULL,                 -- 衡量达成方式
    review_node    NVARCHAR(100) NULL,                 -- 回顾节点（展示文案）
    status         TINYINT       NOT NULL CONSTRAINT DF_idp_detail_status DEFAULT 0,
                          -- 0 未结转完成 / 1 已完成（批次侧状态汇合后的展示标记）
    sort           INT           NOT NULL,             -- 能力项 × A/B/C 分组内展示顺序
    CONSTRAINT PK_uf_idp_detail PRIMARY KEY (id)
);
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_idp_detail' AND object_id = OBJECT_ID('dbo.uf_idp_detail'))
    CREATE INDEX IX_idp_detail ON dbo.uf_idp_detail(plan_id, category, sort);
GO

-- ------------------------------------------------------------
-- T6 uf_idp_task 批次任务（按区间滚动生成/结转；快照字段生成后不可变）
--     status：0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成
--     （复盘页只填完成/进行中，2/3 由服务层按日期自动判定）
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_task', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_task (
    id             BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id   BIGINT        NOT NULL,
    plan_id        BIGINT        NOT NULL,
    period_id      BIGINT        NOT NULL,             -- uf_idp_review_period.id
    detail_id      BIGINT        NOT NULL,             -- 来源明细（结转溯源外键）
    item_name      NVARCHAR(200) NULL,                 -- 内容快照（生成时复制，不可变）
    category       TINYINT       NOT NULL,
    content        NVARCHAR(MAX) NOT NULL,
    measure        NVARCHAR(500) NOT NULL,
    owner_ids      NVARCHAR(500) NOT NULL,             -- 责任人快照（生成时点；接口 13 反查对象）
    plan_due_date  DATE          NOT NULL,             -- 计划完成日期（逾期判定依据）
    finish_date    DATE          NULL,                 -- 实际完成日期（> plan_due_date → 逾期完成）
    status         TINYINT       NOT NULL CONSTRAINT DF_idp_task_status DEFAULT 0,
    status_source  TINYINT       NOT NULL CONSTRAINT DF_idp_task_src DEFAULT 0,
                          -- 0 区间验收（系统推算）/ 1 手动标记
    status_time    DATETIME2     NULL,
    sort           INT           NOT NULL,
    CONSTRAINT PK_uf_idp_task PRIMARY KEY (id)
);
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_idp_task' AND object_id = OBJECT_ID('dbo.uf_idp_task'))
    CREATE INDEX IX_idp_task ON dbo.uf_idp_task(plan_id, period_id, category, sort);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_idp_task_status' AND object_id = OBJECT_ID('dbo.uf_idp_task'))
    CREATE INDEX IX_idp_task_status ON dbo.uf_idp_task(status, plan_due_date);
GO

-- ------------------------------------------------------------
-- T7 uf_idp_review_period 复盘区间（HR 发起时按策略一次性生成全部区间行，
--     区间集合由勾选/填写确定，允许跳选留空窗，不可事后增删改）
--     status：0 未开始 / 1 进行中（当前区间）/ 2 已提交 / 3 已逾期
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_review_period', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_review_period (
    id               BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id     BIGINT        NOT NULL,
    plan_id          BIGINT        NOT NULL,
    period_no        INT           NOT NULL,          -- 区间序号 1..N（跳选后不连续，仍按生成顺序编号）
    period_start     DATE          NOT NULL,
    period_end       DATE          NOT NULL,
    review_deadline  DATE          NOT NULL,          -- 按月=月末；按周=该周末（末周=周期截止日）；自定义=区间截止日
    status           TINYINT       NOT NULL CONSTRAINT DF_idp_rp_status DEFAULT 0,
    CONSTRAINT PK_uf_idp_review_period PRIMARY KEY (id)
);
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_idp_rp' AND object_id = OBJECT_ID('dbo.uf_idp_review_period'))
    CREATE UNIQUE INDEX UX_idp_rp ON dbo.uf_idp_review_period(plan_id, period_no);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_idp_rp_plan' AND object_id = OBJECT_ID('dbo.uf_idp_review_period'))
    CREATE INDEX IX_idp_rp_plan ON dbo.uf_idp_review_period(plan_id, status);
GO

-- ------------------------------------------------------------
-- T8 uf_idp_review 区间复盘/责任人评价头
--     （责任人评价可整条不评——不插行即"没评"，不做强制闭环）
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_review', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_review (
    id             BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id   BIGINT        NOT NULL,
    plan_id        BIGINT        NOT NULL,
    period_id      BIGINT        NOT NULL,             -- uf_idp_review_period.id
    reviewer_id    BIGINT        NOT NULL,             -- 本人或责任人
    reviewer_role  TINYINT       NOT NULL,             -- 1 本人复盘 / 2 责任人评价
    content        NVARCHAR(MAX) NULL,                 -- 整体总结（本人复盘填）
    submit_time    DATETIME2     NOT NULL CONSTRAINT DF_idp_review_st DEFAULT SYSDATETIME(),
    CONSTRAINT PK_uf_idp_review PRIMARY KEY (id)
);
END
GO
-- 2026-12-15 责任人评价改任务粒度：同区间可多次提交（每次评没评过的任务），
-- 区间+责任人+角色的唯一索引删除（已从生产库删除）；防重靠 UX_idp_review_item
-- （review_id, task_id 唯一）+ 提交前明细行存在性检查。
-- IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_idp_review' AND object_id = OBJECT_ID('dbo.uf_idp_review'))
--     CREATE UNIQUE INDEX UX_idp_review ON dbo.uf_idp_review(plan_id, period_id, reviewer_id, reviewer_role);
GO

-- ------------------------------------------------------------
-- T9 uf_idp_review_item 逐任务回填（本人原始填写：0 进行中 / 1 完成；
--     逾期态由服务层按日期判定落回 T6.status，本列存原始值）
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_review_item', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_review_item (
    id          BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id BIGINT        NOT NULL,
    review_id   BIGINT        NOT NULL,                -- uf_idp_review.id
    task_id     BIGINT        NOT NULL,                -- uf_idp_task.id
    result      TINYINT       NULL,                    -- 本人填写：0 进行中 / 1 完成；责任人评价行为 NULL（评价只落 comment）
    comment     NVARCHAR(500) NULL,                   -- 说明/评价（责任人评价行填这里）
    CONSTRAINT PK_uf_idp_review_item PRIMARY KEY (id)
);
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_idp_review_item' AND object_id = OBJECT_ID('dbo.uf_idp_review_item'))
    CREATE UNIQUE INDEX UX_idp_review_item ON dbo.uf_idp_review_item(review_id, task_id);
GO

-- ------------------------------------------------------------
-- T10 uf_idp_log 操作留痕（所有状态流转同事务写一条）
-- ------------------------------------------------------------
IF OBJECT_ID('dbo.uf_idp_log', 'U') IS NULL
BEGIN
CREATE TABLE dbo.uf_idp_log (
    id           BIGINT IDENTITY(1,1) NOT NULL,
    dimension_id BIGINT        NOT NULL,
    plan_id      BIGINT        NOT NULL,
    action       NVARCHAR(50)  NOT NULL,               -- 发起/提交第一部分/提交草稿/合并/复盘/评价/提前结束/作废/提醒发送…
    actor_id     BIGINT        NOT NULL,
    detail       NVARCHAR(MAX) NULL,                   -- 动作快照（作废原因、复盘摘要等）
    create_time  DATETIME2     NOT NULL CONSTRAINT DF_idp_log_ct DEFAULT SYSDATETIME(),
    CONSTRAINT PK_uf_idp_log PRIMARY KEY (id)
);
END
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_idp_log' AND object_id = OBJECT_ID('dbo.uf_idp_log'))
    CREATE INDEX IX_idp_log ON dbo.uf_idp_log(plan_id, create_time);
GO

-- ============================================================
-- 建表核对（跑完应返回 10 行）
-- SELECT name FROM sys.tables WHERE name LIKE 'uf_idp_%' ORDER BY name;
-- ============================================================
