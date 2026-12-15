<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <button class="m-back" aria-label="返回" @click="router.back()">‹</button>
      <div class="m-idp-head-main">
        <h1>{{ detail?.planName || '计划详情' }}</h1>
        <p v-if="detail" class="m-idp-sub">
          {{ statusName(detail.status) }} · 进度 {{ detail.donePeriodCount }}/{{ detail.totalPeriodCount }}
        </p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else-if="detail">
      <!-- 基本信息（与 PC 详情头部同字段，改为两列信息流） -->
      <div class="m-idp-card m-idp-facts">
        <div class="m-idp-fact"><span>培养对象</span><b>{{ detail.resourceName }}</b></div>
        <div class="m-idp-fact"><span>部门岗位</span><b>{{ detail.departmentName }} / {{ detail.postName || '—' }}</b></div>
        <div class="m-idp-fact"><span>直接上级</span><b>{{ detail.leaderName }}</b></div>
        <div class="m-idp-fact"><span>周期</span><b>{{ detail.periodStart }} ~ {{ detail.periodEnd }}</b></div>
        <div v-if="detail.endReason" class="m-idp-fact m-idp-fact-wide"><span>结束原因</span><b>{{ detail.endReason }}</b></div>
      </div>

      <!-- 上级待办（待上级填写/待合并） -->
      <button
        v-if="isLeader && detail.status === 0"
        class="m-idp-action is-primary"
        @click="router.push(`/m/idp/plan/${planId}/part1${maskSelf ? '?maskSelf=1' : ''}`)"
      >填写第一部分</button>
      <button
        v-if="isLeader && detail.status === 2"
        class="m-idp-action is-primary"
        @click="router.push(`/m/idp/plan/${planId}/merge${maskSelf ? '?maskSelf=1' : ''}`)"
      >去合并</button>
      <!-- 双方填写中：本人/上级各填各的草稿，直达移动填写页 -->
      <button
        v-if="(isLeader || isSelf) && detail.status === 1"
        class="m-idp-action is-primary"
        @click="router.push(`/m/idp/plan/${planId}/fill${maskSelf ? '?maskSelf=1' : ''}`)"
      >填写发展计划</button>
      <!-- 执行中：本人给主按钮，不带 periodId 自动进当前复盘节点（后端日期+状态实时算） -->
      <button
        v-if="isSelf && detail.status === 3"
        class="m-idp-action is-primary"
        @click="router.push(`/m/idp/review/${planId}${maskSelf ? '?maskSelf=1' : ''}`)"
      >去复盘</button>

      <!-- 三个区块：进度监控 / 发展计划 / 复盘记录（内容与 PC 详情页一致，布局重排为移动优先） -->
      <div class="m-idp-tabs" role="tablist">
        <button
          v-for="t in TABS"
          :key="t.key"
          class="m-idp-tab"
          :class="{ 'is-on': tab === t.key }"
          role="tab"
          :aria-selected="tab === t.key"
          @click="tab = t.key as DetailTab"
        >{{ t.label }}</button>
      </div>

      <!-- 进度监控：复用 PC 的 IdpProgressMonitor，宽栅格在本页降为单列 -->
      <div v-if="tab === 'logs'" class="m-idp-card m-idp-mon">
        <IdpProgressMonitor
          compact
          :logs="detail.logs"
          :status="detail.status"
          :strategy="detail.reviewStrategy"
          :periods="detail.periods"
          :plan="detail"
          :reviews="reviews?.periods ?? null"
        />
      </div>

      <!-- 发展计划：大类 → 能力项 → 明细卡（PC 是宽表格，移动端改卡片） -->
      <template v-if="tab === 'plan'">
        <template v-if="detail.details?.length">
          <div v-for="block in catBlocks" :key="block.cat" class="m-idp-cat-block">
            <h3 class="m-idp-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h3>
            <div v-for="item in block.items" :key="item.itemName" class="m-idp-group">
              <h4 class="m-idp-group-title">{{ item.itemName }}</h4>
              <div v-for="d in item.rows" :key="d.id" class="m-idp-card m-idp-detail-card">
                <p class="m-idp-detail-content">{{ d.content }}</p>
                <p v-if="d.measure" class="m-idp-detail-row"><span>衡量标准</span>{{ d.measure }}</p>
                <div class="m-idp-detail-meta">
                  <span>完成 {{ d.dueDate || '—' }}</span>
                  <span>{{ d.owners?.map(o => o.name).join('、') || '—' }}</span>
                </div>
                <span :class="['m-idp-status', taskCls(d.status)]">{{ taskName(d.status) }}</span>
              </div>
            </div>
          </div>
        </template>
        <template v-else-if="detail.goals?.length">
          <!-- 合并生效前（草稿/双方填写/待合并）：展示第一部分的发展目标与能力项 -->
          <div class="m-idp-card">
            <h4 class="m-idp-group-title">发展目标</h4>
            <ol class="m-idp-goal-list">
              <li v-for="g in detail.goals" :key="g.sort">{{ g.content }}</li>
            </ol>
            <ul class="m-idp-item-list">
              <li v-for="pi in detail.planItems" :key="pi.id">
                {{ pi.itemName }}（{{ pi.currentLevelName || '暂无' }} → {{ pi.targetLevelName || '—' }}）
              </li>
            </ul>
          </div>
        </template>
        <p v-else class="m-idp-empty">合并生效后这里展示最终计划明细</p>
      </template>

      <!-- 复盘记录：按区间分块，本人复盘 + 责任人评价；动作内联展开（不弹窗） -->
      <template v-if="tab === 'reviews'">
        <template v-if="reviews?.periods?.length">
          <div v-for="p in reviews.periods" :key="p.periodId" class="m-idp-card">
            <div class="m-idp-rev-head" @click="togglePeriod(p.periodId)">
              <div class="m-idp-rev-title">
                <b>区间{{ p.periodNo }}</b>
                <span class="m-idp-rev-dates">{{ p.periodStart }} ~ {{ p.periodEnd }}</span>
              </div>
              <div class="m-idp-rev-sub">
                <span :class="['m-idp-status', periodCls(p)]">{{ periodName(p) }}</span>
                <span class="m-idp-rev-stat">任务 {{ p.taskDone }}/{{ p.taskTotal }} 完成</span>
              </div>
            </div>
            <!-- 动作行：复盘 / 评价 / 查看（与 PC 同判据） -->
            <div
              v-if="p.canSelfReview || p.canEvaluate || p.selfReview || p.responsibleReviews?.length"
              class="m-idp-rev-actions"
            >
              <button v-if="p.canSelfReview" class="m-idp-rev-btn" @click="goReview(p.periodId)">复盘</button>
              <button v-if="p.canEvaluate" class="m-idp-rev-btn" @click="toggleEval(p.periodId)">评价</button>
              <button
                v-if="p.selfReview || p.responsibleReviews?.length"
                class="m-idp-rev-btn"
                @click="togglePeriod(p.periodId)"
              >{{ openPeriods.has(p.periodId) ? '收起' : '查看' }}</button>
            </div>

            <!-- 展开：本人复盘 + 责任人评价 -->
            <template v-if="openPeriods.has(p.periodId)">
              <div v-if="p.selfReview" class="m-idp-rev-card">
                <div class="m-idp-rev-card-head">本人复盘 · {{ p.selfReview.reviewerName }}<time>{{ fmt(p.selfReview.submitTime) }}</time></div>
                <p v-if="p.selfReview.content" class="m-idp-rev-content">{{ p.selfReview.content }}</p>
                <ul class="m-idp-rev-items">
                  <li v-for="it in p.selfReview.items" :key="it.taskId">
                    <b :class="it.result === 1 ? 'is-green' : 'is-blue'">{{ it.result === 1 ? '✓' : '○' }}</b>
                    {{ it.comment || (it.result === 1 ? '完成' : '进行中') }}
                  </li>
                </ul>
              </div>
              <p v-else class="m-idp-rev-none">本人尚未提交复盘</p>
              <div v-for="r in p.responsibleReviews" :key="r.reviewId" class="m-idp-rev-card is-resp">
                <div class="m-idp-rev-card-head">责任人评价 · {{ r.displayName ?? r.reviewerName }}<time>{{ fmt(r.submitTime) }}</time></div>
                <ul class="m-idp-rev-items">
                  <li v-for="it in r.items" :key="it.taskId">{{ it.comment }}</li>
                </ul>
              </div>
              <p v-if="!p.responsibleReviews?.length" class="m-idp-rev-none">暂无责任人评价</p>
            </template>

            <!-- 展开：评价表单（逐任务留言，整条不评=不提交，与 PC 弹窗同约定） -->
            <template v-if="evalPeriodId === p.periodId">
              <p class="m-idp-eval-note">本区间您负责 {{ p.evaluableTasks?.length ?? 0 }} 项任务（评价可只填部分）</p>
              <div v-for="t in p.evaluableTasks ?? []" :key="t.taskId" class="m-idp-eval-task">
                <div class="m-idp-eval-head">
                  <span class="m-idp-eval-cat">{{ CAT_NAMES[catOf(t.category)] }}</span>
                  <b>{{ t.itemName }}</b>
                </div>
                <p class="m-idp-eval-content">{{ t.content }}</p>
                <textarea
                  v-model="evalComments[t.taskId]"
                  class="m-idp-eval-textarea"
                  rows="2"
                  maxlength="500"
                  placeholder="评价反馈（可选，留空 = 该条不评）"
                />
              </div>
              <button class="m-idp-action is-primary" :disabled="evaluating" @click="doEval(p)">
                {{ evaluating ? '提交中…' : '提交评价' }}
              </button>
            </template>

            <!-- 收起状态且无内容时的占位 -->
            <p
              v-if="!openPeriods.has(p.periodId) && evalPeriodId !== p.periodId
                && (p.selfReview || p.responsibleReviews?.length) === null"
              class="m-idp-rev-none"
            />
          </div>
        </template>
        <p v-else class="m-idp-empty">暂无复盘记录（执行中开始出现）</p>
      </template>

      <!-- 归档总览（2026-12-17）：计划结束（状态 4）= 流程归档，四层统一查看 -->
      <template v-if="tab === 'archive' && detail.status === 4">
        <template v-if="archive">
          <div class="m-idp-card m-idp-arch-seal">
            <div class="m-idp-arch-seal-row">
              <b>{{ endTypeName(archive.endType) }}</b>
              <span>{{ fmt(archive.finishTime) }}</span>
            </div>
            <p v-if="archive.endReason" class="m-idp-arch-reason">{{ archive.endReason }}</p>
            <p class="m-idp-arch-stat">
              任务 {{ archive.doneCount + archive.doneLateCount }}/{{ archive.doneCount + archive.doneLateCount + archive.overdueCount + archive.openCount }} 完成
              · 复盘 {{ archive.periodReviewed }}/{{ archive.periodTotal }} 次
            </p>
          </div>
          <template v-if="archive.details.length">
            <div v-for="block in archBlocks" :key="block.cat" class="m-idp-cat-block">
              <h3 class="m-idp-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h3>
              <div v-for="item in block.items" :key="item.itemName" class="m-idp-group">
                <h4 class="m-idp-group-title">{{ item.itemName }}</h4>
                <div v-for="d in item.rows" :key="d.detailId" class="m-idp-card m-idp-detail-card" :class="{ 'is-dropped': d.adopted === 0 }">
                  <template v-if="d.adopted !== 0">
                    <p class="m-idp-detail-content">{{ d.content }}</p>
                    <p v-if="d.measure" class="m-idp-detail-row"><span>衡量标准</span>{{ d.measure }}</p>
                    <div class="m-idp-detail-meta">
                      <span>完成 {{ d.dueDate || '—' }}</span>
                      <span>{{ d.owners?.join('、') || '—' }}</span>
                    </div>
                    <span :class="['m-idp-status', archStatusCls(d.finalStatus)]">{{ archStatusName(d.finalStatus) }}</span>
                    <p v-if="d.finishDate" class="m-idp-arch-finish">完成于 {{ d.finishDate }}</p>
                    <p v-if="d.lastSelfComment" class="m-idp-arch-comment">本人末次备注：{{ d.lastSelfComment }}</p>
                  </template>
                  <p v-else class="m-idp-arch-dropped">不采用</p>
                </div>
              </div>
            </div>
          </template>
          <p v-else class="m-idp-empty">无计划明细（未进入合并环节即结束）</p>
          <div v-if="archive.lastSelfSummary" class="m-idp-card m-idp-arch-quote">
            <div class="m-idp-arch-quote-head">末次本人总结</div>
            <p class="m-idp-arch-quote-body">{{ archive.lastSelfSummary }}</p>
          </div>
          <div v-for="(q, i) in archive.ownerQuotes ?? []" :key="i" class="m-idp-card m-idp-arch-quote is-resp">
            <div class="m-idp-arch-quote-head">责任人评价 · {{ q.ownerName }}</div>
            <ul class="m-idp-arch-quote-list">
              <li v-for="(c, j) in q.comments" :key="j">{{ c }}</li>
            </ul>
          </div>
        </template>
        <p v-else class="m-idp-empty">归档数据加载失败</p>
      </template>
    </template>

    <div v-else class="m-idp-empty">计划不存在或无权查看。</div>
  </div>
