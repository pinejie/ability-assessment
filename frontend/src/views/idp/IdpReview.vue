<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-review" v-if="fill">
      <div class="idp-review-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-review-title">区间复盘</h1>
        <p class="idp-review-sub">
          区间{{ fill.periodNo }} · {{ fill.periodStart }} ~ {{ fill.periodEnd }}
          <template v-if="fill.reviewDeadline">（截止 {{ fill.reviewDeadline }}）</template>
        </p>
      </div>

      <!-- 已提交：只读回执 -->
      <el-result
        v-if="fill.submitted"
        icon="success"
        title="本区间复盘已提交"
        sub-title="提交后本区间不能改；未完成的任务保留在当前任务集，下个区间复盘继续跟进。"
      >
        <template #extra>
          <el-button @click="router.replace(`/idp/plans/${planId}?maskSelf=1`)">返回详情</el-button>
        </template>
      </el-result>

      <!-- 填写态（2026-12-21 用户定，列表版式对齐发展计划表）：
           能力项（同能力项合并）| 类别（彩色）| 具体行动/学习内容（带序号多行）| 复盘（必填）| 状态（必填，默认进行中） -->
      <template v-else>
        <p class="idp-review-tip">
          复盘、状态必填；状态只填「完成 / 进行中」两态（默认进行中）；逾期与否由系统按计划完成日期自动判定。
        </p>
        <el-table
          :data="taskRows"
          border
          stripe
          class="idp-review-table"
          :span-method="spanMethod"
          :cell-class-name="cellClass"
        >
          <el-table-column label="能力项" width="110" class-name="col-mid">
            <template #default="{ row }">
              <span class="idp-review-item-name">{{ row.itemName }}</span>
            </template>
          </el-table-column>
          <el-table-column label="类别" width="120" class-name="col-mid">
            <template #default="{ row }">
              <span class="idp-review-cat" :class="`is-cat-${row.category}`">
                {{ CAT_NAMES[row.category] }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="具体行动/学习内容" min-width="300">
            <template #default="{ row }">
              <div
                v-for="(line, li) in contentLines(row.content)"
                :key="li"
                class="idp-review-content-line"
              >
                <span class="idp-review-content-idx">{{ li + 1 }}.</span>
                <span class="idp-review-content-text">{{ line }}</span>
              </div>
              <span v-if="!contentLines(row.content).length">—</span>
            </template>
          </el-table-column>
          <el-table-column label="复盘（必填）" min-width="220">
            <template #default="{ row }">
              <el-input
                v-model="rows[row.taskId].comment"
                type="textarea"
                :autosize="{ minRows: 1, maxRows: 4 }"
                maxlength="500"
                placeholder="复盘说明：进展 / 延期原因等"
                :class="{ 'is-missing': isMissing(row.taskId) }"
                @input="clearMissing(row.taskId)"
              />
            </template>
          </el-table-column>
          <el-table-column label="状态（必填）" width="130" class-name="col-mid">
            <template #default="{ row }">
              <el-select v-model="rows[row.taskId].result" style="width: 100px" size="small">
                <el-option label="进行中" :value="0" />
                <el-option label="完成" :value="1" />
              </el-select>
            </template>
          </el-table-column>
        </el-table>

        <div class="idp-review-content-field">
          <span class="idp-review-content-label">整体总结（可选）</span>
          <el-input v-model="content" type="textarea" :rows="3" maxlength="500" />
        </div>

        <div class="idp-review-actions">
          <el-button type="primary" :loading="submitting" @click="submit">提交复盘</el-button>
          <span class="idp-review-note">
            提交后总进度 +1/N；未完成任务保留在当前任务集，下个区间复盘继续跟进。
          </span>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 本人区间复盘填写页（F6，接口 12 前置 + 12）。
 * 落点 = S1 推送链接 /idp/reviews/{planId}（不传 periodId → 当前复盘节点）；
 * 详情页/进度监控里点某个未复盘区间带 ?periodId= 精确补填。
 * 末区间提交时若有逾期未复盘的区间，先弹窗提示（可无视继续提交）。
 * 2026-12-21 用户定：PC 改表格列表版式（对齐发展计划表）——能力项/类别/具体行动/学习内容/复盘/状态；
 * 复盘（comment）与状态（result）必填，状态默认进行中。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import { getIdpReviewFill, getIdpReviews, submitIdpReview } from '@/api/idp'
import type { IdpReviewFillView, IdpReviewTaskRow } from '@/types/idp'

const CAT_NAMES: Record<number, string> = { 1: '在岗历练', 2: '他人辅导', 3: '课堂学习' }

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.planId))
/** 指定区间（详情页点某个未复盘区间补填）；空 = 当前复盘节点 */
const periodIdParam = computed(() => {
  const v = Number(route.query.periodId)
  return Number.isFinite(v) && v > 0 ? v : undefined
})

