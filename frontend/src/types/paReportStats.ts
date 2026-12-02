/**
 * 看板（2026-12-02，原名「测评报表」）：维度 × 当前激活年度下的等级分布。
 *
 * 与 {@link PaReportListItem} 的区别：那是一行一份报告（人级），这里是聚合结果（群级）。
 * 两种视图的数据形状完全不同，所以是另一组类型，不是给报告行加字段。
 */

/** 一个等级的人数 */
export interface PaBandCount {
  name: string
  count: number
}

/** 一个部门 × 各等级的人数 */
export interface PaDeptRow {
  deptId: number | null
  deptName: string
  /** 与 {@link PaReportStats.bands} 同序同长，缺的等级是 0 而不是缺项 */
  counts: number[]
  total: number
}

export interface PaReportStats {
  dimensionId: number
  dimensionName: string | null
  /** 当前激活年度；该维度还没激活年度时为 null */
  year: number | null
  /** 参与统计的报告数（= 各等级人数之和） */
  total: number
  bands: PaBandCount[]
  /** mode=band 时是空数组 */
  rows: PaDeptRow[]
}

/** 报表的两种视图：等级总览 / 部门明细 */
export type PaReportStatsMode = 'band' | 'dept'