</template>

<script setup lang="ts">
/**
 * M2 计划详情（移动）：与 PC 详情页同内容（进度监控 / 发展计划 / 复盘记录），布局重排为移动优先。
 * 进度监控直接复用 PC 的 IdpProgressMonitor（宽栅格经本页 deep 覆盖降为单列）；
 * 发展计划宽表格改明细卡；复盘记录的动作（复盘/评价/查看）内联展开，不弹窗。
 * 本人/上级/责任人共用（推送 mobile_url 都指向 /m/idp/plan/:id）。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import IdpProgressMonitor from '@/components/idp/IdpProgressMonitor.vue'
import { getIdpArchive, getIdpPlan, getIdpReviews, submitIdpResponsibleReview } from '@/api/idp'
import type { IdpArchiveView, IdpDetailRow, IdpPeriodReviews, IdpPlanDetail, IdpReviewsView } from '@/types/idp'
import { useUserStore } from '@/stores/user'

const CAT_NAMES: Record<string, string> = {
  A: '在岗历练',
  B: '他人辅导',
  C: '课堂学习',
}
const TABS = computed(() => {
  const base = [
    { key: 'logs', label: '进度监控' },
    { key: 'plan', label: '发展计划' },
    { key: 'reviews', label: '复盘记录' },
  ] as const
  // 已结束计划追加「归档总览」（归档=流程归档的统一查看入口）
  return detail.value?.status === 4 ? [...base, { key: 'archive', label: '归档总览' }] : base
})

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const planId = computed(() => Number(route.params.id))
/** 我的发展口径（2026-12-15）：?maskSelf=1 → 本人视角责任人脱敏；菜单「我的计划」/推送进来则无此参数，看真名 */
const maskSelf = computed(() => route.query.maskSelf === '1')

