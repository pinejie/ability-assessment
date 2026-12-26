<template>
  <div class="idp-sub-reviews-page">
    <!-- 顶部：标题 + 右上角年份筛选（同「下属的计划」，年份默认当前年） -->
    <div class="idp-sub-reviews-head">
      <h2 class="idp-sub-reviews-title">下属的复盘</h2>
      <div v-if="subOptions.length" class="idp-sub-reviews-filters">
        <el-select v-model="selectedYear" class="idp-sub-reviews-year" style="width: 130px">
          <el-option v-for="y in yearOptions" :key="y" :label="y + ' 年'" :value="y" />
        </el-select>
      </div>
    </div>

    <!-- 下属扁平平铺：点名字切换（2026-12-22 用户定，替代下拉） -->
    <div v-if="subOptions.length" class="idp-sub-reviews-pick">
      <button
        v-for="s in subOptions"
        :key="s.resourceId"
        type="button"
        class="idp-sub-reviews-pick-item"
        :class="{ 'is-active': s.resourceId === selectedResId }"
        @click="selectedResId = s.resourceId"
      >{{ s.name }}</button>
    </div>

    <div v-if="loadError" class="idp-sub-reviews-error">
      <el-result icon="error" title="加载失败" sub-title="复盘内容没能取回来">
        <template #extra>
          <el-button type="primary" @click="load">重新加载</el-button>
        </template>
      </el-result>
    </div>

    <div v-else-if="loading" class="idp-sub-reviews-loading">加载中…</div>

    <!-- 所选下属 + 年份计划的进度监控内容（去掉顶部一级进度图），上级视角只读 -->
    <template v-else-if="currentPlan && detail">
      <IdpProgressMonitor
        v-if="detail.status === 3 || detail.status === 4"
        :key="detail.id"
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
      <el-empty
        v-else
        :description="detail.status === 5 ? '该计划已作废，没有复盘内容' : '该计划尚未进入执行阶段，暂无复盘'"
      />
    </template>

    <el-empty v-else-if="!subOptions.length" description="暂无由您担任上级的计划" />
    <el-empty v-else :description="`${selectedSubName}在 ${selectedYear} 年没有发展计划`" />
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 独立菜单「下属的复盘」页（2026-12-22 用户定）：
 * 版式同「我的复盘」——顶部标题 + 筛选，下方展示所选下属 + 年份计划的「进度监控」内容
 * （去掉顶部一级进度图 hideTrack），上级视角只读：不出现任何可操作入口（readonly）。
 * 下属取自工作台接口 subPlans（与「下属的计划」同口径），按人去重；切换下属优先落当前年，
 * 否则落到该下属最近有计划的年份；某年多份时展示其中最近发起的一份。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { getIdpMyWorkspace, getIdpPlan, getIdpReviews } from '@/api/idp'
import type { IdpPlanDetail, IdpPlanRow, IdpReviewsView } from '@/types/idp'
import IdpProgressMonitor from '@/components/idp/IdpProgressMonitor.vue'

const loading = ref(true)
const loadError = ref(false)
const subPlans = ref<IdpPlanRow[]>([])
const detail = ref<IdpPlanDetail | null>(null)
const reviews = ref<IdpReviewsView | null>(null)

/** 计划的年份：优先 periodYear（年度/季度计划），自定义周期按周期起始年归属 */
const yearOf = (p: IdpPlanRow): number => {
  if (p.periodYear != null) return Number(p.periodYear)
  const y = Number(String(p.periodStart || '').slice(0, 4))
  return Number.isFinite(y) && y > 0 ? y : new Date().getFullYear()
}

const thisYear = new Date().getFullYear()

interface SubOption {
  resourceId: number
  name: string
}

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
  if (!p) return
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
/* 内容铺满内容区（不留居中限宽）：外层 IdpLayout 已有统一页边距 */
.idp-sub-reviews-page {
  width: 100%;
}
.idp-sub-reviews-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}
.idp-sub-reviews-title {
  font-size: 20px;
  font-weight: 600;
  color: #1d2129;
  margin: 0;
}
.idp-sub-reviews-filters {
  display: flex;
  align-items: center;
  gap: 10px;
}
/* 下属平铺选择条：白底灰边，悬停浅灰，选中浅蓝底蓝字（同「下属的计划」） */
.idp-sub-reviews-pick {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
}
.idp-sub-reviews-pick-item {
  appearance: none;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 6px 14px;
  font-size: 13px;
  line-height: 1.4;
  color: #4e5969;
  background: #ffffff;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.idp-sub-reviews-pick-item:hover {
  background: #f5f7fa;
  color: #1d2129;
}
.idp-sub-reviews-pick-item.is-active {
  background: #eff4ff;
  border-color: #2563eb;
  color: #2563eb;
  font-weight: 500;
}
.idp-sub-reviews-loading {
  text-align: center;
  color: #86909c;
  padding: 48px 0;
  font-size: 14px;
}
.idp-sub-reviews-error {
  margin-top: 24px;
}
</style>