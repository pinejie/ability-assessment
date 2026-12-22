<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-evalfill">
      <div class="idp-evalfill-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-evalfill-title">评价任务进展</h1>
        <p v-if="head" class="idp-evalfill-sub">
          {{ head.planName }} · 培养对象 {{ head.resourceName }}
          · {{ head.modeLabel }}（{{ head.periodStart }} ~ {{ head.periodEnd }}）
        </p>
      </div>

      <template v-if="tasks.length">
        <p class="idp-evalfill-tip">
          逐条给出文字评价（可只评部分，不评的留空）；整条不评=不提交。提交后不可修改。
        </p>

        <!-- 列表版式（2026-12-21 用户定，对齐复盘页表格）：
             能力项（同能力项合并）| 类别（彩色）| 具体行动/学习内容（带序号多行）| 评价 | 状态 -->
        <el-table
          :data="sortedTasks"
          border
          stripe
          row-key="taskId"
          class="idp-evalfill-table"
          :span-method="spanMethod"
          :cell-class-name="cellClass"
        >
          <el-table-column label="能力项" width="110" class-name="col-mid">
            <template #default="{ row }">
              <span class="idp-evalfill-item-name">{{ row.itemName }}</span>
            </template>
          </el-table-column>
          <el-table-column label="类别" width="120" class-name="col-mid">
            <template #default="{ row }">
              <span class="idp-evalfill-cat" :class="`is-cat-${row.category}`">
                {{ catName(row.category) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="具体行动/学习内容" min-width="300">
            <template #default="{ row }">
              <div
                v-for="(line, li) in contentLines(row.content)"
                :key="li"
                class="idp-evalfill-content-line"
              >
                <span class="idp-evalfill-content-idx">{{ li + 1 }}.</span>
                <span class="idp-evalfill-content-text">{{ line }}</span>
              </div>
              <span v-if="!contentLines(row.content).length">—</span>
            </template>
          </el-table-column>
          <el-table-column label="评价" min-width="220">
            <template #default="{ row }">
              <!-- 已评只读：展示本人当时的评语，不可再改 -->
              <div v-if="row.evaluated" class="idp-evalfill-readonly">
                {{ row.myComment || '（无文字评语）' }}
              </div>
              <el-input
                v-else v-model="comments[row.taskId]" type="textarea"
                :autosize="{ minRows: 1, maxRows: 4 }" maxlength="500"
                placeholder="评价反馈（可选，如「里程碑按期达成 / 建议补充数据核查环节」）"
              />
            </template>
          </el-table-column>
          <el-table-column label="状态" width="120" class-name="col-mid">
            <template #default="{ row }">
              <span class="idp-evalfill-status">{{ statusName(row.status) }}</span>
            </template>
          </el-table-column>
        </el-table>

        <div class="idp-evalfill-actions">
          <el-button
            v-if="pendingCount" type="primary" size="large" :loading="submitting"
            @click="submit"
          >提交评价（{{ pendingCount }} 条待评）</el-button>
          <span v-else class="idp-evalfill-all">本批次任务已全部评价。</span>
        </div>
      </template>

      <el-empty v-else-if="!loading" description="该评价批次没有您的任务，或批次已不存在。" />
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 责任人评价批次填写页（PC 版，对齐移动 M5）：
 *   /idp/responsible/:planId/:triggerId —— 一批一页，任务逐条平铺直接填，一次整批提交。
 * 落点 = 我的发展待办（type 5 带 triggerId）/ 评价批次推送 /「待评价」列表页「去评价」。
 * 已评任务只读展示本人评语（提交后不可改，2026-12-17 定稿）。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import { listIdpResponsibleTasks, submitIdpResponsibleReview } from '@/api/idp'
import type { IdpResponsibleTaskRow } from '@/types/idp'

const STATUS: Record<number, string> = {
  0: '进行中', 1: '已完成', 2: '已逾期', 3: '逾期完成',
}
const CATS: Record<number, string> = { 1: '在岗历练', 2: '他人辅导', 3: '课堂学习' }

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.planId))
const triggerId = computed(() => Number(route.params.triggerId))

const loading = ref(true)
const tasks = ref<IdpResponsibleTaskRow[]>([])
const comments = reactive<Record<number, string>>({})
const submitting = ref(false)

const head = computed(() => {
  const t = tasks.value[0]
  if (!t) return null
  return {
    planName: t.planName,
    resourceName: t.resourceName,
    modeLabel: t.evalMode === 2 ? '计划已结束' : `区间${t.periodNo}`,
    periodStart: t.periodStart,
    periodEnd: t.periodEnd,
  }
})

const pendingCount = computed(() => tasks.value.filter(t => !t.evaluated).length)

const catName = (c: number) => CATS[c] ?? '—'
const statusName = (s: number) => STATUS[s] ?? '—'

/** 具体行动/学习内容按换行拆行（带序号显示，与复盘页同口径） */
const contentLines = (content?: string): string[] =>
  (content ?? '').split('\n').map(s => s.trim()).filter(Boolean)