const loading = ref(true)
const detail = ref<IdpPlanDetail | null>(null)
const reviews = ref<IdpReviewsView | null>(null)
/** 归档总览（2026-12-17）：计划结束（状态 4）才有 */
const archive = ref<IdpArchiveView | null>(null)
// tab 记忆：初始读 ?tab=，切换时 replace 回写——返回时落在离开前的 tab。
// 状态 4（已结束）默认落在归档总览 tab
const DETAIL_TABS = ['logs', 'plan', 'reviews', 'archive']
type DetailTab = 'logs' | 'plan' | 'reviews' | 'archive'
const tab = ref<DetailTab>(
  DETAIL_TABS.includes(String(route.query.tab)) ? (String(route.query.tab) as DetailTab) : 'logs',
)
watch(tab, (v) => {
  if (String(route.query.tab) !== v) router.replace({ query: { ...route.query, tab: v } })
})

const isLeader = computed(() =>
  !!detail.value && userStore.user?.resourceId === detail.value.leaderResourceId,
)

const isSelf = computed(() =>
  !!detail.value && userStore.user?.resourceId === detail.value.resourceId,
)

const statusName = (s: number) =>
  ({ 0: '待上级填写', 1: '双方填写中', 2: '待合并', 3: '执行中', 4: '已结束', 5: '已作废' })[s] ?? '—'
