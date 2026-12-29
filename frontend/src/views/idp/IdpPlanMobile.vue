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
      <!-- 状态 1/2 的填写已就地落在「发展计划」tab（2027-01 用户定），不再给跳转按钮 -->
      <!-- 执行中的复盘：2027-01 对齐 PC（2026-12-21 定）——不再给「去复盘」跳转按钮，
           未复盘区间在「进度监控」节点里就地填报，操作过即显示结果 -->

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
          @reviewed="load"
        />
      </div>

      <!-- 发展计划：合并生效前（状态1/2）本人/上级 = 就地填写表单（2027-01 用户定：显示处即编辑处）；
           其余 = 能力项分组（可折叠）→ 721 类别分节 → 明细块卡（2027-01 对齐 PC 表格字段；
           组头带当前→目标等级对应 PC 合并单元格前三列；三类小节带占比徽标同色系深浅递进，
           标明 70-20-10 培养法则是一套体系） -->
      <template v-if="tab === 'plan'">
        <IdpFillMobile
          v-if="selfOrLeaderDrafting"
          :plan-id="planId"
          @submitted="load"
        />
        <template v-else-if="finalDetails.length">
          <div v-for="block in itemBlocks" :key="block.itemId" class="m-idp-cat-block">
            <div class="m-idp-item-head" role="button" :aria-expanded="!collapsed.has(block.itemId)" @click="toggleItem(block.itemId)">
              <span class="m-idp-item-arrow" :class="{ 'is-open': !collapsed.has(block.itemId) }">▸</span>
              <h3 class="m-idp-cat-title">{{ block.itemName }}</h3>
              <span class="m-idp-item-level">{{ block.currentLevelName || '暂无' }} → {{ block.targetLevelName || '—' }}</span>
            </div>
            <template v-if="!collapsed.has(block.itemId)">
              <div
                v-for="sec in catSections(block.rows)"
                :key="sec.cat"
                :class="['m-idp-sec', `m-idp-sec-${sec.cat}`]"
              >
                <div class="m-idp-sec-head">
                  <span :class="['m-idp-sec-badge', `m-idp-sec-badge-${sec.cat}`]">{{ sec.pct }}</span>
                  <span class="m-idp-sec-name">{{ CAT_NAMES[sec.cat] }}</span>
                  <span class="m-idp-sec-count">{{ sec.rows.length }} 项</span>
                </div>
                <div v-for="d in sec.rows" :key="d.id" class="m-idp-card m-idp-detail-card">
                  <div class="m-idp-detail-top">
                    <span :class="['m-idp-status', taskCls(d.status)]">{{ taskName(d.status) }}</span>
                  </div>
                  <p class="m-idp-detail-content">{{ d.content }}</p>
                  <p class="m-idp-detail-row"><span>衡量标准</span>{{ d.measure || '—' }}</p>
                  <p class="m-idp-detail-row"><span>责任人</span>{{ d.owners?.map(o => o.name).join('、') || '—' }}</p>
                  <div class="m-idp-detail-meta">
                    <span>计划 {{ d.dueDate || '—' }}</span>
                    <span>实际 {{ d.finishDate || '—' }}</span>
                  </div>
                </div>
              </div>
            </template>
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
              <button v-if="p.canEvaluate" class="m-idp-rev-btn" @click="toggleEval(p.periodId)">复盘确认</button>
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
                <div class="m-idp-rev-card-head">责任人复盘确认 · {{ r.displayName ?? r.reviewerName }}<time>{{ fmt(r.submitTime) }}</time></div>
                <ul class="m-idp-rev-items">
                  <li v-for="it in r.items" :key="it.taskId">{{ it.comment }}</li>
                </ul>
              </div>
              <p v-if="!p.responsibleReviews?.length" class="m-idp-rev-none">暂无责任人复盘确认</p>
            </template>

            <!-- 展开：评价表单（逐任务留言，整条不评=不提交，与 PC 弹窗同约定） -->
            <template v-if="evalPeriodId === p.periodId">
              <p class="m-idp-eval-note">本区间您负责 {{ p.evaluableTasks?.length ?? 0 }} 项任务（确认意见可只填部分）</p>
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
                  placeholder="确认意见（可选，留空 = 该条不确认）"
                />
              </div>
              <button class="m-idp-action is-primary" :disabled="evaluating" @click="doEval(p)">
                {{ evaluating ? '提交中…' : '提交确认' }}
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
import IdpFillMobile from '@/views/idp/IdpFillMobile.vue'
import { getIdpPlan, getIdpReviews, submitIdpResponsibleReview } from '@/api/idp'
import type { IdpDetailRow, IdpPeriodReviews, IdpPlanDetail, IdpReviewsView } from '@/types/idp'
import { useUserStore } from '@/stores/user'

