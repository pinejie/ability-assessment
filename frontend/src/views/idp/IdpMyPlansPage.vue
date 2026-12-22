<template>
  <div class="idp-my-plans-page">
    <!-- 顶部：标题 + 右上角年份筛选（默认当前年） -->
    <div class="idp-my-plans-head">
      <h2 class="idp-my-plans-title">我的计划</h2>
      <el-select v-model="selectedYear" class="idp-my-plans-year" style="width: 130px">
        <el-option v-for="y in yearOptions" :key="y" :label="y + ' 年'" :value="y" />
      </el-select>
    </div>

    <div v-if="loadError" class="idp-my-plans-error">
      <el-result icon="error" title="加载失败" sub-title="我的计划没能取回来">
        <template #extra>
          <el-button type="primary" @click="load">重新加载</el-button>
        </template>
      </el-result>
    </div>

    <div v-else-if="loading" class="idp-my-plans-loading">加载中…</div>

    <!-- 所选年份的计划详情（= 原「详情」页整套内容：进度监控 / 发展计划 / 复盘记录） -->
    <IdpPlanDetailBody
      v-else-if="currentPlan"
      :key="currentPlan.id"
      :plan-id="currentPlan.id"
      mask-self
    />

    <el-empty v-else :description="`${selectedYear} 年没有您的培养计划`" />
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 独立菜单「我的计划」页（2026-12-19 重新规划，用户定）：
 * 不再是一张列表——页面右上角选年份（默认当前年），下方直接展示所选年份计划的详情内容
 * （与点「详情」进去的 IdpPlanDetail 同一份 IdpPlanDetailBody，个人视角脱敏）。
 * 某年有多份计划时展示其中最近发起的一份（当前口径：同一人同一年度同一份）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { getIdpMyWorkspace } from '@/api/idp'
import type { IdpPlanRow } from '@/types/idp'
import IdpPlanDetailBody from '@/components/idp/IdpPlanDetailBody.vue'

const loading = ref(true)
const loadError = ref(false)
const myPlans = ref<IdpPlanRow[]>([])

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

// 默认当前年；若当前年没计划但名下有其它年份的计划，仍停留当前年（显示「该年没有计划」空态）
watch(yearOptions, (opts) => {
  if (!opts.includes(selectedYear.value)) selectedYear.value = opts[0] ?? thisYear
})

const load = async () => {
  loading.value = true
  loadError.value = false
  try {
    const view = await getIdpMyWorkspace()
    myPlans.value = view.myPlans
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
/* 内容铺满内容区（不留居中限宽）：外层 IdpLayout 已有统一页边距 */
.idp-my-plans-page {
  width: 100%;
}
.idp-my-plans-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}
.idp-my-plans-title {
  font-size: 20px;
  font-weight: 600;
  color: #1d2129;
  margin: 0;
}
.idp-my-plans-loading {
  text-align: center;
  color: #86909c;
  padding: 48px 0;
  font-size: 14px;
}
.idp-my-plans-error {
  margin-top: 24px;
}
</style>