<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <h1>我的计划</h1>
      <p class="m-idp-sub">人才发展计划与区间复盘</p>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else>
      <!-- 计划卡片（灯带 + 总进度 + 区间入口） -->
      <div v-for="p in plans" :key="p.id" class="m-idp-card" @click="goPlan(p)">
        <div class="m-idp-card-head">
          <b class="m-idp-card-title">{{ p.planName }}</b>
          <span :class="['m-idp-status', `st-${p.status}`]">{{ statusName(p.status) }}</span>
        </div>
        <div class="m-idp-card-lamp">
          <IdpLampBand :status="p.status" :end-type="p.endType" size="mini" />
        </div>
        <div class="m-idp-progress">
          <div class="m-idp-progress-bar">
            <div class="m-idp-progress-fill" :style="{ width: (p.totalProgress || 0) + '%' }" />
          </div>
          <span class="m-idp-progress-num">{{ p.donePeriodCount || 0 }}/{{ p.totalPeriodCount || 0 }} · {{ p.totalProgress || 0 }}%</span>
        </div>
        <div class="m-idp-card-foot">
          <span>{{ p.periodStart }} ~ {{ p.periodEnd }}</span>
          <span v-if="p.currentPeriodEnd && p.status === 3" class="m-idp-due">
            本区间截止 {{ p.currentPeriodEnd }}
          </span>
        </div>
      </div>

      <div v-if="!plans.length" class="m-idp-empty">
        还没有发展计划，由 HR 发起后出现在这里。
      </div>

      <!-- 责任人待评入口（也兼上级待办，跨身份列表） -->
      <button class="m-idp-entry" @click="goResponsible">
        待我评价的任务
        <span v-if="respCount" class="m-idp-entry-count">{{ respCount }}</span>
      </button>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * M1 我的计划（移动）：计划卡片（灯带+总进度）+ 责任人/上级待办入口。
 * 落点 = 推送消息 mobile_url（本人各状态都回这里再分流）。
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listIdpPlans, listIdpResponsibleTasks } from '@/api/idp'
import type { IdpPlanRow } from '@/types/idp'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'

const router = useRouter()
const loading = ref(true)
const plans = ref<IdpPlanRow[]>([])
const respCount = ref(0)

const statusName = (s: number) =>
  ({ 0: '待上级填写', 1: '双方填写中', 2: '待合并', 3: '执行中', 4: '已结束', 5: '已作废' })[s] ?? '—'

const load = async () => {
  loading.value = true
  try {
    // 本人视角：自己的计划（scope=mine）
    const mine = await listIdpPlans({ scope: 'mine', pageNum: 1, pageSize: 50 })
    plans.value = mine.list
    try {
      const tasks = await listIdpResponsibleTasks()
      respCount.value = tasks.filter(t => !t.evaluated).length
    } catch {
      respCount.value = 0
    }
  } finally {
    loading.value = false
  }
}

onMounted(load)

const goPlan = (p: IdpPlanRow) => router.push(`/m/idp/plan/${p.id}`)
const goResponsible = () => router.push('/m/idp/responsible')
</script>

<style scoped>
.m-idp {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 16px 14px 32px;
  box-sizing: border-box;
}
.m-idp-header {
  margin-bottom: 14px;
}
.m-idp-header h1 {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
  color: var(--color-text, #1d2129);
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
  font-size: 14px;
}
.m-idp-card {
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
  cursor: pointer;
}
.m-idp-card-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 8px;
}
.m-idp-card-title {
  font-size: 15px;
  color: var(--color-text, #1d2129);
  line-height: 1.4;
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
.st-5 { color: #c9252c; background: #ffece8; }
.m-idp-card-lamp {
  margin: 8px 0;
}
.m-idp-progress {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
.m-idp-progress-bar {
  flex: 1;
  height: 6px;
  border-radius: 3px;
  background: var(--color-border, #e5e6eb);
  overflow: hidden;
}
.m-idp-progress-fill {
  height: 100%;
  background: var(--color-primary, #2563eb);
  border-radius: 3px;
}
.m-idp-progress-num {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.m-idp-card-foot {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  flex-wrap: wrap;
  gap: 4px;
}
.m-idp-due {
  color: #d25f00;
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
.m-idp-entry {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  margin-top: 6px;
  padding: 14px 16px;
  border: none;
  border-radius: 10px;
  background: var(--color-card, #fff);
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
  font-size: 15px;
  color: var(--color-text, #1d2129);
  cursor: pointer;
  min-height: 48px;
  box-sizing: border-box;
}
.m-idp-entry-count {
  min-width: 22px;
  height: 22px;
  line-height: 22px;
  text-align: center;
  border-radius: 11px;
  background: var(--color-danger, #f53f3f);
  color: #fff;
  font-size: 12px;
  padding: 0 6px;
}
</style>
