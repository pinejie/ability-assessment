<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <button class="m-back" aria-label="返回" @click="router.back()">‹</button>
      <div class="m-idp-head-main">
        <h1>{{ detail?.planName || '计划详情' }}</h1>
        <p v-if="detail" class="m-idp-sub">
          {{ statusName(detail.status) }} · 进度 {{ detail.donePeriodCount }}/{{ detail.totalPeriodCount }}
        </p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else-if="detail">
      <!-- 区间列表（灯带旁的区间表，04 §3.4 过程跟踪） -->
      <div class="m-idp-card">
        <div class="m-idp-card-title-row">
          <b>复盘区间</b>
          <span class="m-idp-progress-num">{{ detail.donePeriodCount }}/{{ detail.totalPeriodCount }} · {{ detail.totalProgress || 0 }}%</span>
        </div>
        <div v-for="p in detail.periods" :key="p.id" class="m-idp-period">
          <span class="m-idp-period-no">区间{{ p.periodNo }}</span>
          <span class="m-idp-period-dates">{{ p.periodStart }} ~ {{ p.periodEnd }}</span>
          <span :class="['m-idp-period-status', periodCls(p.status)]">{{ periodName(p.status) }}</span>
          <button
            v-if="p.status === 1"
            class="m-idp-period-btn"
            @click="goReview(p.id)"
          >复盘</button>
        </div>
      </div>

      <!-- 上级待办（待上级填写/待合并） -->
      <button
        v-if="isLeader && detail.status === 0"
        class="m-idp-action is-primary"
        @click="router.push(`/m/idp/plan/${planId}/part1`)"
      >填写第一部分</button>
      <button
        v-if="isLeader && detail.status === 2"
        class="m-idp-action is-primary"
        @click="router.push(`/m/idp/plan/${planId}?merge=1`)"
      >去合并</button>
      <!-- 双方填写中：上级自己那份也要填（移动填写页后续批次，暂走 PC 版整页） -->
      <button
        v-if="isLeader && detail.status === 1"
        class="m-idp-action is-primary"
        @click="router.push(`/idp/plans/${planId}/fill`)"
      >填写发展计划</button>

      <!-- 发展计划明细（按能力项分组的明细卡） -->
      <div v-if="detail.details?.length">
        <h2 class="m-idp-section-title">发展计划</h2>
        <div v-for="d in detail.details" :key="d.id" class="m-idp-card">
          <div class="m-idp-card-head">
            <b class="m-idp-card-title">{{ d.itemName }}</b>
            <span :class="['m-idp-status', taskCls(d.status)]">{{ taskName(d.status) }}</span>
          </div>
          <p class="m-idp-card-cat">{{ catName(d.category) }}</p>
          <p class="m-idp-card-content">{{ d.content }}</p>
          <p class="m-idp-card-measure">衡量：{{ d.measure }}</p>
          <div class="m-idp-card-foot">
            <span>完成 {{ d.dueDate || '—' }}</span>
            <span>{{ d.owners?.map(o => o.name).join('、') }}</span>
          </div>
        </div>
      </div>

      <!-- 发展目标（执行前） -->
      <template v-if="!detail.details?.length && detail.goals?.length">
        <h2 class="m-idp-section-title">发展目标</h2>
        <div class="m-idp-card">
          <ol class="m-idp-goal-list">
            <li v-for="g in detail.goals" :key="g.sort">{{ g.content }}</li>
          </ol>
          <ul class="m-idp-item-list">
            <li v-for="pi in detail.planItems" :key="pi.id">
              {{ pi.itemName }}（{{ pi.currentLevelName || '暂无' }} → {{ pi.targetLevelName || '—' }}）
            </li>
          </ul>
        </div>
      </template>

      <!-- 复盘记录（详情页 M2 兼复盘引用） -->
      <template v-if="reviews?.periods?.length">
        <h2 class="m-idp-section-title">复盘记录</h2>
        <div v-for="p in reviews.periods" :key="p.periodId" class="m-idp-card">
          <div class="m-idp-card-head">
            <b class="m-idp-card-title">区间{{ p.periodNo }}</b>
            <span :class="['m-idp-status', periodCls(p.status)]">{{ periodName(p.status) }}</span>
          </div>
          <p v-if="p.selfReview" class="m-idp-card-content">
            {{ p.selfReview.content || '已提交复盘' }}
          </p>
          <p v-else class="m-idp-card-content">尚未提交复盘</p>
        </div>
      </template>
    </template>

    <div v-else class="m-idp-empty">计划不存在或无权查看。</div>
  </div>