/** 区间状态（两态模型 sql/82）：0 未复盘 / 1 已复盘；逾期未复盘的未提交区间读侧实时算 */
const periodName = (p: { status: number; overdue?: number }) =>
  p.status === 1 ? '已复盘' : p.overdue === 1 ? '逾期未复盘' : '未复盘'
const periodCls = (p: { status: number; overdue?: number }) =>
  p.status === 1 ? 'st-3' : p.overdue === 1 ? 'st-2' : 'st-0'
const taskName = (s?: number) =>
  ({ 0: '进行中', 1: '已完成', 2: '已逾期', 3: '逾期完成' })[s ?? 0] ?? '—'
const taskCls = (s?: number) =>
  ({ 0: 'st-1', 1: 'st-3', 2: 'st-2', 3: 'st-4' })[s ?? 0] ?? ''

/** category 数字 → A/B/C 大类字母（1 在岗历练 / 2 他人辅导 / 3 课堂学习） */
const catOf = (c?: number) => ({ 1: 'A', 2: 'B', 3: 'C' })[c ?? 1] ?? 'A'

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')

/** 归档收尾层：结束方式文案 */
const END_TYPE_NAMES: Record<number, string> = {
  1: '周期走完',
  2: '提前完成',
  3: '手动结束',
  4: '离职终止',
}
const endTypeName = (t?: number) => (t ? END_TYPE_NAMES[t] ?? `方式${t}` : '—')
/** 归档明细最终状态徽标（未采用行无结果） */
const archStatusName = (s?: number | null) => (s == null ? '—' : taskName(s))
const archStatusCls = (s?: number | null) => (s == null ? 'st-0' : taskCls(s))

