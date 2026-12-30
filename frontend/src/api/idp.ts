import request from '@/utils/request'
import type { PageResult } from '@/types/common'
import type {
  IdpCandidateRow,
  IdpArchiveView,
  IdpCreateRequest,
  IdpDraftCacheRequest,
  IdpDraftRequest,
  IdpLevelRow,
  IdpMergeRequest,
  IdpMergeView,
  IdpMyDraft,
  IdpMyWorkspace,
  IdpPaItemsResult,
  IdpPart1Request,
  IdpPlanDetail,
  IdpPlanInitiateCandidateRow,
  IdpPlanRow,
  IdpRelaunchDraft,
  IdpResponsibleReviewRequest,
  IdpResponsibleTaskRow,
  IdpReviewFillView,
  IdpReviewsView,
  IdpSelfReviewRequest,
} from '@/types/idp'
import type { PaModelVO } from '@/types/paModel'
import type { PaPostVO } from '@/types/paPost'

/**
 * 人才发展管理（IDP）API 客户端。
 *
 * 接口清单与出入参见 02-架构设计.md §5.1（v0.2.3，17 个接口），
 * 通用规范沿用：前缀 /api/v1/idp/**、Result<T> 包装、JWT 登录态。
 */

/** 分页返回沿用宿主 PageResult（{list,total,...}） */
type Page<T> = PageResult<T>

// ------------------------------------------------ 计划（接口 1/2/3/9/10 + F9 催办）

/** HR 发起（接口 1）：服务层生成 plan_name + 区间行，查重 R5 */
export const createIdpPlan = (data: IdpCreateRequest): Promise<IdpPlanDetail> => {
  return request.post('/idp/plans', data)
}

/** 列表（接口 2）：scope=mine|subordinate|all|trash（all/trash 仅 HR），分页 {list,total} */
export const listIdpPlans = (params: {
  scope?: 'mine' | 'subordinate' | 'all' | 'trash'
  status?: number
  periodYear?: number
  departmentId?: number
  resourceName?: string
  /** 2026-12-19 PC 筛选改选人组件：按培养对象 ID 精确过滤 */
  resourceId?: number
  pageNum?: number
  pageSize?: number
}): Promise<Page<IdpPlanRow>> => {
  return request.get('/idp/plans', { params })
}

/** 详情（接口 3）：四角色可见，按状态带 draft/detail/logs/periods */
export const getIdpPlan = (id: number): Promise<IdpPlanDetail> => {
  return request.get(`/idp/plans/${id}`)
}

/** 手动提前结束（接口 9）：只改状态不改进度 */
export const finishIdpPlan = (id: number, reason: string): Promise<void> => {
  return request.post(`/idp/plans/${id}/finish`, { reason })
}

/** 作废（接口 10） */
export const voidIdpPlan = (id: number, reason: string): Promise<void> => {
  return request.post(`/idp/plans/${id}/void`, { reason })
}

/** 重新发起预填（接口 11）：仅已作废计划，回填发起弹窗用 */
export const getRelaunchDraft = (id: number): Promise<IdpRelaunchDraft> => {
  return request.get(`/idp/plans/${id}/relaunch-draft`)
}

/** 删除（接口 12）：已作废/已结束/回收站中的计划，真删含全部填写内容，不可恢复 */
export const deleteIdpPlan = (id: number): Promise<void> => {
  return request.delete(`/idp/plans/${id}`)
}

/** 移入回收站（2026-12-16）：仅已结束计划，逻辑删除，可恢复 */
export const trashIdpPlan = (id: number): Promise<void> => {
  return request.post(`/idp/plans/${id}/trash`)
}

/** 从回收站恢复：同培养对象同期已建新计划时被后端阻断（40901） */
export const restoreIdpPlan = (id: number): Promise<void> => {
  return request.post(`/idp/plans/${id}/restore`)
}

/** 催办（F9）：推本人+上级，1 小时幂等（后端），前端按钮置灰 24h（本页记忆） */
export const urgeIdpPlan = (id: number, message?: string): Promise<void> => {
  return request.post(`/idp/plans/${id}/urge`, { message: message || null })
}

// ------------------------------------------------ 填写流转（接口 4~8 + 撤回/驳回）

/** 提交第一部分（接口 4）：仅上级，0→1 */
export const submitIdpPart1 = (id: number, data: IdpPart1Request): Promise<void> => {
  return request.post(`/idp/plans/${id}/part1`, data)
}

/** 我的填写页数据（接口 5）：互不可见，只返回自己的草稿 */
export const getIdpMyDraft = (id: number): Promise<IdpMyDraft> => {
  return request.get(`/idp/plans/${id}/draft`)
}

/** 提交发展计划草稿（接口 6）：双方齐自动进合并 */
export const submitIdpDraft = (id: number, data: IdpDraftRequest): Promise<void> => {
  return request.post(`/idp/plans/${id}/draft`, data)
}

/** 按能力项暂存（接口 6 附加，「保存本项」）：不校验必填、不推进状态；返回保存时间 */
export const cacheIdpDraftItem = (id: number, data: IdpDraftCacheRequest): Promise<string> => {
  return request.post(`/idp/plans/${id}/draft/cache`, data)
}

/** 就地保存已提交草稿的某能力项（2026-12-30）：合并前直接改自己的内容，写回正式快照 */
export const saveIdpDraftItem = (id: number, data: IdpDraftCacheRequest): Promise<string> => {
  return request.post(`/idp/plans/${id}/draft/save-item`, data)
}

