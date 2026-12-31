<template>
  <!-- 发展计划/终稿明细表（2026-12-21 抽出共用）：
       详情页「发展计划」tab 与进度监控「合并生效 → 终稿」tab 共用同一张表。
       版式对齐新版发展计划填写表格；区别是能力项/当前等级/目标等级三列同能力项合并单元格；
       类别按类别着色；内容带序号多行显示；内容与衡量标准完整显示可换行不省略 -->
  <el-table
    :data="rows"
    border
    stripe
    class="idp-plan-table"
    :span-method="planSpanMethod"
    :cell-class-name="planCellClass"
  >
    <el-table-column label="能力项" width="110" class-name="col-mid">
      <template #default="{ row }">
        <span class="idp-plan-item-name">{{ row.itemName }}</span>
      </template>
    </el-table-column>
    <el-table-column label="当前等级" width="100" class-name="col-mid">
      <template #default="{ row }">
        <span class="idp-plan-level">{{ itemInfoOf(row).currentLevelName || '暂无' }}</span>
      </template>
    </el-table-column>
    <el-table-column label="目标等级" width="100" class-name="col-mid">
      <template #default="{ row }">
        <span class="idp-plan-level is-target">{{ itemInfoOf(row).targetLevelName || '—' }}</span>
      </template>
    </el-table-column>
    <el-table-column label="721类型" width="130" class-name="col-mid">
      <template #default="{ row }">
        <span class="idp-plan-cat" :class="`is-cat-${row.category}`">
          {{ CAT_NAMES[catOf(row.category)] }}
        </span>
      </template>
    </el-table-column>
    <!-- 四个内容列均可选插槽化（2026-12-30 双方填写节点两 tab 复用本表）：
         不传插槽 = 原样只读渲染（详情页/终稿 tab 不受影响）；传了 = 调用方自定义（就地编辑） -->
    <!-- 列宽（2026-12-30 用户定）：与填写页 IdpFillTable 逐列一致——同一份内容在编辑/只读两视图列宽相同，切换不跳动 -->
    <el-table-column label="具体行动/学习内容" min-width="280">
      <template #default="{ row }">
        <slot name="content" :row="row">
          <div class="idp-plan-wrap">{{ row.content || '—' }}</div>
        </slot>
      </template>
    </el-table-column>
    <el-table-column label="衡量标准" min-width="180">
      <template #default="{ row }">
        <slot name="measure" :row="row">
          <div class="idp-plan-wrap">{{ row.measure || '—' }}</div>
        </slot>
      </template>
    </el-table-column>
    <el-table-column label="责任人" width="180" class-name="col-mid">
      <template #default="{ row }">
        <slot name="owners" :row="row">
          <div class="idp-plan-wrap">{{ ownerNames(row) }}</div>
        </slot>
      </template>
    </el-table-column>
    <el-table-column label="计划完成时间" width="160" class-name="col-mid">
      <template #default="{ row }">
        <slot name="dueDate" :row="row">{{ row.dueDate || '—' }}</slot>
      </template>
    </el-table-column>
    <el-table-column v-if="showFinishDate" label="实际完成时间" width="105" class-name="col-mid">
      <template #default="{ row }">{{ row.finishDate || '—' }}</template>
    </el-table-column>
    <el-table-column v-if="showStatus" label="状态" width="100" class-name="col-mid">
      <template #default="{ row }">
        <span class="idp-plan-status" :class="detailStatusCls(row.status)">{{ detailStatusName(row.status) }}</span>
      </template>
    </el-table-column>
  </el-table>
</template>

<script setup lang="ts">
/**
 * 终稿明细表（2026-12-21 从 IdpPlanDetailBody 抽出共用）：
 * 只显示终稿内容（adopted=0 的「不采用」行不展示——不采用的不是计划内容）；
 * 排序 = 能力项（跟随第一部分能力项顺序）→ 类别（在岗历练→他人辅导→课堂学习）→ 内容（按文字）→ 原 sort；
 * 同能力项的行必须连续，表格按连续段合并 能力项/当前等级/目标等级 三列单元格；
 * 当前等级/目标等级挂在计划的能力项上（明细行只带 itemId），按 itemId 取。
 */
import { computed } from 'vue'
import type { IdpDetailRow, IdpPlanItemRow } from '@/types/idp'