const load = async () => {
  loading.value = true
  try {
    detail.value = await getIdpPlan(planId.value)
    if (detail.value.status >= 3) {
      try {
        reviews.value = await getIdpReviews(planId.value, maskSelf.value)
      } catch { reviews.value = null }
    }
    if (detail.value.status === 4) {
      try {
        archive.value = await getIdpArchive(planId.value)
      } catch { archive.value = null }
    }
    // 已结束计划且 URL 没点名 tab → 默认落在归档总览
    if (detail.value.status === 4 && !route.query.tab) {
      tab.value = 'archive'
    }
  } catch {
    detail.value = null
  } finally {
    loading.value = false
  }
}

onMounted(load)

/** 明细分三层：大类（A/B/C）→ 能力项 → 内容行（与 PC 详情页 catBlocks 同构） */
const catBlocks = computed(() => {
  const blocks: { cat: string; items: { itemName: string; rows: IdpDetailRow[] }[] }[] = (
    ['A', 'B', 'C'] as const
  ).map((cat) => ({ cat, items: [] }))
  const indexOf = new Map(blocks.map((b, i) => [b.cat, i]))
  for (const d of detail.value?.details ?? []) {
    const cat = catOf(Number(d.category))
    const block = blocks[indexOf.get(cat)!]
    const key = d.itemName || '未命名'
    let item = block.items.find((i) => i.itemName === key)
    if (!item) {
      item = { itemName: key, rows: [] }
      block.items.push(item)
    }
    item.rows.push(d)
  }
  return blocks.filter((b) => b.items.length > 0)
})

/** 归档明细按大类分三层（数据源换成归档接口，行结构含最终状态/末次备注） */
const archBlocks = computed(() => {
  const blocks: { cat: string; items: { itemName: string; rows: NonNullable<IdpArchiveView['details']> }[] }[] = (
    ['A', 'B', 'C'] as const
  ).map((cat) => ({ cat, items: [] }))
  const indexOf = new Map(blocks.map((b, i) => [b.cat, i]))
  for (const d of archive.value?.details ?? []) {
    const cat = catOf(Number(d.category))
    const block = blocks[indexOf.get(cat)!]
    const key = d.itemName || '未命名'
    let item = block.items.find((i) => i.itemName === key)
    if (!item) {
      item = { itemName: key, rows: [] }
      block.items.push(item)
    }
    item.rows.push(d)
  }
  return blocks.filter((b) => b.items.length > 0)
})

/* —— 复盘记录：展开/评价的展开态（按 periodId 记录，互不挤占查看区） —— */

const openPeriods = reactive(new Set<number>())
const evalPeriodId = ref<number | null>(null)
const evalComments = reactive<Record<number, string>>({})
const evaluating = ref(false)

const togglePeriod = (periodId: number) => {
  evalPeriodId.value = null
  if (openPeriods.has(periodId)) openPeriods.delete(periodId)
  else openPeriods.add(periodId)
}

const toggleEval = (periodId: number) => {
  openPeriods.clear()
  if (evalPeriodId.value === periodId) {
    evalPeriodId.value = null
  } else {
    for (const k of Object.keys(evalComments)) delete evalComments[Number(k)]
    evalPeriodId.value = periodId
  }
}

/** 未复盘区间点「复盘」：去移动复盘填写页（任意未复盘区间均可，页内自身会再判权限与状态）；maskSelf 原样带回 */
const goReview = (periodId: number) =>
  router.push(`/m/idp/review/${planId.value}?periodId=${periodId}${maskSelf.value ? '&maskSelf=1' : ''}`)

