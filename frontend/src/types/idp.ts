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

/** 区间状态（两态，sql/82）：0 未复盘 / 1 已复盘；逾期另有 overdue 字段 */
export type IdpPeriodStatus = 0 | 1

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
  /** 原计划的责任人评价方式 */
  evalMode: number | null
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
  /** 来源：1=测评选择 / 2=手工填写（手填行 item_id 为负数自增） */
  itemSource?: number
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
  /** 实际完成日期（复盘标完成落库；未完成 null） */
  finishDate?: string
  /** 尾逗号格式 [123,456,] */
  ownerIds: string
  owners: IdpOwnerRef[]
  barriers?: string
  supportNeeded?: string
  achieveWay?: string
  reviewNode?: string
  status?: number
  /** 1 已采纳 / 0 合并时未采用（仅档案留痕）；存量行默认 1 */
  adopted?: number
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
  /** 1 已逾期；未提交区间库中无值，读侧实时算（0/1 都有值） */
  overdue?: number
  /** 是否当前复盘节点（后端日期+状态实时算） */
  isCurrent?: boolean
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
  /** 双方草稿快照（状态 ≥1 才有；进度监控「双方填写」节点展示用） */
  drafts?: IdpDraftSnapshot[]
  logs: IdpLogRow[]
  periods: IdpPeriodRow[]
}