const loading = ref(false)
const fill = ref<IdpReviewFillView | null>(null)
const rows = reactive<Record<number, { result: 0 | 1; comment?: string }>>({})
const content = ref('')
const submitting = ref(false)
/** 复盘说明未填的任务（提交校验标红） */
const missing = ref<Set<number>>(new Set())

const load = async () => {
  loading.value = true
  try {
    const v = await getIdpReviewFill(planId.value, periodIdParam.value)
    fill.value = v
    for (const t of v.tasks) {
      // 状态默认进行中（2026-12-21 用户定：状态必填、默认进行中）
      rows[t.taskId] = { result: 0, comment: undefined }
    }
    missing.value = new Set()
  } finally {
    loading.value = false
  }
}

onMounted(load)

/** 具体行动/学习内容按换行拆行（带序号显示，与详情页明细同口径） */
const contentLines = (content?: string): string[] =>
  (content ?? '').split('\n').map(s => s.trim()).filter(Boolean)

/**
 * 表格行（能力项顺序按首次出现；同能力项下按类别 在岗历练 → 他人辅导 → 课堂学习）：
 * 同能力项连续排列，才能按连续段合并「能力项」单元格。
 */
const taskRows = computed<IdpReviewTaskRow[]>(() => {
  const tasks = fill.value?.tasks ?? []
  const itemOrder = new Map<string, number>()
  for (const t of tasks) {
    if (!itemOrder.has(t.itemName)) itemOrder.set(t.itemName, itemOrder.size)
  }
  return [...tasks].sort((a, b) => {
    const oa = itemOrder.get(a.itemName) ?? 0
    const ob = itemOrder.get(b.itemName) ?? 0
    if (oa !== ob) return oa - ob
    return Number(a.category) - Number(b.category)
  })
})

/** 同能力项连续段（能力项列合并）：itemName → [起始下标, 跨度] */
const itemSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = taskRows.value
  let i = 0
  while (i < list.length) {
    const name = list[i].itemName
    let j = i + 1
    while (j < list.length && list[j].itemName === name) j++
    spans.set(name, [i, j - i])
    i = j
  }
  return spans
})

/** el-table 合并单元格：能力项（列0）同能力项合并，其余不合并 */
const spanMethod = ({ rowIndex, columnIndex }: { rowIndex: number; columnIndex: number }) => {
  if (columnIndex !== 0) return [1, 1]
  const row = taskRows.value[rowIndex]
  if (!row) return [1, 1]
  const span = itemSpans.value.get(row.itemName)
  if (!span) return [1, 1]
  const [start, count] = span
  if (rowIndex === start) return [count, 1]
  return [0, 0]
}

/** 前两列（能力项/类别）不参与隔行底色（与发展计划表同口径） */
const cellClass = ({ columnIndex }: { columnIndex: number }) =>
  columnIndex < 2 ? 'col-plain' : ''

const isMissing = (taskId: number) =>
  missing.value.has(taskId) && !(rows[taskId]?.comment ?? '').trim()

const clearMissing = (taskId: number) => {
  if (!missing.value.has(taskId)) return
  const next = new Set(missing.value)
  next.delete(taskId)
  missing.value = next
}

/** 末区间提交前：有逾期未复盘的区间 → 弹窗提示（允许无视继续提交） */
const confirmOverdueDebt = async (): Promise<boolean> => {
  if (!fill.value) return false
  try {
    const reviews = await getIdpReviews(planId.value)
    const isLast = reviews.periods.every(p => p.periodNo <= fill.value!.periodNo)
    if (!isLast) return true
    const debt = reviews.periods.filter(
      p => p.status === 0 && p.periodId !== fill.value!.periodId && p.overdue === 1,
    )
    if (!debt.length) return true
    const names = debt.map(p => `区间${p.periodNo}`).join('、')
    await ElMessageBox.confirm(
      `${names} 已过复盘截止日但还没提交复盘，先补上再提交本区间更好；也可以无视直接提交本区间（逾期状态各自落账）。`,
      '还有逾期的复盘未提交',
      { confirmButtonText: '直接提交本区间', cancelButtonText: '先不提交', type: 'warning' },
    )
    return true
  } catch {
    return false // 弹窗被取消 → 不提交
  }
}

