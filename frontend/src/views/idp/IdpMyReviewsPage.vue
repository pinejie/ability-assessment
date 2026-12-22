<template>
  <div class="idp-my-reviews-page">
    <!-- 顶部：标题 + 右上角年份筛选（同「我的计划」：默认当前年） -->
    <div class="idp-my-reviews-head">
      <h2 class="idp-my-reviews-title">我的复盘</h2>
      <el-select v-model="selectedYear" class="idp-my-reviews-year" style="width: 130px">
        <el-option v-for="y in yearOptions" :key="y" :label="y + ' 年'" :value="y" />
      </el-select>
    </div>

    <div v-if="loadError" class="idp-my-reviews-error">
      <el-result icon="error" title="加载失败" sub-title="复盘内容没能取回来">
        <template #extra>
          <el-button type="primary" @click="load">重新加载</el-button>
        </template>
      </el-result>
    </div>

    <div v-else-if="loading" class="idp-my-reviews-loading">加载中…</div>

    <!-- 所选年份计划的进度监控内容（去掉顶部一级进度图），本人视角 -->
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
        mask-self
        hide-track
        @reviewed="reloadAfterReview"
      />
      <el-empty
        v-else
        :description="detail.status === 5 ? '该计划已作废，没有复盘内容' : '该计划尚未进入执行阶段，暂无复盘'"
      />
    </template>

    <el-empty v-else :description="`${selectedYear} 年没有您的培养计划`" />
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 独立菜单「我的复盘」页（2026-12-21 用户定）：
 * 版式同「我的计划」——顶部标题 + 年份下拉（默认当前年），下方展示所选年份计划的
 * 「进度监控」内容（本人视角），只去掉顶部一级进度图（hideTrack）：
 * 保留复盘区间时间轨 + 执行跟踪的复盘表格（当前区间可就地填写提交 / 已复盘只读）+ 整体总结。
 * 计划已结束（状态 4）：显示结束信息与各复盘节点情况（可展开看每期复盘）。
 * 未进入执行（状态 0/1/2）或已作废（5）：展示提示，不渲染进度监控。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { getIdpMyWorkspace, getIdpPlan, getIdpReviews } from '@/api/idp'
import type { IdpPlanDetail, IdpPlanRow, IdpReviewsView } from '@/types/idp'
import IdpProgressMonitor from '@/components/idp/IdpProgressMonitor.vue'

const loading = ref(true)
const loadError = ref(false)
const myPlans = ref<IdpPlanRow[]>([])
const detail = ref<IdpPlanDetail | null>(null)
const reviews = ref<IdpReviewsView | null>(null)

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

/** 拉取所选计划的详情 + 复盘记录（与详情页同口径） */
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

/** 年份切换 → 重新拉所选计划的详情与复盘记录 */
watch(selectedYear, () => {
  if (loadedOnce) void loadPlanData()
})

/** 就地提交复盘后刷新详情与复盘记录（不切走页面） */
const reloadAfterReview = () => { void loadPlanData() }

onMounted(load)
</script>

<style scoped>
/* 内容铺满内容区（不留居中限宽）：外层 IdpLayout 已有统一页边距 */
.idp-my-reviews-page {
  width: 100%;
}
.idp-my-reviews-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}
.idp-my-reviews-title {
  font-size: 20px;
  font-weight: 600;
  color: #1d2129;
  margin: 0;
}
.idp-my-reviews-loading {
  text-align: center;
  color: #86909c;
  padding: 48px 0;
  font-size: 14px;
}
.idp-my-reviews-error {
  margin-top: 24px;
}
</style>