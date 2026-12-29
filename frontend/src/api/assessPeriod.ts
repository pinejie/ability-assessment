import request from '@/utils/request'
import type { PeriodItem } from '@/types/common'

/** 年度列表 */
export const listPeriods = (): Promise<PeriodItem[]> => request.get('/assess/periods')

/** 新增年度（默认进行中）。2026-12-01 起不再判写权，登录即可用 */
export const createPeriod = (year: number): Promise<void> =>
  request.post('/assess/periods', null, { params: { year } })

/** 设置年度状态：0 进行中 1 已关闭 */
export const changePeriodStatus = (id: number, status: number): Promise<void> =>
  request.put(`/assess/periods/${id}/status`, null, { params: { status } })

/** 自动催办开关：1 开 0 关（打开后每日定时催办该年度未提交的评价人） */
export const changePeriodAutoRemind = (id: number, autoRemind: number): Promise<void> =>
  request.put(`/assess/periods/${id}/auto-remind`, null, { params: { autoRemind } })
