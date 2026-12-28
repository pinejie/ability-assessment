<template>
  <div class="m-srev">
    <header class="m-srev-header">
      <h1>下属</h1>
      <p class="m-srev-sub">我担任上级的培养计划</p>
    </header>

    <div class="m-srev-seg" role="tablist">
      <button class="m-srev-seg-btn" role="tab" aria-selected="false" @click="router.push('/m/idp/sub-plans')">下属的计划</button>
      <button class="m-srev-seg-btn is-on" role="tab" aria-selected="true">下属的复盘</button>
    </div>

    <template v-if="subOptions.length">
      <!-- 下属扁平平铺（同 PC sub-reviews：点名字切换）+ 年份下拉 -->
      <div class="m-srev-pick">
        <button
          v-for="s in subOptions"
          :key="s.resourceId"
          type="button"
          class="m-srev-pick-item"
          :class="{ 'is-active': s.resourceId === selectedResId }"
          @click="selectedResId = s.resourceId"
        >{{ s.name }}</button>
      </div>
      <div class="m-srev-filter">
        <select v-model.number="selectedYear" class="m-srev-year">
          <option v-for="y in yearOptions" :key="y" :value="y">{{ y }} 年</option>
        </select>
      </div>
    </template>

    <div v-if="loadError" class="m-srev-empty">加载失败，请重进页面重试。</div>
    <div v-else-if="loading" class="m-srev-empty">加载中…</div>

    <!-- 所选下属 + 年份计划的进度监控（compact+hideTrack），上级视角只读不脱敏 -->
    <template v-else-if="currentPlan && detail">
      <template v-if="detail.status === 3 || detail.status === 4">
        <div class="m-srev-plan-line">
          <b>{{ detail.resourceName }} · {{ detail.planName }}</b>
          <span :class="['m-srev-status', `st-${detail.status}`]">{{ statusName(detail.status) }}</span>
        </div>
        <div class="m-srev-mon">
          <IdpProgressMonitor
            :key="detail.id"
            compact
            :logs="detail.logs"
            :status="detail.status"
            :strategy="detail.reviewStrategy"
            :periods="detail.periods"
            :plan="detail"
            :reviews="reviews?.periods ?? null"
            hide-track
            readonly
            always-show-responsible
          />
        </div>
      </template>
      <div v-else class="m-srev-empty">
        {{ detail.status === 5 ? '该计划已作废，没有复盘内容' : '该计划尚未进入执行阶段，暂无复盘' }}
      </div>
    </template>

    <div v-else-if="!loading && !subOptions.length" class="m-srev-empty">
      暂无由您担任上级的计划。<br>
      <span style="font-size:12px">有下属成员后，这里可以查看他们的复盘</span>
    </div>
    <div v-else-if="!loading" class="m-srev-empty">{{ selectedSubName }}在 {{ selectedYear }} 年没有发展计划</div>

    <IdpMobileTabbar />
  </div>
</template>

<script setup lang="ts">
/**
 * 下属的复盘（移动 /m/idp/sub-reviews，2027-01 新建）：对齐 PC /idp/sub-reviews——
 * 下属 chips 平铺 + 年份下拉，所选下属+年份计划的「进度监控」内容（compact+hideTrack，
 * 上级视角只读 readonly + alwaysShowResponsible，不脱敏 maskSelf=false）。
 * 下属取自工作台接口 subPlans（与「下属的计划」同口径），按人去重；切换下属优先落当前年。
 * 与「下属的计划」构成「下属」tab 页内二级切换。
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
const subPlans = ref<IdpPlanRow[]>([])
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

interface SubOption { resourceId: number; name: string }

/** 下属选项：subPlans 按培养对象去重（保持接口返回顺序） */
const subOptions = computed<SubOption[]>(() => {
  const seen = new Map<number, string>()
  for (const p of subPlans.value) {
    if (!seen.has(p.resourceId)) seen.set(p.resourceId, p.resourceName || `#${p.resourceId}`)
  }
  return [...seen.entries()].map(([resourceId, name]) => ({ resourceId, name }))
})

const selectedResId = ref<number | null>(null)
const selectedYear = ref<number>(thisYear)

/** 所选下属名下的全部计划 */
const selectedSubPlans = computed(() =>
  selectedResId.value == null
    ? []
    : subPlans.value.filter(p => p.resourceId === selectedResId.value),
)

