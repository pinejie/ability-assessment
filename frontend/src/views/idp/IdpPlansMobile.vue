<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <div class="m-idp-head-main">
        <h1>人才发展</h1>
        <p class="m-idp-sub">全部计划（HR 视角）</p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else>
      <button v-for="p in plans" :key="p.id" class="m-idp-card m-idp-plan" @click="router.push(`/m/idp/plan/${p.id}`)">
        <div class="m-idp-plan-head">
          <b>{{ p.resourceName }}</b>
          <IdpStatusTag :status="p.status" />
        </div>
        <p class="m-idp-sub">{{ p.planName }}</p>
        <div class="m-idp-plan-meta">
          <IdpLampBand :status="p.status" size="mini" />
          <span class="m-idp-progress">{{ p.donePeriodCount }}/{{ p.totalPeriodCount }} · {{ p.totalProgress }}%</span>
        </div>
        <p v-if="p.pendingFlag" class="m-idp-pending">⚠ {{ p.pendingFlag }}</p>
      </button>

      <div v-if="!plans.length" class="m-idp-empty">暂无计划。</div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * /m/idp/plans：notifyHr（S4 收口/逾期）推送的移动落点，简化列表。
 * 非管理端，不做筛选/分页控件——最新 100 条，点卡片进 M2。
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listIdpPlans } from '@/api/idp'
import type { IdpPlanRow } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'

const router = useRouter()
const loading = ref(true)
const plans = ref<IdpPlanRow[]>([])

const load = async () => {
  loading.value = true
  try {
    const page = await listIdpPlans({ scope: 'all', pageNum: 1, pageSize: 100 })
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
  margin-bottom: 14px;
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
.m-idp-pending {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--color-warning, #d25f00);
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
</style>
