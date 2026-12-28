<template>
  <div class="m-sub">
    <header class="m-sub-header">
      <h1>下属</h1>
      <p class="m-sub-sub">我担任上级的培养计划</p>
    </header>

    <!-- 页内二级切换（对齐 PC「下属的计划 | 下属的复盘」两菜单） -->
    <div class="m-sub-seg" role="tablist">
      <button class="m-sub-seg-btn is-on" role="tab" aria-selected="true">下属的计划</button>
      <button class="m-sub-seg-btn" role="tab" aria-selected="false" @click="router.push('/m/idp/sub-reviews')">下属的复盘</button>
    </div>

    <div v-if="loading" class="m-sub-empty">加载中…</div>

    <template v-else>
      <!-- M6 上级视角（04 §3.4 M6）：只放待办，非待办折叠到列表尾 -->
      <template v-for="p in todos" :key="p.id">
        <button class="m-sub-card m-sub-plan-todo" @click="goPlan(p)">
          <div class="m-sub-card-head">
            <b>{{ p.resourceName }}</b>
            <span class="m-sub-todo-badge">{{ todoLabel(p) }}</span>
          </div>
          <p class="m-sub-plan-name">{{ p.planName }}</p>
          <div class="m-sub-plan-meta">
            <IdpLampBand :status="p.status" size="mini" />
            <span class="m-sub-progress">{{ p.donePeriodCount }}/{{ p.totalPeriodCount }} · {{ p.totalProgress }}%</span>
          </div>
        </button>
      </template>

      <template v-for="p in rest" :key="p.id">
        <button class="m-sub-card m-sub-plan-rest" @click="goPlan(p)">
          <div class="m-sub-card-head">
            <b>{{ p.resourceName }}</b>
          </div>
          <p class="m-sub-plan-name">{{ p.planName }}</p>
          <div class="m-sub-plan-meta">
            <IdpLampBand :status="p.status" size="mini" />
            <span class="m-sub-progress">{{ p.donePeriodCount }}/{{ p.totalPeriodCount }} · {{ p.totalProgress }}%</span>
          </div>
        </button>
      </template>

      <div v-if="!plans.length" class="m-sub-empty">
        暂无由我担任上级的计划。<br>
        <span style="font-size:12px">有下属成员后，这里可以查看他们的计划</span>
      </div>
    </template>

    <IdpMobileTabbar />
  </div>
</template>

<script setup lang="ts">
/**
 * 下属的计划（移动 /m/idp/sub-plans，2027-01 入口重规划）：原 /m/idp/supervisor 平移挂壳，
 * 与「下属的复盘」（/m/idp/sub-reviews）构成「下属」tab 页内二级切换，对齐 PC 两菜单。
 * M6 上级视角口径不变：待办置顶（待填写/待合并），其余只读。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listIdpPlans } from '@/api/idp'
import type { IdpPlanRow } from '@/types/idp'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpMobileTabbar from '@/components/idp/IdpMobileTabbar.vue'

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
  else if (p.status === 2) router.push(`/m/idp/plan/${p.id}/merge`)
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
.m-sub {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 16px 14px calc(70px + env(safe-area-inset-bottom));
  box-sizing: border-box;
}
.m-sub-header h1 {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
  color: var(--color-text, #1d2129);
}
.m-sub-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-sub-seg {
  display: flex;
  gap: 8px;
  margin: 12px 0;
}
.m-sub-seg-btn {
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
.m-sub-seg-btn.is-on {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  color: #fff;
  font-weight: 600;
}
.m-sub-card {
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
.m-sub-plan-todo {
  border-left: 3px solid var(--color-warning, #d25f00);
}
.m-sub-plan-rest {
  border-left: 3px solid transparent;
  opacity: 0.85;
}
.m-sub-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.m-sub-card-head b {
  font-size: 15px;
  color: var(--color-text, #1d2129);
}
.m-sub-todo-badge {
  font-size: 12px;
  color: var(--color-warning, #d25f00);
  white-space: nowrap;
}
.m-sub-plan-name {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-sub-plan-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 8px;
}
.m-sub-progress {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-sub-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
  line-height: 1.8;
}
</style>