const CAT_NAMES: Record<string, string> = {
  A: '在岗历练',
  B: '他人辅导',
  C: '课堂学习',
}
// 2027-01 用户定：与 PC 详情页（2026-12-19 定稿）同序——发展计划 → 进度监控 → 复盘记录，默认落「发展计划」
const TABS = [
  { key: 'plan', label: '发展计划' },
  { key: 'logs', label: '进度监控' },
  { key: 'reviews', label: '复盘记录' },
] as const

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const planId = computed(() => Number(route.params.id))
/** 我的发展口径（2026-12-15）：?maskSelf=1 → 本人视角责任人脱敏；菜单「我的计划」/推送进来则无此参数，看真名 */
const maskSelf = computed(() => route.query.maskSelf === '1')

const loading = ref(true)
const detail = ref<IdpPlanDetail | null>(null)
const reviews = ref<IdpReviewsView | null>(null)
// tab 记忆：初始读 ?tab=，切换时 replace 回写——返回时落在离开前的 tab。
// 归档全貌在进度监控的「计划结束」节点下（2026-12-17 定稿），不设独立页签
const DETAIL_TABS = ['plan', 'logs', 'reviews']
type DetailTab = 'plan' | 'logs' | 'reviews'
const tab = ref<DetailTab>(
  DETAIL_TABS.includes(String(route.query.tab)) ? (String(route.query.tab) as DetailTab) : 'plan',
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

/** 合并生效前就地编辑（2027-01 用户定）：状态 1/2 且我是本人或上级 → 发展计划 tab 直接渲染填写表单 */
const selfOrLeaderDrafting = computed(() => {
  const d = detail.value
  if (!d) return false
  return (d.status === 1 || d.status === 2) && (isSelf.value || isLeader.value)
})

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

const load = async () => {
  loading.value = true
  try {
    detail.value = await getIdpPlan(planId.value)
    if (detail.value.status >= 3) {
      try {
        reviews.value = await getIdpReviews(planId.value, maskSelf.value)
      } catch { reviews.value = null }
    }
  } catch {
    detail.value = null
  } finally {
    loading.value = false
  }
}

onMounted(load)

/** 类别排序：1 在岗历练 → 2 他人辅导 → 3 课堂学习（与 PC 终稿表同口径） */
const CAT_ORDER: Record<number, number> = { 1: 0, 2: 1, 3: 2 }

/** 只显示终稿采用行（adopted=0 的「不采用」行不展示——不是计划内容），
    排序 = 能力项（跟随第一部分顺序）→ 类别 → 内容，与 PC IdpPlanDetailTable 同口径 */
const finalDetails = computed(() => {
  const list = (detail.value?.details ?? []).filter((d) => d.adopted !== 0)
  const itemOrder = new Map<number, number>()
  detail.value?.planItems?.forEach((p, i) => itemOrder.set(p.itemId, i))
  list.sort((a, b) => {
    const orderA = itemOrder.get(a.itemId) ?? 1e9
    const orderB = itemOrder.get(b.itemId) ?? 1e9
    if (orderA !== orderB) return orderA - orderB
    const catA = CAT_ORDER[Number(a.category)] ?? 9
    const catB = CAT_ORDER[Number(b.category)] ?? 9
    if (catA !== catB) return catA - catB
    const contentA = String(a.content ?? '').localeCompare(String(b.content ?? ''), 'zh-Hans-CN')
    if (contentA !== 0) return contentA
    return (a.sort ?? 0) - (b.sort ?? 0)
  })
  return list
})

/** 按能力项分大组（对齐 PC 表格按能力项合并的展现）：组头带当前/目标等级（挂在计划能力项上） */
const itemBlocks = computed(() => {
  const blocks: {
    itemId: number
    itemName: string
    currentLevelName?: string
    targetLevelName?: string
    rows: IdpDetailRow[]
  }[] = []
  for (const d of finalDetails.value) {
    let block = blocks.find((b) => b.itemId === d.itemId)
    if (!block) {
      const pi = detail.value?.planItems?.find((p) => p.itemId === d.itemId)
      block = {
        itemId: d.itemId,
        itemName: pi?.itemName || d.itemName || '未命名',
        currentLevelName: pi?.currentLevelName,
        targetLevelName: pi?.targetLevelName ?? d.targetLevelName,
        rows: [],
      }
      blocks.push(block)
    }
    block.rows.push(d)
  }
  return blocks
})

/** 能力项折叠态（按 itemId 记录；默认全展开） */
const collapsed = reactive(new Set<number>())
const toggleItem = (itemId: number) => {
  if (collapsed.has(itemId)) collapsed.delete(itemId)
  else collapsed.add(itemId)
}

/** 721 类别分节：70-20-10 培养法则（在岗历练为主体），只出有明细的类，按 70→20→10 排 */
const CAT_PCT: Record<string, string> = { A: '70', B: '20', C: '10' }
const catSections = (rows: IdpDetailRow[]) =>
  (['A', 'B', 'C'] as const)
    .map((cat) => ({ cat, pct: CAT_PCT[cat], rows: rows.filter((d) => catOf(Number(d.category)) === cat) }))
    .filter((s) => s.rows.length > 0)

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

/** 评价提交：只提留言非空的（整条不评=不调接口，与 PC 弹窗/待评价页同约定） */
const doEval = async (p: IdpPeriodReviews) => {
  const items = (p.evaluableTasks ?? [])
    .filter((t) => (evalComments[t.taskId] ?? '').trim())
    .map((t) => ({ taskId: t.taskId, comment: evalComments[t.taskId].trim() }))
  if (!items.length) {
    ElMessage.warning('至少填写一条确认意见；整条不确认请直接收起')
    return
  }
  evaluating.value = true
  try {
    await submitIdpResponsibleReview({ planId: planId.value, triggerId: p.triggerId!, items })
    ElMessage.success('复盘确认已提交')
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

/* 发展计划：能力项分组（可折叠）→ 721 类别分节 → 明细块卡。
   三类小节同色系（蓝）深浅递进 + 占比徽标 70/20/10，标明同属 70-20-10 培养法则 */
.m-idp-cat-block {
  margin-bottom: 14px;
}
.m-idp-item-head {
  display: flex;
  align-items: baseline;
  gap: 6px;
  margin: 10px 0 8px;
  padding: 6px 0;
  cursor: pointer;
  user-select: none;
}
.m-idp-item-arrow {
  flex-shrink: 0;
  font-size: 13px;
  color: var(--color-text-muted, #86909c);
  transition: transform 0.15s ease;
  align-self: center;
}
.m-idp-item-arrow.is-open {
  transform: rotate(90deg);
}
.m-idp-cat-title {
  font-size: 15px;
  font-weight: 600;
  margin: 0;
  padding-left: 8px;
  border-left: 3px solid var(--color-primary, #2563eb);
  color: var(--color-text, #1d2129);
}
.m-idp-item-level {
  margin-left: auto;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  white-space: nowrap;
}
/* 721 类别小节：同一蓝色系，深浅递进（70 最深 → 10 最浅），左边框粗细同步 */
.m-idp-sec {
  border-radius: 10px;
  padding: 8px 10px 10px;
  margin-bottom: 10px;
}
.m-idp-sec-A {
  background: #e8f1fc;
  border-left: 4px solid #1d4ed8;
}
.m-idp-sec-B {
  background: #f0f6fe;
  border-left: 3px solid #5b8ff0;
}
.m-idp-sec-C {
  background: #f8fbff;
  border-left: 2px solid #a8c6f4;
}
.m-idp-sec-head {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 2px 0 8px;
}
.m-idp-sec-badge {
  min-width: 26px;
  text-align: center;
  font-size: 11px;
  font-weight: 700;
  color: #fff;
  border-radius: 999px;
  padding: 1px 7px;
  font-variant-numeric: tabular-nums;
}
.m-idp-sec-badge-A { background: #1d4ed8; }
.m-idp-sec-badge-B { background: #5b8ff0; }
.m-idp-sec-badge-C { background: #a8c6f4; }
.m-idp-sec-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
}
.m-idp-sec-count {
  font-size: 11px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-detail-card {
  position: relative;
  padding: 12px 12px 10px;
}
.m-idp-detail-top {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  margin-bottom: 6px;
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
  flex-wrap: wrap;
  gap: 4px 12px;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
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
</style>
