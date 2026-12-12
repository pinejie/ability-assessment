/** 人才发展管理（IDP）类型——对齐后端 IdpPlanVO / IdpFillVO / IdpReviewVO / IdpOptionVO */

/** 计划状态：0 待上级填写 / 1 双方填写中 / 2 待合并 / 3 执行中 / 4 已结束 / 5 已作废 */
export type IdpPlanStatus = 0 | 1 | 2 | 3 | 4 | 5

/** 结束原因：1 周期到 / 2 提前完成 / 3 手动 / 4 离职终止 */
export type IdpEndType = 1 | 2 | 3 | 4

/** 周期类型：1 年度 / 2 季度 / 3 自定义 */
export type IdpPeriodType = 1 | 2 | 3

/** 复盘策略：1 按月 / 2 按周 / 3 自定义 */
export type IdpReviewStrategy = 1 | 2 | 3

/** 培养类别：1 在岗历练 / 2 他人辅导 / 3 课堂学习 */
export type IdpCategory = 1 | 2 | 3

/** 批次任务状态：0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成 */
export type IdpTaskStatus = 0 | 1 | 2 | 3

/** 区间状态：0 未开始 / 1 进行中 / 2 已提交 / 3 已逾期 */
export type IdpPeriodStatus = 0 | 1 | 2 | 3

// ------------------------------------------------ 接口 2/3：计划

/** 重新发起预填（接口 11）：带不出来的部分进 warnings，不静默丢 */
export interface IdpRelaunchDraft {
  planId: number
  /** 人员已不在人员表时为 null，页面由 HR 重选 */
  resourceId: number | null
  resourceName: string | null
  departmentId: number | null
  departmentName: string | null
  leaderResourceId: number | null
  leaderName: string | null
  periodType: number
  periodYear: number | null
  periodNo: number | null
  periodStart: string | null
  periodEnd: string | null
  reviewStrategy: number
  monthNos: number[] | null
  weekNos: number[] | null
  intervals: { start: string; end: string }[] | null
  remark: string | null
  warnings: string[]
}

export interface IdpPlanRow {
  id: number
  planName: string
  resourceId: number
  resourceName: string
  leaderResourceId: number
  leaderName: string
  departmentName: string
  postName: string
  periodType: IdpPeriodType
  periodYear?: number
  periodNo?: number
  periodStart: string
  periodEnd: string
  reviewStrategy: IdpReviewStrategy
  status: IdpPlanStatus
  totalPeriodCount: number
  donePeriodCount: number
  /** 0~100 */
  totalProgress: number
  currentPeriodEnd?: string
  /** 调岗待处理 / 上级离职待处理（F9 橙标，第四批定时任务写） */
  pendingFlag?: string
  endType?: IdpEndType
  createTime: string
}

export interface IdpGoalRow {
  sort: number
  content: string
}

export interface IdpPlanItemRow {
  id: number
  sort: number
  itemId: number
  itemName: string
  /** 能力模型类别名快照（uf_pa_item → uf_pa_category），后端 2026-12-11 起回填 */
  categoryName?: string
  currentLevelName?: string
  targetLevelName?: string
  /** 能力项级扩展（第一部分存，合并页对齐带入终稿） */
  barriers?: string
  supportNeeded?: string
  achieveWay?: string
  reviewNode?: string
}

export interface IdpOwnerRef {
  resourceId: number
  name: string
}

export interface IdpDetailRow {
  id: number
  itemId: number
  itemName: string
  targetLevelName?: string
  category: IdpCategory
  content: string
  measure: string
  dueDate?: string
  /** 尾逗号格式 [123,456,] */
  ownerIds: string
  owners: IdpOwnerRef[]
  barriers?: string
  supportNeeded?: string
  achieveWay?: string
  reviewNode?: string
  status?: number
  sort: number
}

export interface IdpLogRow {
  id: number
  action: string
  actorId: number
  actorName: string
  detail: string
  createTime: string
}

export interface IdpPeriodRow {
  id: number
  periodNo: number
  periodStart: string
  periodEnd: string
  reviewDeadline?: string
  status: IdpPeriodStatus
  taskTotal?: number
  taskDone?: number
}

export interface IdpPlanDetail {
  id: number
  planName: string
  dimensionId: number
  resourceId: number
  resourceName: string
  leaderResourceId: number
  leaderName: string
  departmentId: number
  departmentName: string
  postId?: number
  postName: string
  periodType: IdpPeriodType
  periodYear?: number
  periodNo?: number
  periodStart: string
  periodEnd: string
  reviewStrategy: IdpReviewStrategy
  status: IdpPlanStatus
  totalPeriodCount: number
  donePeriodCount: number
  totalProgress: number
  endType?: IdpEndType
  endReason?: string
  mergedTime?: string
  finishTime?: string
  createByName?: string
  createTime: string
  remark?: string
  goals: IdpGoalRow[]
  planItems: IdpPlanItemRow[]
  /** 执行中才有 */
  details?: IdpDetailRow[]
  logs: IdpLogRow[]
  periods: IdpPeriodRow[]
}

// ------------------------------------------------ 接口 5/7：填写

export interface IdpDraftItemRow {
  itemId: number
  itemName: string
  targetLevelName?: string
  category: IdpCategory
  content: string
  measure: string
  dueDate?: string
  /** 尾逗号格式 */
  ownerIds?: string
  owners?: IdpOwnerRef[]
  barriers?: string
  supportNeeded?: string
  achieveWay?: string
  reviewNode?: string
}