const props = withDefaults(defineProps<{
  /** 终稿明细（含 adopted=0 行，组件内过滤） */
  details: IdpDetailRow[]
  /** 计划能力项（取当前等级/目标等级） */
  planItems?: IdpPlanItemRow[]
  /** 是否显示「状态」列（2026-12-21 用户定：进度监控「终稿」tab 不显示，详情页「发展计划」显示） */
  showStatus?: boolean
  /** 是否显示「实际完成时间」列（同状态列：终稿 tab 不显示，详情页「发展计划」显示） */
  showFinishDate?: boolean
}>(), {
  planItems: () => [],
  showStatus: true,
  showFinishDate: true,
})

const CAT_NAMES: Record<string, string> = {
  A: '在岗历练',
  B: '他人辅导',
  C: '课堂学习',
}

const TASK_STATUS: Record<number, { name: string; cls: string }> = {
  0: { name: '进行中', cls: 'is-blue' },
  1: { name: '已完成', cls: 'is-green' },
  2: { name: '已逾期', cls: 'is-orange' },
  3: { name: '逾期完成', cls: 'is-ink' },
}

/** 类别排序：1 在岗历练 → 2 他人辅导 → 3 课堂学习 */
const CAT_ORDER: Record<number, number> = { 1: 0, 2: 1, 3: 2 }

/** category 数字 → A/B/C 大类字母（1 在岗历练 / 2 他人辅导 / 3 课堂学习） */
const catOf = (c?: number) => ({ 1: 'A', 2: 'B', 3: 'C' })[c ?? 1] ?? 'A'

/** 责任人姓名拼接 */
const ownerNames = (row: IdpDetailRow) => row.owners?.map(o => o.name).join('、') || '—'

/** 能力项级信息（当前等级/目标等级挂在计划的能力项上，明细行只带 itemId） */
const itemInfoOf = (row: IdpDetailRow): { currentLevelName?: string; targetLevelName?: string } =>
  props.planItems?.find(p => p.itemId === row.itemId) ?? {}

const rows = computed(() => {
  const list = (props.details ?? []).filter(d => d.adopted !== 0)
  const itemOrder = new Map<number, number>()
  props.planItems?.forEach((p, i) => itemOrder.set(p.itemId, i))
  list.sort((a, b) => {
    const orderA = itemOrder.get(a.itemId) ?? 1e9
    const orderB = itemOrder.get(b.itemId) ?? 1e9
    if (orderA !== orderB) return orderA - orderB
    const itemA = String(a.itemName ?? '').localeCompare(String(b.itemName ?? ''), 'zh-Hans-CN')
    if (itemA !== 0) return itemA
    const catA = CAT_ORDER[Number(a.category)] ?? 9
    const catB = CAT_ORDER[Number(b.category)] ?? 9
    if (catA !== catB) return catA - catB
    const contentA = String(a.content ?? '').localeCompare(String(b.content ?? ''), 'zh-Hans-CN')
    if (contentA !== 0) return contentA
    return (a.sort ?? 0) - (b.sort ?? 0)
  })
  return list
})

/** 同能力项连续段（能力项/当前等级/目标等级三列合并单元格用）：itemId → [起始下标, 跨度] */
const itemSpans = computed(() => {
  const spans = new Map<number, [number, number]>()
  const list = rows.value
  let i = 0
  while (i < list.length) {
    const itemId = list[i].itemId
    let j = i + 1
    while (j < list.length && list[j].itemId === itemId) j++
    spans.set(itemId, [i, j - i])
    i = j
  }
  return spans
})

/** 同能力项同类别连续段（721类型列合并用，规则同填写页）：`${itemId}|${category}` → [起始下标, 跨度] */
const catSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = rows.value
  let i = 0
  while (i < list.length) {
    const key = `${list[i].itemId}|${list[i].category}`
    let j = i + 1
    while (j < list.length && `${list[j].itemId}|${list[j].category}` === key) j++
    spans.set(key, [i, j - i])
    i = j
  }
  return spans
})

/** 前四列（能力项/当前等级/目标等级/721类型）不参与隔行底色（2026-12-21 用户定） */
const planCellClass = ({ columnIndex }: { columnIndex: number }) =>
  columnIndex < 4 ? 'col-plain' : ''

