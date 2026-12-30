<template>
  <div class="m-mine">
    <header class="m-mine-header">
      <h1>我的</h1>
      <p class="m-mine-sub">我的计划与区间复盘</p>
    </header>

    <!-- 页内二级切换（对齐 PC「我的计划 | 我的复盘」两菜单）：seg 走路由，深链可落 -->
    <div class="m-mine-seg" role="tablist">
      <button class="m-mine-seg-btn is-on" role="tab" aria-selected="true">我的计划</button>
      <button class="m-mine-seg-btn" role="tab" aria-selected="false" @click="router.push('/m/idp/my-reviews')">我的复盘</button>
    </div>

    <div v-if="loading" class="m-mine-empty">加载中…</div>

    <template v-else>
      <!-- 计划卡片（灯带 + 总进度 + 区间入口）——版式沿用原 M1 -->
      <div v-for="p in plans" :key="p.id" class="m-mine-card" @click="goPlan(p)">
        <div class="m-mine-card-head">
          <b class="m-mine-card-title">{{ p.planName }}</b>
          <span :class="['m-mine-status', `st-${p.status}`]">{{ statusName(p.status) }}</span>
        </div>
        <div class="m-mine-card-lamp">
          <IdpLampBand :status="p.status" :end-type="p.endType" size="mini" />
        </div>
        <div class="m-mine-progress">
          <div class="m-mine-progress-bar">
            <div class="m-mine-progress-fill" :style="{ width: (p.totalProgress || 0) + '%' }" />
          </div>
          <span class="m-mine-progress-num">{{ p.donePeriodCount || 0 }}/{{ p.totalPeriodCount || 0 }} · {{ p.totalProgress || 0 }}%</span>
        </div>
        <div class="m-mine-card-foot">
          <span>{{ p.periodStart }} ~ {{ p.periodEnd }}</span>
          <span v-if="p.currentPeriodEnd && p.status === 3" class="m-mine-due">
            本区间截止 {{ p.currentPeriodEnd }}
          </span>
        </div>
      </div>

      <div v-if="!plans.length" class="m-mine-empty">
        还没有发展计划，由 HR 发起后出现在这里。
      </div>

      <!-- 责任人待评入口（也兼上级待办，跨身份列表） -->
      <button class="m-mine-entry" @click="goResponsible">
        待确认的任务
        <span v-if="respCount" class="m-mine-entry-count">{{ respCount }}</span>
      </button>
    </template>

    <IdpMobileTabbar />
  </div>
</template>

<script setup lang="ts">
/**
 * 我的计划（移动 /m/idp/my-plans，2027-01 入口重规划）：原 /m/idp/my-plan 平移挂壳，
 * 与「我的复盘」（/m/idp/my-reviews）构成「我的」tab 页内二级切换，对齐 PC 两菜单。
 * 版式沿用旧 M1（灯带卡片+总进度+待评入口），数据口径不变。
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listIdpPlans, listIdpResponsibleTasks } from '@/api/idp'
import type { IdpPlanRow } from '@/types/idp'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpMobileTabbar from '@/components/idp/IdpMobileTabbar.vue'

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

// 本人计划列表=本人视角：详情带 ?maskSelf=1（与 PC 我的计划页 mask-self 常开同口径），
// 否则 reviews 按 non-maskSelf 拉 → canSelfReview=false → 当前区间只能看不能填（2027-01 用户反馈修复）
const goPlan = (p: IdpPlanRow) => router.push(`/m/idp/plan/${p.id}?maskSelf=1`)
const goResponsible = () => router.push('/m/idp/responsible')
</script>

<style scoped>
.m-mine {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 16px 14px calc(70px + env(safe-area-inset-bottom));
  box-sizing: border-box;
}
.m-mine-header h1 {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
  color: var(--color-text, #1d2129);
}
.m-mine-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-mine-seg {
  display: flex;
  gap: 8px;
  margin: 12px 0;
}
.m-mine-seg-btn {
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
.m-mine-seg-btn.is-on {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  color: #fff;
  font-weight: 600;
}
.m-mine-card {
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
  cursor: pointer;
}
.m-mine-card-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 8px;
}
.m-mine-card-title {
  font-size: 15px;
  color: var(--color-text, #1d2129);
  line-height: 1.4;
}
.m-mine-status {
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
.m-mine-card-lamp {
  margin: 8px 0;
}
.m-mine-progress {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
.m-mine-progress-bar {
  flex: 1;
  height: 6px;
  border-radius: 3px;
  background: var(--color-border, #e5e6eb);
  overflow: hidden;
}
.m-mine-progress-fill {
  height: 100%;
  background: var(--color-primary, #2563eb);
  border-radius: 3px;
}
.m-mine-progress-num {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.m-mine-card-foot {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  flex-wrap: wrap;
  gap: 4px;
}
.m-mine-due {
  color: #d25f00;
}
.m-mine-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
.m-mine-entry {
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
  font-family: inherit;
}
.m-mine-entry-count {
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