/** 年份选项：所选下属名下有计划的年份 ∪ 当前年，倒序 */
const yearOptions = computed(() => {
  const set = new Set<number>([thisYear])
  for (const p of selectedSubPlans.value) {
    const y = yearOf(p)
    if (y > 0) set.add(y)
  }
  return [...set].sort((a, b) => b - a)
})

/** 所选下属最近有计划的年份（当前年没计划时的默认落点） */
const latestPlanYear = computed(() => {
  const years = selectedSubPlans.value.map(yearOf).filter(y => y > 0)
  return years.length ? Math.max(...years) : thisYear
})

/** 所选下属 + 年份对应的计划：多份时取最近发起的一份（createTime 倒序） */
const currentPlan = computed(() => {
  const hit = selectedSubPlans.value.filter(p => yearOf(p) === selectedYear.value)
  hit.sort((a, b) => String(b.createTime ?? '').localeCompare(String(a.createTime ?? '')))
  return hit[0] ?? null
})

const selectedSubName = computed(
  () => subOptions.value.find(s => s.resourceId === selectedResId.value)?.name ?? '该下属',
)

/** 拉取所选计划的详情 + 复盘记录（上级视角不脱敏：maskSelf=false） */
const loadPlanData = async () => {
  const p = currentPlan.value
  detail.value = null
  reviews.value = null
  // 所选下属/年份无计划也要解除加载态（否则卡在「加载中」）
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
        reviews.value = await getIdpReviews(p.id, false)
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

/** 切换下属：优先落当前年（该下属今年有计划时），否则落到最近有计划的年份 */
watch(selectedResId, () => {
  const hasThisYear = selectedSubPlans.value.some(p => yearOf(p) === thisYear)
  selectedYear.value = hasThisYear ? thisYear : latestPlanYear.value
})

/** 首次加载由 load() 统一拉；之后筛选切换再按需重拉 */
let loadedOnce = false
const load = async () => {
  loading.value = true
  loadError.value = false
  try {
    const view = await getIdpMyWorkspace()
    subPlans.value = view.subPlans
    if (!subOptions.value.some(s => s.resourceId === selectedResId.value)) {
      selectedResId.value = subOptions.value[0]?.resourceId ?? null
    } else {
      const hasThisYear = selectedSubPlans.value.some(p => yearOf(p) === thisYear)
      selectedYear.value = hasThisYear ? thisYear : latestPlanYear.value
    }
  } catch {
    loadError.value = true
    loading.value = false
    return
  }
  await loadPlanData()
  loadedOnce = true
}

/** 下属 / 年份切换 → 重新拉所选计划的详情与复盘记录 */
watch([selectedResId, selectedYear], () => {
  if (loadedOnce) void loadPlanData()
})

onMounted(load)
</script>

<style scoped>
.m-srev {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 16px 14px calc(70px + env(safe-area-inset-bottom));
  box-sizing: border-box;
}
.m-srev-header h1 {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
  color: var(--color-text, #1d2129);
}
.m-srev-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-srev-seg {
  display: flex;
  gap: 8px;
  margin: 12px 0;
}
.m-srev-seg-btn {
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
.m-srev-seg-btn.is-on {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  color: #fff;
  font-weight: 600;
}
.m-srev-pick {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  margin-bottom: 10px;
  padding-bottom: 2px;
}
.m-srev-pick-item {
  flex-shrink: 0;
  border: 1px solid var(--color-border, #e5e6eb);
  background: var(--color-card, #fff);
  border-radius: 999px;
  padding: 6px 14px;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
  min-height: 32px;
}
.m-srev-pick-item.is-active {
  background: var(--color-primary-light, #eff4ff);
  border-color: var(--color-primary, #2563eb);
  color: var(--color-primary, #2563eb);
  font-weight: 600;
}
.m-srev-filter {
  display: flex;
  margin-bottom: 12px;
}
.m-srev-year {
  border: 1px solid var(--color-border, #e5e6eb);
  background: var(--color-card, #fff);
  border-radius: 8px;
  padding: 8px 10px;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
}
.m-srev-plan-line {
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
.m-srev-plan-line b {
  font-size: 14px;
  color: var(--color-text, #1d2129);
}
.m-srev-status {
  flex-shrink: 0;
  font-size: 12px;
  border-radius: 999px;
  padding: 1px 8px;
}
.st-3 { color: #008c1e; background: #e8ffea; }
.st-4 { color: #1d2129; background: #e5e6eb; }
.m-srev-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
  line-height: 1.8;
}
</style>