export interface IdpMyDraft {
  planId: number
  /** 1 本人 / 2 上级 */
  authorRole: 1 | 2
  /** null = 未提交过（可编辑）；非 null = 已提交（撤回后可再编辑） */
  submitTime?: string
  /** R8：撤回是否还可用 */
  withdrawUsed: boolean
  items: IdpDraftItemRow[]
  /** 能力项清单来自第一部分 */
  planItems: IdpPlanItemRow[]
  planStatus: IdpPlanStatus
}

export interface IdpMergeView {
  planId: number
  planStatus: IdpPlanStatus
  selfSubmitTime?: string
  leaderSubmitTime?: string
  selfItems: IdpDraftItemRow[]
  leaderItems: IdpDraftItemRow[]
  /** 终稿基底：默认双方并集 */
  mergedItems: IdpDraftItemRow[]
  /** 能力项级扩展（第一部分存的，按 itemId 对齐带入终稿） */
  planItems: IdpPlanItemRow[]
}

// ------------------------------------------------ 接口 11~14：复盘/评价

export interface IdpReviewItemRow {
  taskId: number
  /** 本人原始 0/1（责任人评价行为 null） */
  result?: number
  comment?: string
}

export interface IdpReviewHead {
  reviewId: number
  reviewerId: number
  reviewerName: string
  /** 1 本人复盘 / 2 责任人评价 */
  reviewerRole: 1 | 2
  content?: string
  submitTime: string
  items: IdpReviewItemRow[]
}

export interface IdpPeriodReviews {
  periodId: number
  periodNo: number
  periodStart: string
  periodEnd: string
  reviewDeadline?: string
  status: IdpPeriodStatus
  taskTotal: number
  taskDone: number
  selfReview?: IdpReviewHead
  responsibleReviews: IdpReviewHead[]
}

export interface IdpReviewsView {
  planId: number
  periods: IdpPeriodReviews[]
}

export interface IdpReviewTaskRow {
  taskId: number
  detailId: number
  itemName: string
  category: IdpCategory
  content: string
  measure: string
  status: IdpTaskStatus
  planDueDate?: string
  finishDate?: string
}

export interface IdpReviewFillView {
  planId: number
  periodId: number
  periodNo: number
  periodStart: string
  periodEnd: string
  reviewDeadline?: string
  periodStatus: IdpPeriodStatus
  tasks: IdpReviewTaskRow[]
  /** 已提交则只读 */
  submitted: boolean
}

export interface IdpResponsibleTaskRow {
  taskId: number
  planId: number
  planName: string
  resourceId: number
  resourceName: string
  periodId: number
  periodNo: number
  periodStart: string
  periodEnd: string
  itemName: string
  category: IdpCategory
  content: string
  measure: string
  planDueDate?: string
  finishDate?: string
  status: IdpTaskStatus
  /** 待评 / 已评 */
  evaluated: boolean
}

// ------------------------------------------------ 接口 15/16/17：选项

export interface IdpLevelRow {
  levelId: number
  levelName: string
  score?: number
  sort: number
}

export interface IdpPaItemRow {
  itemId: number
  itemName: string
  definition?: string
  categoryId?: number
  categoryName?: string
  /** 查不到 = null，页面显示「暂无」 */
  currentLevelName?: string
  levels: IdpLevelRow[]
}

export interface IdpPaItemsResult {
  resourceId: number
  resourceName: string
  departmentId?: number
  departmentName?: string
  postId?: number
  postName?: string
  /** 直接上级（OA managerid 带出，2026-12-10）：发起弹窗自动预填、可改 */
  leaderResourceId?: number
  leaderName?: string
  /** 上级缺组织关系时的提示（可直接展示），leaderResourceId 非空时为空 */
  leaderMessage?: string
  /** null = 未配能力模型（候选空，手填） */
  paPostId?: number
  items: IdpPaItemRow[]
}

export interface IdpCandidateRow {
  resourceId: number
  name: string
  departmentId?: number
  departmentName?: string
  postId?: number
  postName?: string
  managerId?: number
  managerName?: string
}

// ------------------------------------------------ 写入 DTO

export interface IdpCreateRequest {
  resourceId: number
  periodType: IdpPeriodType
  periodYear?: number
  periodNo?: number
  periodStart?: string
  periodEnd?: string
  reviewStrategy: IdpReviewStrategy
  monthNos?: number[]
  weekNos?: number[]
  intervals?: { start: string; end: string }[]
  leaderResourceId?: number
  remark?: string
}

export interface IdpPart1Item {
  /** 手填能力项传 0 */
  itemId: number
  itemName?: string
  currentLevelName?: string
  targetLevelName?: string
  /** 能力项级扩展（选填，2026-12-11 从第二部分明细上移） */
  barriers?: string
  supportNeeded?: string
  achieveWay?: string
  reviewNode?: string
}

export interface IdpPart1Request {
  goals: string[]
  items: IdpPart1Item[]
}

export interface IdpDraftItemRequest {
  itemId: number
  itemName: string
  targetLevelName?: string
  category: IdpCategory
  content: string
  measure: string
  dueDate: string
  ownerIds: number[]
  barriers?: string
  supportNeeded?: string
  achieveWay?: string
  reviewNode?: string
}

export interface IdpDraftRequest {
  items: IdpDraftItemRequest[]
}

export interface IdpMergeRequest {
  items: IdpDraftItemRequest[]
}

export interface IdpSelfReviewRequest {
  periodId: number
  content?: string
  items: { taskId: number; result: 0 | 1; comment?: string }[]
}

export interface IdpResponsibleReviewRequest {
  planId: number
  periodId: number
  items: { taskId: number; comment?: string }[]
}