/** 提交前校验（2026-12-21 用户定）：复盘说明必填、状态必填（默认进行中） */
const validate = (): boolean => {
  if (!fill.value) return false
  const bad = new Set<number>()
  let firstLabel = ''
  for (const t of fill.value.tasks) {
    const r = rows[t.taskId]
    if (!r || !(r.comment ?? '').trim()) {
      bad.add(t.taskId)
      if (!firstLabel) firstLabel = `${t.itemName}（${CAT_NAMES[t.category] ?? ''}）复盘说明未填`
    }
    if (r && (r.result === undefined || r.result === null)) {
      r.result = 0
    }
  }
  missing.value = bad
  if (bad.size) {
    ElMessage.warning(firstLabel || '请填写每一条任务的复盘说明')
    return false
  }
  return true
}

const submit = async () => {
  if (!fill.value) return
  if (!validate()) return
  submitting.value = true
  try {
    if (!(await confirmOverdueDebt())) return
    await submitIdpReview(planId.value, {
      periodId: fill.value.periodId,
      content: content.value || undefined,
      items: fill.value.tasks.map(t => ({
        taskId: t.taskId,
        result: rows[t.taskId].result,
        comment: (rows[t.taskId].comment ?? '').trim(),
      })),
    })
    ElMessage.success('复盘已提交')
    // 提交后统一回「我的发展」（待办所在地），用户定稿 2026-12-18
    router.replace('/idp/my')
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
/* 2026-12-19 挂进 IdpLayout：外层已有 24px 页边距，这里不再补内边距；
   左右缩进与「待办」首页一致（铺满内容区，不再居中限宽） */
.idp-review {
  width: 100%;
  padding: 0 0 40px;
  box-sizing: border-box;
}
.idp-review-head {
  margin-bottom: 12px;
}
.idp-review-title {
  font-size: 20px;
  font-weight: 600;
  margin: 8px 0 4px;
}
.idp-review-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0;
}
.idp-review-tip {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
  padding: 8px 12px;
  margin: 0 0 12px;
}
/* 列表版式对齐发展计划表（2026-12-21 用户定） */
.idp-review-table :deep(.el-table__cell) {
  vertical-align: top;
}
.idp-review-table :deep(td.col-mid),
.idp-review-table :deep(td.col-mid .cell) {
  vertical-align: middle;
  text-align: left;
}
.idp-review-table :deep(.el-table__cell) .cell {
  word-break: break-word;
}
/* 相邻行底色区分：斑马纹浅蓝 #e8f1fc；前两列（col-plain）不参与隔行底色，固定白底；
   鼠标悬浮不变色（同时把 Element 的 hover 底色变量置为透明） */
.idp-review-table {
  --el-table-row-hover-bg-color: transparent;
}
.idp-review-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell:not(.col-plain)) {
  background: #e8f1fc;
}
.idp-review-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell.col-plain) {
  background: #ffffff;
}
/* 内容完整显示：允许换行，不省略 */
.idp-review-table :deep(.el-table__cell .cell) {
  overflow: visible;
  text-overflow: clip;
  white-space: normal;
}
.idp-review-item-name {
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-review-cat {
  display: inline-block;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 4px;
  white-space: nowrap;
}
.idp-review-cat.is-cat-1 {
  color: #1d4ed8;
  background: #e8f1ff;
}
.idp-review-cat.is-cat-2 {
  color: #008c1e;
  background: #e8ffea;
}
.idp-review-cat.is-cat-3 {
  color: #d25f00;
  background: #fff7e8;
}
.idp-review-content-line {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-bottom: 4px;
}
.idp-review-content-line:last-child {
  margin-bottom: 0;
}
.idp-review-content-idx {
  flex-shrink: 0;
  min-width: 16px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: nowrap;
}
.idp-review-content-text {
  flex: 1;
  min-width: 0;
  white-space: pre-wrap;
  word-break: break-word;
}
/* 复盘说明未填：内描边红框，填上即灭 */
.idp-review-table :deep(.el-textarea.is-missing .el-textarea__inner) {
  box-shadow: 0 0 0 1px #f56c6c inset;
}
.idp-review-content-field {
  margin-top: 12px;
}
.idp-review-content-label {
  display: block;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin-bottom: 6px;
}
.idp-review-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}
.idp-review-note {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
</style>