/** 排序同复盘页：能力项按首次出现顺序，同能力项下按类别 在岗历练 → 他人辅导 → 课堂学习 */
const sortedTasks = computed<IdpResponsibleTaskRow[]>(() => {
  const itemOrder = new Map<string, number>()
  for (const t of tasks.value) if (!itemOrder.has(t.itemName)) itemOrder.set(t.itemName, itemOrder.size)
  return [...tasks.value].sort((a, b) => {
    const oa = itemOrder.get(a.itemName) ?? 0
    const ob = itemOrder.get(b.itemName) ?? 0
    if (oa !== ob) return oa - ob
    return Number(a.category) - Number(b.category)
  })
})

/** 同能力项连续段（能力项列合并）：itemName → [起始下标, 跨度] */
const itemSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = sortedTasks.value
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
  const row = sortedTasks.value[rowIndex]
  if (!row) return [1, 1]
  const span = itemSpans.value.get(row.itemName)
  if (!span) return [1, 1]
  const [start, count] = span
  if (rowIndex === start) return [count, 1]
  return [0, 0]
}

/** 前两列（能力项/类别）不参与隔行底色（与复盘页同口径） */
const cellClass = ({ columnIndex }: { columnIndex: number }) =>
  columnIndex < 2 ? 'col-plain' : ''

const load = async () => {
  loading.value = true
  try {
    const all = await listIdpResponsibleTasks()
    tasks.value = all.filter(t => t.planId === planId.value && t.triggerId === triggerId.value)
    for (const t of tasks.value) if (!t.evaluated) comments[t.taskId] = ''
  } catch {
    tasks.value = []
  } finally {
    loading.value = false
  }
}

onMounted(load)

const submit = async () => {
  const items = tasks.value
    .filter(t => (comments[t.taskId] || '').trim())
    .map(t => ({ taskId: t.taskId, comment: (comments[t.taskId] || '').trim() }))
  if (!items.length) {
    ElMessage.warning('请至少填写一条评价（整条不评=不提交）')
    return
  }
  submitting.value = true
  try {
    await submitIdpResponsibleReview({
      planId: planId.value, triggerId: triggerId.value, items,
    })
    ElMessage.success('评价已提交')
    // 评完直接回「我的发展」：中间列表页不再留在流程里
    await router.replace('/idp/my')
    window.scrollTo(0, 0)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
/* 2026-12-19 挂进 IdpLayout：外层已有 24px 页边距，这里不再补内边距；
   左右缩进与「待办」首页一致（铺满内容区，不再居中限宽） */
.idp-evalfill {
  width: 100%;
  padding: 0 0 40px;
  box-sizing: border-box;
}
.idp-evalfill-head {
  margin-bottom: 14px;
}
.idp-evalfill-title {
  font-size: 20px;
  font-weight: 600;
  margin: 8px 0 4px;
}
.idp-evalfill-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0;
}
.idp-evalfill-tip {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
  padding: 8px 12px;
  margin: 0 0 10px;
}
/* 列表版式对齐复盘页表格（2026-12-21 用户定） */
.idp-evalfill-table :deep(.el-table__cell) {
  vertical-align: top;
}
.idp-evalfill-table :deep(td.col-mid),
.idp-evalfill-table :deep(td.col-mid .cell) {
  vertical-align: middle;
  text-align: left;
}
.idp-evalfill-table :deep(.el-table__cell) .cell {
  word-break: break-word;
}
/* 相邻行底色区分：斑马纹浅蓝 #e8f1fc；前两列（col-plain）不参与隔行底色，固定白底；
   鼠标悬浮不变色 */
.idp-evalfill-table {
  --el-table-row-hover-bg-color: transparent;
}
.idp-evalfill-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell:not(.col-plain)) {
  background: #e8f1fc;
}
.idp-evalfill-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell.col-plain) {
  background: #ffffff;
}
.idp-evalfill-table :deep(.el-table__cell .cell) {
  overflow: visible;
  text-overflow: clip;
  white-space: normal;
}
.idp-evalfill-item-name {
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-evalfill-cat {
  display: inline-block;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 4px;
  white-space: nowrap;
}
.idp-evalfill-cat.is-cat-1 {
  color: #1d4ed8;
  background: #e8f1ff;
}
.idp-evalfill-cat.is-cat-2 {
  color: #008c1e;
  background: #e8ffea;
}
.idp-evalfill-cat.is-cat-3 {
  color: #d25f00;
  background: #fff7e8;
}
.idp-evalfill-content-line {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-bottom: 4px;
}
.idp-evalfill-content-line:last-child {
  margin-bottom: 0;
}
.idp-evalfill-content-idx {
  flex-shrink: 0;
  min-width: 16px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: nowrap;
}
.idp-evalfill-content-text {
  flex: 1;
  min-width: 0;
  white-space: pre-wrap;
  word-break: break-word;
}
.idp-evalfill-status {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-evalfill-readonly {
  font-size: 13px;
  color: var(--color-text, #1d2129);
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
  padding: 6px 10px;
  white-space: pre-wrap;
  word-break: break-word;
}
.idp-evalfill-actions {
  margin-top: 16px;
}
.idp-evalfill-all {
  font-size: 13px;
  color: var(--color-success, #008c1e);
}
</style>