/** 草稿快照（一方提交的第二部分明细整份留档，合并不删行） */
export interface IdpDraftSnapshot {
  /** 1 本人 / 2 上级 */
  authorRole: 1 | 2
  authorResourceId: number
  authorName: string
  submitTime: string
  items: IdpDetailRow[]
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

/** 能力项级暂存（保存本项）：一个能力项一条，回显优先于正式草稿 */
export interface IdpDraftCacheGroup {
  itemId: number
  /** 最近一次保存时间 yyyy-MM-dd HH:mm:ss */
  updateTime?: string
  items: IdpDraftItemRow[]
}

export interface IdpMyDraft {
  planId: number
  /** 1 本人 / 2 上级 */
  authorRole: 1 | 2
  /** null = 未提交过（可编辑）；非 null = 已提交（撤回后可再编辑） */
  submitTime?: string
  /** 2027-01：合并生效前（状态 1/2）可撤回重编，不限次数；终稿后 false */
  canWithdraw: boolean
  items: IdpDraftItemRow[]
  /** 能力项级暂存（2026-12-19）：按能力项保存的半成品 */
  caches?: IdpDraftCacheGroup[]
  /** 能力项清单来自第一部分 */
  planItems: IdpPlanItemRow[]
  planStatus: IdpPlanStatus
  /** 计划周期边界：完成时间选择器禁选周期外日期用（2026-12-17） */
  periodStart?: string
  periodEnd?: string
  /** 页头基础信息（2026-12-16 体验补） */
  planName?: string
  resourceName?: string
  leaderName?: string
  departmentName?: string
  postName?: string
}

export interface IdpMergeView {
  planId: number
  planStatus: IdpPlanStatus
  selfSubmitTime?: string
  leaderSubmitTime?: string
  /** 页头基础信息（2026-12-16 体验补） */
  planName?: string
  resourceName?: string
  leaderName?: string
  departmentName?: string
  postName?: string
  selfItems: IdpDraftItemRow[]
  leaderItems: IdpDraftItemRow[]
  /** 终稿基底：默认双方并集 */
  mergedItems: IdpDraftItemRow[]
  /** 能力项级扩展（第一部分存的，按 itemId 对齐带入终稿） */
  planItems: IdpPlanItemRow[]
  /** 计划周期边界：合并页终稿完成时间禁选周期外日期用（2026-12-17） */
  periodStart?: string
  periodEnd?: string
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
  /** 脱敏后的展示名：无权知真名时为「责任人1/责任人2」 */
  displayName?: string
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
  /** 1 已逾期（提交过的按落库值，没提交的读侧按今天 vs 截止实时算） */
  overdue?: number
  /** 是否当前复盘节点（后端日期+状态实时算） */
  isCurrent?: boolean
  taskTotal: number
  taskDone: number
  selfReview?: IdpReviewHead
  responsibleReviews: IdpReviewHead[]
  /** 本人可点「复盘」（当前节点或逾期未复盘的区间；菜单口径下恒 false） */
  canSelfReview?: boolean
  /** 查看者可点「评价」（本区间开着评价批次且本人还有未评任务；与是否本人/上级无关） */
  canEvaluate?: boolean
  /** 本区间开放的评价触发批次（提交评价时回传；无批次为 null） */
  triggerId?: number | null
  /** 可评时的提交载荷：本人负责的本区间任务 */
  evaluableTasks?: IdpReviewTaskRow[]
  /** 执行跟踪块状展示：本区间批次任务全量快照 + 各方填写内容 */
  trackTasks?: IdpTrackTaskRow[]
}

/** 执行跟踪展示行：任务全量快照 + 复盘填写 */
export interface IdpTrackTaskRow {
  taskId: number
  itemName: string
  category: IdpCategory
  content: string
  measure?: string
  planDueDate?: string
  owners?: string[]
  status: IdpTaskStatus
  finishDate?: string
  /** 本人复盘该任务（未复盘为 null） */
  selfResult?: number | null
  selfComment?: string
  /** 责任人评价备注，按 reviewId 对号 */
  responsibleComments?: Record<number, string>
}

export interface IdpReviewsView {
  planId: number
  /** 查看者角色：1 本人 / 2 上级 / 3 责任人 / 4 HR 等管理角色 */
  viewerRole?: 1 | 2 | 3 | 4
  /** 本次是否按「我的发展」口径脱敏责任人姓名（2026-12-15：仅该入口的本人视角脱敏） */
  maskSelf?: boolean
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
  /** 评价触发批次（一次触发=一轮评价，sql/84） */
  triggerId: number
  /** 批次评价方式：1 每次复盘 / 2 复盘结束后评价 */
  evalMode: number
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
  /** 已评时本人当时的评语（只读展示；未评为 null） */
  myComment?: string | null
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
  /** 责任人评价方式：1 每次复盘（默认）/ 2 复盘结束后评价（sql/84） */
  evalMode: 1 | 2
  remark?: string
}

export interface IdpPart1Item {
  /** 手填能力项传 0（落库后端转负数自增） */
  itemId: number
  /** 来源：1=测评选择 / 2=手工填写（缺省后端按 itemId 推断） */
  itemSource?: 1 | 2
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

/** 能力项级暂存行（允许半成品：必填字段可缺省） */
export interface IdpDraftCacheItemRequest {
  category: IdpCategory
  content?: string
  measure?: string
  dueDate?: string
  ownerIds?: number[]
}

export interface IdpDraftCacheRequest {
  itemId: number
  items: IdpDraftCacheItemRequest[]
}

export interface IdpMergeRequest {
  items: IdpDraftItemRequest[]
  /** 未采用的行（留痕，不进正式计划） */
  droppedItems?: IdpDraftItemRequest[]
}

export interface IdpSelfReviewRequest {
  periodId: number
  content?: string
  items: { taskId: number; result: 0 | 1; comment?: string }[]
}

export interface IdpResponsibleReviewRequest {
  planId: number
  /** 评价触发批次（一次触发=一轮评价） */
  triggerId: number
  items: { taskId: number; comment?: string }[]
}

// ------------------------------------------------ 个人工作台（我的发展页）

/** 待办类型：与消息提醒一一对应，办完消失 */
export type IdpTodoType = 1 | 2 | 3 | 4 | 5

export interface IdpTodoRow {
  /** 1 填第一部分 / 2 填行动计划 / 3 合并 / 4 复盘 / 5 评价 */
  type: IdpTodoType
  /** 类型名（填写/合并/复盘/评价），徽标用 */
  typeName: string
  planId: number
  planName: string
  resourceId?: number
  resourceName?: string
  summary: string
  periodNo?: number
  taskCount?: number
  /** 评价类待办的触发批次（一次触发一条待办，忽略/进评价页都按它定位） */
  triggerId?: number
  /** 截止日（复盘/评价类才有） */
  dueDate?: string
}

export interface IdpMyWorkspace {
  todos: IdpTodoRow[]
  myPlans: IdpPlanRow[]
  subPlans: IdpPlanRow[]
}

// ------------------------------------------------ 归档总览（2026-12-17：计划结束=流程归档）

/** 归档四层：承诺（目标/能力项/明细）+ 结果（明细最终任务状态）+ 过程（复盘统计/末次总结/责任人评价）+ 收尾（结束方式/原因/时间） */
export interface IdpArchiveView {
  planId: number
  planName: string
  resourceName?: string
  leaderName?: string
  departmentName?: string
  postName?: string
  periodStart?: string
  periodEnd?: string
  reviewStrategyName?: string
  // 收尾层
  /** 1 周期到 / 2 提前完成 / 3 手动 / 4 离职终止 */
  endType?: IdpEndType
  endReason?: string
  finishTime?: string
  // 承诺层
  goals: IdpGoalRow[]
  items: IdpArchiveItemRow[]
  details: IdpArchiveDetailRow[]
  // 结果层统计（已采纳明细的最终任务状态计数）
  doneCount: number
  doneLateCount: number
  overdueCount: number
  openCount: number
  // 过程层
  periodTotal: number
  periodReviewed: number
  periodOverdue: number
  lastSelfSummary?: string
  ownerQuotes?: IdpArchiveOwnerQuote[]
}

export interface IdpArchiveItemRow {
  itemName: string
  currentLevelName?: string
  targetLevelName?: string
}

export interface IdpArchiveDetailRow {
  detailId: number
  itemName?: string
  category?: IdpCategory
  content?: string
  measure?: string
  dueDate?: string
  owners?: string[]
  /** 1 已采纳 / 0 未采用（未采用行只有承诺，无结果） */
  adopted?: number
  /** 最终任务状态 0 进行中/1 已完成/2 已逾期/3 逾期完成；未采用行恒 null */
  finalStatus?: IdpTaskStatus | null
  finishDate?: string
  lastSelfComment?: string
}

export interface IdpArchiveOwnerQuote {
  ownerName: string
  submitTime?: string
  comments: string[]
}

// ------------------------------------------------ 计划发起页（2026-12-22 新增）

/** 计划发起页待发起人员行：泛微新入职 + HR 勾选要培养（后端数据源未就绪前列表为空） */
export interface IdpPlanInitiateCandidateRow {
  resourceId: number
  name: string
  companyName?: string
  departmentName?: string
  postName?: string
}