</template>

<script setup lang="ts">
/**
 * M2 计划详情（移动）：区间列表 + 上级待办入口 + 明细卡 + 复盘记录。
 * 本人/上级/责任人共用（推送 mobile_url 都指向 /m/idp/plan/:id）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getIdpPlan, getIdpReviews } from '@/api/idp'
import type { IdpPlanDetail, IdpReviewsView } from '@/types/idp'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const planId = computed(() => Number(route.params.id))

const loading = ref(true)
const detail = ref<IdpPlanDetail | null>(null)
const reviews = ref<IdpReviewsView | null>(null)

const isLeader = computed(() =>
  !!detail.value && userStore.user?.resourceId === detail.value.leaderResourceId,
)

const statusName = (s: number) =>
  ({ 0: '待上级填写', 1: '双方填写中', 2: '待合并', 3: '执行中', 4: '已结束', 5: '已作废' })[s] ?? '—'
const periodName = (s: number) =>
  ({ 0: '未开始', 1: '进行中', 2: '已提交', 3: '已逾期' })[s] ?? '—'
const periodCls = (s: number) =>
  ({ 0: 'st-0', 1: 'st-1', 2: 'st-3', 3: 'st-2' })[s] ?? ''
const taskName = (s?: number) =>
  ({ 0: '进行中', 1: '已完成', 2: '已逾期', 3: '逾期完成' })[s ?? 0] ?? '—'
const taskCls = (s?: number) =>
  ({ 0: 'st-1', 1: 'st-3', 2: 'st-2', 3: 'st-4' })[s ?? 0] ?? ''
const catName = (c: number) =>
  ({ 1: '在岗历练', 2: '他人辅导', 3: '课堂学习' })[c] ?? ''

const load = async () => {
  loading.value = true
  try {
    detail.value = await getIdpPlan(planId.value)
    if (detail.value.status >= 3) {
      try {
        reviews.value = await getIdpReviews(planId.value)
      } catch { reviews.value = null }
    }
  } catch {
    detail.value = null
  } finally {
    loading.value = false
  }
}

onMounted(load)

const goReview = (periodId: number) =>
  router.push(`/m/idp/review/${planId.value}?periodId=${periodId}`)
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
  color: var(--color-text, #1d2129);
  line-height: 1.3;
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
.m-idp-section-title {
  font-size: 15px;
  font-weight: 500;
  margin: 18px 0 8px;
  color: var(--color-text, #1d2129);
}
.m-idp-card {
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
.m-idp-card-title-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
  font-size: 15px;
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
.m-idp-period {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
  border-top: 1px solid var(--color-border, #e5e6eb);
  font-size: 13px;
  flex-wrap: wrap;
}
.m-idp-period:first-of-type {
  border-top: none;
}
.m-idp-period-no {
  font-weight: 500;
  color: var(--color-text, #1d2129);
  flex-shrink: 0;
}
.m-idp-period-dates {
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-period-status {
  font-size: 12px;
}
.m-idp-period-btn {
  margin-left: auto;
  min-height: 32px;
  padding: 4px 14px;
  border: none;
  border-radius: 8px;
  background: var(--color-primary, #2563eb);
  color: #fff;
  font-size: 13px;
  cursor: pointer;
}
.m-idp-card-cat {
  margin: 6px 0 4px;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-card-content {
  margin: 4px 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: pre-wrap;
  word-break: break-word;
}
.m-idp-card-measure {
  margin: 4px 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-card-foot {
  display: flex;
  justify-content: space-between;
  margin-top: 8px;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  flex-wrap: wrap;
  gap: 4px;
}
.m-idp-goal-list,
.m-idp-item-list {
  margin: 0;
  padding-left: 20px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  line-height: 1.9;
}
.m-idp-item-list {
  list-style: none;
  padding-left: 0;
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
.m-idp-progress-num {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
}
.m-idp-action {
  display: block;
  width: 100%;
  min-height: 48px;
  margin: 6px 0 12px;
  border: none;
  border-radius: 10px;
  font-size: 15px;
  cursor: pointer;
}
.m-idp-action.is-primary {
  background: var(--color-primary, #2563eb);
  color: #fff;
}
</style>
