<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <button class="m-back" aria-label="返回" @click="router.back()">‹</button>
      <div class="m-idp-head-main">
        <h1>下属计划</h1>
        <p class="m-idp-sub">我担任上级的培养计划</p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else>
      <!-- M6 上级视角（04 §3.4 M6）：只放待办，非待办折叠到列表尾 -->
      <template v-for="p in todos" :key="p.id">
        <button class="m-idp-card m-idp-plan-todo" @click="goPlan(p)">
          <div class="m-idp-plan-head">
            <b>{{ p.resourceName }}</b>
            <span class="m-idp-todo-badge">{{ todoLabel(p) }}</span>
          </div>
          <p class="m-idp-sub">{{ p.planName }}</p>
          <div class="m-idp-plan-meta">
            <IdpLampBand :status="p.status" size="mini" />
            <span class="m-idp-progress">{{ p.donePeriodCount }}/{{ p.totalPeriodCount }} · {{ p.totalProgress }}%</span>
          </div>
        </button>
      </template>

      <template v-for="p in rest" :key="p.id">
        <button class="m-idp-card m-idp-plan-rest" @click="goPlan(p)">
          <div class="m-idp-plan-head">
            <b>{{ p.resourceName }}</b>
          </div>
          <p class="m-idp-sub">{{ p.planName }}</p>
          <div class="m-idp-plan-meta">
            <IdpLampBand :status="p.status" size="mini" />
            <span class="m-idp-progress">{{ p.donePeriodCount }}/{{ p.totalPeriodCount }} · {{ p.totalProgress }}%</span>
          </div>
        </button>
      </template>

      <div v-if="!plans.length" class="m-idp-empty">
        暂无由我担任上级的计划。
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * M6 上级视角（移动）：待办置顶（待填写/待合并），其余只读。
 * 动作落点暂跳 PC 版填写/合并页 —— 移动版填写/合并流程页为后续批次；
 * 详情类跳 M2（/m/idp/plan/:id）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listIdpPlans } from '@/api/idp'
import type { IdpPlanRow } from '@/types/idp'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'

const router = useRouter()
const loading = ref(true)
const plans = ref<IdpPlanRow[]>([])

/** 待上级填写(0)/待合并(2) 置顶为待办 */
const todos = computed(() => plans.value.filter(p => p.status === 0 || p.status === 2))
const rest = computed(() => plans.value.filter(p => p.status !== 0 && p.status !== 2))

const todoLabel = (p: IdpPlanRow) => (p.status === 0 ? '待填写第一部分' : '待合并')

const goPlan = (p: IdpPlanRow) => {
  // 2026-12-11 移动版填写页已补：待填写跳 H5 填写页（原来跳 PC 版，手机上没法操作）
  if (p.status === 0) router.push(`/m/idp/plan/${p.id}/part1`)
  else if (p.status === 2) router.push(`/idp/plans/${p.id}/merge`)
  else router.push(`/m/idp/plan/${p.id}`)
}

const load = async () => {
  loading.value = true
  try {
    const page = await listIdpPlans({ scope: 'subordinate', pageNum: 1, pageSize: 100 })
    plans.value = page.list
  } catch {
    plans.value = []
  } finally {
    loading.value = false
  }
}

onMounted(load)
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
  display: block;
  width: 100%;
  text-align: left;
  background: var(--color-card, #fff);
  border: none;
  border-radius: 10px;
  padding: 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
  cursor: pointer;
  box-sizing: border-box;
  font-family: inherit;
}
.m-idp-plan-todo {
  border-left: 3px solid var(--color-warning, #d25f00);
}
.m-idp-plan-rest {
  border-left: 3px solid transparent;
  opacity: 0.85;
}
.m-idp-plan-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.m-idp-plan-head b {
  font-size: 15px;
  color: var(--color-text, #1d2129);
}
.m-idp-todo-badge {
  font-size: 12px;
  color: var(--color-warning, #d25f00);
  white-space: nowrap;
}
.m-idp-plan-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 8px;
}
.m-idp-progress {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
</style>
