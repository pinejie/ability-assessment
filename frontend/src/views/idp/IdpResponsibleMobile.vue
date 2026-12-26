<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <button class="m-back" aria-label="返回" @click="router.back()">‹</button>
      <div class="m-idp-head-main">
        <h1>待复盘确认</h1>
        <p class="m-idp-sub">作为责任人，对培养对象的任务进展做复盘确认</p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else>
      <!-- 按 触发批次 归组（一次触发一轮评价），点开进填写页逐项评 -->
      <div v-for="g in groups" :key="g.key" class="m-idp-card">
        <div class="m-idp-resp-head">
          <div>
            <b>{{ g.resourceName }}</b>
            <p class="m-idp-sub">{{ g.planName }} · {{ g.modeLabel }}</p>
          </div>
          <span class="m-idp-resp-count">{{ g.items.length }} 项</span>
        </div>
        <div class="m-idp-resp-period">{{ g.periodStart }} ~ {{ g.periodEnd }}</div>
        <ul class="m-idp-resp-items">
          <li v-for="t in g.items" :key="t.taskId">
            <span>{{ t.itemName }}：{{ t.content }}</span>
            <i :class="t.evaluated ? 'is-done' : ''">{{ t.evaluated ? '已评' : '待评' }}</i>
          </li>
        </ul>
        <button class="m-idp-action is-plain" @click="openFill(g)">
          {{ g.items.every(t => t.evaluated) ? '查看确认' : g.items.some(t => t.evaluated) ? '继续确认' : '去确认' }}
        </button>
      </div>

      <div v-if="!groups.length" class="m-idp-empty">
        暂无待确认任务——被指定为责任人后，对应计划触发复盘确认时会出现在这里。
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * M4 待评价（移动列表）：责任人视角，按 评价触发批次 归组（sql/84）。
 * 落点 = notifyResponsible 推送 mobile_url /idp/responsible；评价动作进 M5。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listIdpResponsibleTasks } from '@/api/idp'
import type { IdpResponsibleTaskRow } from '@/types/idp'

const router = useRouter()
const loading = ref(true)
const tasks = ref<IdpResponsibleTaskRow[]>([])

interface RespGroup {
  key: string
  planId: number
  triggerId: number
  modeLabel: string
  planName: string
  resourceName: string
  periodNo: number
  periodStart: string
  periodEnd: string
  items: IdpResponsibleTaskRow[]
}

const groups = computed<RespGroup[]>(() => {
  const map = new Map<string, RespGroup>()
  for (const t of tasks.value) {
    const key = String(t.triggerId)
    let g = map.get(key)
    if (!g) {
      g = {
        key,
        planId: t.planId,
        triggerId: t.triggerId,
        modeLabel: t.evalMode === 2 ? '计划已结束' : `区间${t.periodNo}`,
        planName: t.planName ?? '',
        resourceName: t.resourceName,
        periodNo: t.periodNo ?? 0,
        periodStart: t.periodStart ?? '',
        periodEnd: t.periodEnd ?? '',
        items: [],
      }
      map.set(key, g)
    }
    g.items.push(t)
  }
  // 有待评的批次在前，同序按区间号
  return [...map.values()].sort((a, b) => {
    const ap = a.items.every(t => t.evaluated) ? 1 : 0
    const bp = b.items.every(t => t.evaluated) ? 1 : 0
    return (ap - bp) || (a.periodNo - b.periodNo)
  })
})

const load = async () => {
  loading.value = true
  try {
    tasks.value = await listIdpResponsibleTasks()
  } catch {
    tasks.value = []
  } finally {
    loading.value = false
  }
}

onMounted(load)

const openFill = (g: RespGroup) => {
  router.push(`/m/idp/responsible/${g.planId}/${g.triggerId}`)
}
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
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
.m-idp-resp-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
}
.m-idp-resp-head b {
  font-size: 15px;
}
.m-idp-resp-count {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  white-space: nowrap;
}
.m-idp-resp-period {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  margin-top: 2px;
}
.m-idp-resp-items {
  list-style: none;
  margin: 10px 0;
  padding: 0;
}
.m-idp-resp-items li {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  align-items: baseline;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  padding: 6px 0;
  border-top: 1px solid var(--color-border-light, #f0f1f3);
}
.m-idp-resp-items i {
  font-style: normal;
  font-size: 12px;
  color: var(--color-warning, #d25f00);
  white-space: nowrap;
}
.m-idp-resp-items i.is-done {
  color: var(--color-success, #008c1e);
}
.m-idp-action {
  display: block;
  width: 100%;
  min-height: 44px;
  border: none;
  border-radius: 10px;
  font-size: 15px;
  cursor: pointer;
}
.m-idp-action.is-plain {
  background: var(--color-primary-light, #ecf3fe);
  color: var(--color-primary, #2563eb);
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
</style>