/** 评价提交：只提留言非空的（整条不评=不调接口，与 PC 弹窗/待我评价页同约定） */
const doEval = async (p: IdpPeriodReviews) => {
  const items = (p.evaluableTasks ?? [])
    .filter((t) => (evalComments[t.taskId] ?? '').trim())
    .map((t) => ({ taskId: t.taskId, comment: evalComments[t.taskId].trim() }))
  if (!items.length) {
    ElMessage.warning('至少填写一条评价反馈；整条不评请直接收起')
    return
  }
  evaluating.value = true
  try {
    await submitIdpResponsibleReview({ planId: planId.value, periodId: p.periodId, items })
    ElMessage.success('评价已提交')
    evalPeriodId.value = null
    reviews.value = await getIdpReviews(planId.value, maskSelf.value)
  } finally {
    evaluating.value = false
  }
}
</script>

<style scoped>
.m-idp {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 12px 14px 32px;
  box-sizing: border-box;
}
.m-idp-header {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 14px;
}
.m-back {
  width: 36px;
  height: 36px;
  border: none;
  border-radius: 50%;
  background: var(--color-card, #fff);
  font-size: 20px;
  line-height: 1;
  color: var(--color-text, #1d2129);
  cursor: pointer;
  flex-shrink: 0;
  margin-top: 2px;
}
.m-idp-head-main {
  flex: 1;
}
.m-idp-header h1 {
  font-size: 18px;
  font-weight: 600;
  margin: 0;
  color: var(--color-text, #1d2129);
  line-height: 1.3;
}
.m-idp-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-loading {
  text-align: center;
  padding: 40px 0;
  color: var(--color-text-muted, #86909c);
}
.m-idp-card {
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}

/* 基本信息：两列信息流 */
.m-idp-facts {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px 12px;
}
.m-idp-fact {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  min-width: 0;
}
.m-idp-fact-wide {
  grid-column: 1 / -1;
}
.m-idp-fact b {
  display: block;
  margin-top: 2px;
  font-size: 13px;
  font-weight: 500;
  color: var(--color-text, #1d2129);
  word-break: break-word;
}

/* 区块切换 pill tab（同我的发展页样式） */
.m-idp-tabs {
  display: flex;
  gap: 8px;
  margin: 4px 0 10px;
}
.m-idp-tab {
  flex: 1;
  border: 1px solid var(--color-border, #e5e6eb);
  background: var(--color-card, #fff);
  border-radius: 999px;
  padding: 7px 0;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-idp-tab.is-on {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  color: #fff;
}

/* 进度监控：PC 组件的宽栅格降为单列（仅本页作用域，不影响 PC 详情页） */
.m-idp-mon {
  padding: 12px 10px;
}
.m-idp-mon :deep(.idp-pg-label) {
  font-size: 11px;
}
.m-idp-mon :deep(.idp-pg-time) {
  font-size: 10px;
}
.m-idp-mon :deep(.idp-nd-fill-grid),
.m-idp-mon :deep(.idp-nd-merge-grid) {
  grid-template-columns: 1fr;
}
.m-idp-mon :deep(.el-table) {
  font-size: 12px;
}
.m-idp-mon :deep(.el-table .cell) {
  padding: 0 6px;
}
.m-idp-mon :deep(.idp-nd-facts) {
  flex-direction: column;
  gap: 4px;
}

/* 发展计划：大类 → 能力项 → 明细卡 */
.m-idp-cat-block {
  margin-bottom: 12px;
}
.m-idp-cat-title {
  font-size: 15px;
  font-weight: 600;
  margin: 10px 0 8px;
  padding-left: 8px;
  border-left: 3px solid var(--color-primary, #2563eb);
  color: var(--color-text, #1d2129);
}
.m-idp-group {
  margin-bottom: 10px;
}
.m-idp-group-title {
  font-size: 14px;
  font-weight: 500;
  margin: 6px 0;
  color: var(--color-text, #1d2129);
}
.m-idp-detail-card {
  position: relative;
  padding: 12px 12px 10px;
}
.m-idp-detail-content {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--color-text, #1d2129);
  white-space: pre-wrap;
  word-break: break-word;
}
.m-idp-detail-row {
  margin: 0 0 6px;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  word-break: break-word;
}
.m-idp-detail-row span {
  color: var(--color-text-muted, #86909c);
  margin-right: 6px;
}
.m-idp-detail-meta {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  padding-right: 60px;
}
.m-idp-detail-card .m-idp-status {
  position: absolute;
  top: 12px;
  right: 12px;
}
.m-idp-status {
  flex-shrink: 0;
  font-size: 12px;
  border-radius: 999px;
  padding: 1px 8px;
}
.st-0 { color: #4e5969; background: #f2f3f5; }
.st-1 { color: #1d4ed8; background: #eff4ff; }
.st-2 { color: #d25f00; background: #fff7e8; }
.st-3 { color: #008c1e; background: #e8ffea; }
.st-4 { color: #1d2129; background: #e5e6eb; }
.m-idp-goal-list,
.m-idp-item-list {
  margin: 0;
  padding-left: 20px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  line-height: 1.9;
}
.m-idp-item-list {
  list-style: none;
  padding-left: 0;
}

/* 复盘记录 */
.m-idp-rev-head {
  cursor: pointer;
}
.m-idp-rev-title {
  display: flex;
  align-items: baseline;
  gap: 8px;
  font-size: 14px;
}
.m-idp-rev-dates {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
}
.m-idp-rev-sub {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}
.m-idp-rev-stat {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  font-variant-numeric: tabular-nums;
}
.m-idp-rev-actions {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}
.m-idp-rev-btn {
  min-height: 32px;
  padding: 4px 16px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  color: var(--color-primary, #2563eb);
  font-size: 13px;
  font-family: inherit;
  cursor: pointer;
}
.m-idp-rev-card {
  margin-top: 10px;
  padding: 10px 12px;
  background: var(--color-bg, #f5f7fa);
  border-radius: 8px;
}
.m-idp-rev-card.is-resp {
  background: var(--color-primary-light, #eff4ff);
}
.m-idp-rev-card-head {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.m-idp-rev-card-head time {
  font-weight: 400;
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
  flex-shrink: 0;
}
.m-idp-rev-content {
  margin: 6px 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: pre-wrap;
}
.m-idp-rev-items {
  margin: 6px 0 0;
  padding-left: 18px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-rev-items li {
  margin-bottom: 2px;
}
.m-idp-rev-items b.is-green { color: #008c1e; }
.m-idp-rev-items b.is-blue { color: #1d4ed8; }
.m-idp-rev-none {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}

/* 评价表单（内联展开） */
.m-idp-eval-note {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-eval-task {
  margin-top: 10px;
  padding: 10px 12px;
  background: var(--color-bg, #f5f7fa);
  border-radius: 8px;
}
.m-idp-eval-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}
.m-idp-eval-cat {
  font-size: 12px;
  color: var(--color-primary, #2563eb);
}
.m-idp-eval-content {
  margin: 4px 0 8px;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-eval-textarea {
  display: block;
  width: 100%;
  box-sizing: border-box;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 8px 10px;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  resize: vertical;
}
.m-idp-eval-task + .m-idp-action {
  margin-top: 12px;
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
.m-idp-action {
  display: block;
  width: 100%;
  min-height: 48px;
  margin: 6px 0 12px;
  border: none;
  border-radius: 10px;
  font-size: 15px;
  cursor: pointer;
}
.m-idp-action.is-primary {
  background: var(--color-primary, #2563eb);
  color: #fff;
}
.m-idp-action:disabled {
  opacity: 0.6;
}
/* 归档总览（2026-12-17） */
.m-idp-arch-seal .m-idp-arch-seal-row {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  font-size: 15px;
}
.m-idp-arch-seal .m-idp-arch-seal-row span {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-arch-reason {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-arch-stat {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-detail-card.is-dropped {
  opacity: 0.65;
  border-style: dashed;
}
.m-idp-arch-finish {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-arch-comment {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-arch-dropped {
  margin: 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  letter-spacing: 1px;
}
.m-idp-arch-quote.is-resp {
  border-left: 3px solid var(--color-primary-light, #94bfff);
}
.m-idp-arch-quote-head {
  font-weight: 500;
  font-size: 13px;
  color: var(--color-text, #1d2129);
  margin-bottom: 6px;
}
.m-idp-arch-quote-body {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--color-text, #1d2129);
  word-break: break-word;
}
.m-idp-arch-quote-list {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--color-text, #1d2129);
}
</style>
