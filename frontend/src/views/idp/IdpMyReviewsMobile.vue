<template>
  <div class="m-mrev">
    <header class="m-mrev-header">
      <h1>我的</h1>
      <p class="m-mrev-sub">我的计划与区间复盘</p>
    </header>

    <div class="m-mrev-seg" role="tablist">
      <button class="m-mrev-seg-btn" role="tab" aria-selected="false" @click="router.push('/m/idp/my-plans')">我的计划</button>
      <button class="m-mrev-seg-btn is-on" role="tab" aria-selected="true">我的复盘</button>
    </div>

    <!-- 年份筛选（同 PC 我的复盘：默认当前年，选项=名下有计划的年份 ∪ 当前年） -->
    <div class="m-mrev-filter">
      <select v-model.number="selectedYear" class="m-mrev-year">
        <option v-for="y in yearOptions" :key="y" :value="y">{{ y }} 年</option>
      </select>
    </div>

    <div v-if="loadError" class="m-mrev-empty">加载失败，请重进页面重试。</div>
    <div v-else-if="loading" class="m-mrev-empty">加载中…</div>

    <!-- 所选年份计划的进度监控（compact 紧凑卡片 + hideTrack 去顶部一级进度图），本人视角 -->
    <template v-else-if="currentPlan && detail">
      <template v-if="detail.status === 3 || detail.status === 4">
        <div class="m-mrev-plan-line">
          <b>{{ detail.planName }}</b>
          <span :class="['m-mrev-status', `st-${detail.status}`]">{{ statusName(detail.status) }}</span>
        </div>
        <div class="m-mrev-mon">
          <IdpProgressMonitor
            :key="detail.id"
            compact
            :logs="detail.logs"
            :status="detail.status"
            :strategy="detail.reviewStrategy"
            :periods="detail.periods"
            :plan="detail"
            :reviews="reviews?.periods ?? null"
            mask-self
            hide-track
            @reviewed="reloadAfterReview"
          />
        </div>
      </template>
      <div v-else class="m-mrev-empty">
        {{ detail.status === 5 ? '该计划已作废，没有复盘内容' : '该计划尚未进入执行阶段，暂无复盘' }}
      </div>
    </template>

    <div v-else-if="!loading" class="m-mrev-empty">{{ selectedYear }} 年没有您的培养计划</div>

    <IdpMobileTabbar />
  </div>
</template>

<script setup lang="ts">
/**
 * 我的复盘（移动 /m/idp/my-reviews，2027-01 新建）：对齐 PC /idp/my-reviews——
 * 年份下拉（默认当前年）+ 所选年份计划的「进度监控」内容（compact+hideTrack，本人视角
 * maskSelf，复盘可就地提交），不带顶部一级进度图。与「我的计划」构成「我的」tab 二级切换。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { getIdpMyWorkspace, getIdpPlan, getIdpReviews } from '@/api/idp'
import type { IdpPlanDetail, IdpPlanRow, IdpReviewsView } from '@/types/idp'
import IdpProgressMonitor from '@/components/idp/IdpProgressMonitor.vue'
import IdpMobileTabbar from '@/components/idp/IdpMobileTabbar.vue'

const router = useRouter()
const loading = ref(true)
const loadError = ref(false)
const myPlans = ref<IdpPlanRow[]>([])
const detail = ref<IdpPlanDetail | null>(null)
const reviews = ref<IdpReviewsView | null>(null)

const statusName = (s: number) =>
  ({ 0: '待上级填写', 1: '双方填写中', 2: '待合并', 3: '执行中', 4: '已结束', 5: '已作废' })[s] ?? '—'

/** 计划的年份：优先 periodYear（年度/季度计划），自定义周期按周期起始年归属 */
const yearOf = (p: IdpPlanRow): number => {
  if (p.periodYear != null) return Number(p.periodYear)
  const y = Number(String(p.periodStart || '').slice(0, 4))
  return Number.isFinite(y) && y > 0 ? y : new Date().getFullYear()
}

const thisYear = new Date().getFullYear()
const selectedYear = ref<number>(thisYear)

/** 年份选项：我名下有计划的年份 ∪ 当前年，倒序 */
const yearOptions = computed(() => {
  const set = new Set<number>([thisYear])
  for (const p of myPlans.value) {
    const y = yearOf(p)
    if (y) set.add(y)
  }
  return [...set].sort((a, b) => b - a)
})

/** 所选年份对应的计划：多份时取最近发起的一份（createTime 倒序） */
const currentPlan = computed(() => {
  const hit = myPlans.value.filter(p => yearOf(p) === selectedYear.value)
  hit.sort((a, b) => String(b.createTime ?? '').localeCompare(String(a.createTime ?? '')))
  return hit[0] ?? null
})

watch(yearOptions, (opts) => {
  if (!opts.includes(selectedYear.value)) selectedYear.value = opts[0] ?? thisYear
})

/** 拉取所选计划的详情 + 复盘记录（与 PC 我的复盘同口径） */
const loadPlanData = async () => {
  const p = currentPlan.value
  detail.value = null
  reviews.value = null
  // 所选年份无计划也要解除加载态（PC 版外层有 v-else-if 分支接住，移动版直接兜底）
  if (!p) {
    loading.value = false
    loadError.value = false
    return
  }
  loading.value = true
  loadError.value = false
  try {
    detail.value = await getIdpPlan(p.id)
    if (detail.value.status >= 3 && detail.value.status !== 5) {
      try {
        reviews.value = await getIdpReviews(p.id, true)
      } catch {
        reviews.value = null
      }
    }
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}

/** 首次加载由 load() 统一拉；之后年份切换再按需重拉 */
let loadedOnce = false
const load = async () => {
  loading.value = true
  loadError.value = false
  try {
    const view = await getIdpMyWorkspace()
    myPlans.value = view.myPlans
  } catch {
    loadError.value = true
    loading.value = false
    return
  }
  await loadPlanData()
  loadedOnce = true
}

watch(selectedYear, () => {
  if (loadedOnce) void loadPlanData()
})

/** 就地提交复盘后刷新详情与复盘记录（不切走页面） */
const reloadAfterReview = () => { void loadPlanData() }

onMounted(load)
</script>

<style scoped>
.m-mrev {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 16px 14px calc(70px + env(safe-area-inset-bottom));
  box-sizing: border-box;
}
.m-mrev-header h1 {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
  color: var(--color-text, #1d2129);
}
.m-mrev-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-mrev-seg {
  display: flex;
  gap: 8px;
  margin: 12px 0;
}
.m-mrev-seg-btn {
  flex: 1;
  border: 1px solid var(--color-border, #e5e6eb);
  background: var(--color-card, #fff);
  border-radius: 999px;
  padding: 8px 0;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-mrev-seg-btn.is-on {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  color: #fff;
  font-weight: 600;
}
.m-mrev-filter {
  display: flex;
  margin-bottom: 12px;
}
.m-mrev-year {
  border: 1px solid var(--color-border, #e5e6eb);
  background: var(--color-card, #fff);
  border-radius: 8px;
  padding: 8px 10px;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
}
.m-mrev-plan-line {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 12px 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
.m-mrev-plan-line b {
  font-size: 14px;
  color: var(--color-text, #1d2129);
}
.m-mrev-status {
  flex-shrink: 0;
  font-size: 12px;
  border-radius: 999px;
  padding: 1px 8px;
}
.st-3 { color: #008c1e; background: #e8ffea; }
.st-4 { color: #1d2129; background: #e5e6eb; }
.m-mrev-mon :deep(.idp-progress-track) {
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 12px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
.m-mrev-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
  line-height: 1.8;
}
</style>