/** 驳回（R9）：上级，2→1，理由必填 */
export const rejectIdpPlan = (id: number, reason: string): Promise<void> => {
  return request.post(`/idp/plans/${id}/reject`, { reason })
}

/** 合并页数据（接口 7）：双方草稿对比 + 终稿基底 */
export const getIdpMergeView = (id: number): Promise<IdpMergeView> => {
  return request.get(`/idp/plans/${id}/drafts`)
}

/** 提交合并终稿（接口 8）：生成明细 + 区间①批次，2→3 */
export const mergeIdpPlan = (id: number, data: IdpMergeRequest): Promise<void> => {
  return request.post(`/idp/plans/${id}/merge`, data)
}

// ------------------------------------------------ 复盘/评价（接口 11~14）

/**
 * 复盘记录（接口 11）：按区间分组，含责任人评价。
 * maskSelf=1 → 「我的发展」口径：本人视角责任人脱敏（责任人N）；不传 → 菜单等其它入口，本人也看真名。
 */
export const getIdpReviews = (id: number, maskSelf?: boolean): Promise<IdpReviewsView> => {
  return request.get(`/idp/plans/${id}/reviews`, { params: maskSelf ? { maskSelf: 1 } : undefined })
}

/** 归档总览（2026-12-17）：仅已结束（状态 4）计划可读；承诺/结果/过程/收尾四层一次读出 */
export const getIdpArchive = (id: number): Promise<IdpArchiveView> => {
  return request.get(`/idp/plans/${id}/archive`)
}

/** 复盘填写页数据（接口 12 前置）：不传 periodId 返回当前复盘节点（日期+状态实时算） */
export const getIdpReviewFill = (planId: number, periodId?: number): Promise<IdpReviewFillView> => {
  return request.get(`/idp/plans/${planId}/reviews/fill`, { params: { periodId } })
}

/** 提交区间复盘（接口 12）：任意未复盘区间可提交，提交时落逾期判定 + 总进度 +1/N */
export const submitIdpReview = (
  planId: number,
  data: IdpSelfReviewRequest,
): Promise<void> => {
  return request.post(`/idp/plans/${planId}/reviews`, data)
}

/** 我负责的任务（接口 13）：跨计划按 owner_ids 路由 */
export const listIdpResponsibleTasks = (): Promise<IdpResponsibleTaskRow[]> => {
  return request.get('/idp/responsible/tasks')
}

/** 责任人区间评价（接口 14）：按触发批次提交，整条不评=不调用 */
export const submitIdpResponsibleReview = (
  data: IdpResponsibleReviewRequest,
): Promise<void> => {
  return request.post('/idp/responsible/reviews', data)
}

/** 忽略评价待办（sql/84）：按人按批次持久，新触发仍会出新待办 */
export const ignoreIdpEvalTodo = (planId: number, triggerId: number): Promise<void> => {
  return request.post('/idp/responsible/reviews/ignore', { planId, triggerId })
}

// ------------------------------------------------ 选项（接口 15/16/17）

/** 能力项候选（接口 15）：按人员带出模型匹配；未配模型 items=空（手填） */
export const getIdpPaItems = (resourceId: number): Promise<IdpPaItemsResult> => {
  return request.get('/idp/options/pa-items', { params: { resourceId } })
}

/** 能力项等级候选（接口 16） */
export const getIdpItemLevels = (itemId: number): Promise<IdpLevelRow[]> => {
  return request.get('/idp/options/item-levels', { params: { itemId } })
}

/** 发起选人（接口 17）：部门 → 人员（泛微在岗） */
export const listIdpCandidates = (departmentId?: number): Promise<IdpCandidateRow[]> => {
  return request.get('/idp/options/candidates', { params: { departmentId } })
}

// ------------------------------------------------ 按计划取数（2026-12-19，填第一部分页用）
// 个人链路只跟人有关：这三个接口后端按计划所属维度查，不看浏览器当前维度

/** 按计划取能力项候选（口径同 GET /idp/options/pa-items） */
export const getIdpPaItemsForPlan = (planId: number): Promise<IdpPaItemsResult> => {
  return request.get(`/idp/options/plans/${planId}/pa-items`)
}

/** 按计划取岗位下拉（generic=true 只要全公司通用岗位） */
export const listIdpPostsForPlan = (
  planId: number,
  departmentId?: number,
  generic = false,
): Promise<PaPostVO[]> => {
  return request.get(`/idp/options/plans/${planId}/posts`, {
    params: { departmentId, generic },
  })
}

/** 按计划取岗位能力模型 */
export const getIdpPostModelForPlan = (planId: number, postId: number): Promise<PaModelVO> => {
  return request.get(`/idp/options/plans/${planId}/post-models/${postId}`)
}

// ------------------------------------------------ 个人工作台（我的发展页）

/** 个人工作台：待办（提醒镜像，办完消失）+ 我的计划 + 下属的计划，按登录人算 */
export const getIdpMyWorkspace = (): Promise<IdpMyWorkspace> => {
  return request.get('/idp/plans/my')
}

// ------------------------------------------------ 计划发起页（2026-12-22 新增）

/** 待发起人员列表（分页）：泛微新入职 + HR 勾选要培养；后端数据源未就绪前返回空分页 */
export const listIdpPlanInitiateCandidates = (params: {
  pageNum?: number
  pageSize?: number
}): Promise<Page<IdpPlanInitiateCandidateRow>> => {
  return request.get('/idp/plan-initiate/candidates', { params })
}