/** el-table 合并单元格：能力项(列0)/当前等级(列1)/目标等级(列2) 同能力项合并；
 *  721类型(列3) 按同能力项+同类别合并（2026-12-30 用户定，对齐填写页） */
const planSpanMethod = ({ rowIndex, columnIndex }: { rowIndex: number; columnIndex: number }) => {
  const row = rows.value[rowIndex]
  if (!row) return [1, 1]
  if (columnIndex === 3) {
    const span = catSpans.value.get(`${row.itemId}|${row.category}`)
    if (!span) return [1, 1]
    const [start, count] = span
    return rowIndex === start ? [count, 1] : [0, 0]
  }
  if (columnIndex !== 0 && columnIndex !== 1 && columnIndex !== 2) return [1, 1]
  const span = itemSpans.value.get(row.itemId)
  if (!span) return [1, 1]
  const [start, count] = span
  if (rowIndex === start) return [count, 1]
  return [0, 0]
}

const detailStatusName = (s?: number) => TASK_STATUS[s ?? 0]?.name ?? '—'
const detailStatusCls = (s?: number) => TASK_STATUS[s ?? 0]?.cls ?? 'is-blue'
</script>

<style scoped>
/* 发展计划：列表展示（2026-12-21 对齐新版填写表格版式） */
/* 表头（2026-12-25 用户定）：四向居中、单行不折行、去内边距 */
.idp-plan-table :deep(th.el-table__cell) {
  text-align: center;
  vertical-align: middle;
}
.idp-plan-table :deep(th.el-table__cell .cell) {
  padding: 0;
  white-space: nowrap;
}
.idp-plan-table :deep(.el-table__cell) {
  vertical-align: top;
}
.idp-plan-table :deep(td.col-mid),
.idp-plan-table :deep(td.col-mid .cell) {
  vertical-align: middle;
  text-align: left;
}
.idp-plan-table :deep(.el-table__cell) .cell {
  word-break: break-word;
}
/* 相邻行底色区分（2026-12-21 用户定，对齐新版填写表格）：斑马纹改浅蓝 #e8f1fc，
   与默认灰白 #fafafa 区分更明显；前四列（col-plain）不参与隔行底色，固定白底；
   鼠标悬浮不变色（2026-12-21 用户定）：把 Element 的 hover 底色变量置为透明，
   隔行行的浅蓝由下方规则（更高优先级）保住 */
.idp-plan-table {
  --el-table-row-hover-bg-color: transparent;
}
/* 721类型列右边界加重（2026-12-31 用户定，对齐填写页）：第 4 列右侧竖线加粗加深 */
.idp-plan-table :deep(th.el-table__cell:nth-child(4)),
.idp-plan-table :deep(td.el-table__cell:nth-child(4)) {
  border-right: 2px solid #8a93a6;
}
.idp-plan-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell:not(.col-plain)) {
  background: #e8f1fc;
}
.idp-plan-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell.col-plain) {
  background: #ffffff;
}
/* 内容与衡量标准完整显示：允许换行，不省略 */
.idp-plan-table :deep(.el-table__cell .cell) {
  overflow: visible;
  text-overflow: clip;
  white-space: normal;
}
.idp-plan-item-name {
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-plan-cat {
  display: inline-block;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 4px;
  white-space: nowrap;
}
.idp-plan-cat.is-cat-1 {
  color: #1d4ed8;
  background: #e8f1ff;
}
.idp-plan-cat.is-cat-2 {
  color: #008c1e;
  background: #e8ffea;
}
.idp-plan-cat.is-cat-3 {
  color: #d25f00;
  background: #fff7e8;
}
.idp-plan-level {
  font-size: 12px;
  color: #4e5969;
}
.idp-plan-level.is-target {
  color: var(--color-primary, #2563eb);
}
.idp-plan-wrap {
  white-space: pre-wrap;
  word-break: break-word;
}
.idp-plan-status.is-blue { color: var(--color-primary, #2563eb); }
.idp-plan-status.is-green { color: var(--color-success, #00b42a); }
.idp-plan-status.is-orange { color: var(--color-warning, #ff7d00); }
.idp-plan-status.is-ink { color: var(--color-text, #1d2129); }
</style>