<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-resp">
      <div class="idp-resp-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-resp-title">待复盘确认</h1>
        <p class="idp-resp-sub">您负责的发展计划任务，按复盘确认批次开一轮——点「去确认」进该批次的填写页，同批任务一次确认完（整条不确认可跳过；提交后不可改）。</p>
      </div>

      <div v-for="g in groups" :key="g.key" class="idp-resp-card">
        <div class="idp-resp-card-head">
          <div>
            <b class="idp-resp-plan">{{ g.planName }}</b>
            <p class="idp-resp-meta">
              培养对象 {{ g.resourceName }}
              · {{ g.modeLabel }}（{{ g.periodStart }} ~ {{ g.periodEnd }})
            </p>
          </div>
          <span class="idp-resp-count">{{ g.pendingCount }}/{{ g.items.length }} 待评</span>
        </div>
        <ul class="idp-resp-items">
          <li v-for="t in g.items" :key="t.taskId">
            <span class="idp-resp-item-main">
              <em>{{ t.itemName }}</em>{{ t.content }}
            </span>
            <i :class="{ 'is-done': t.evaluated }">{{ t.evaluated ? '已评' : '待评' }}</i>
          </li>
        </ul>
        <div class="idp-resp-card-foot">
          <el-button type="primary" plain @click="goFill(g)">
            {{ g.pendingCount === 0 ? '查看确认' : g.pendingCount < g.items.length ? '继续确认' : '去确认' }}
          </el-button>
        </div>
      </div>

      <el-empty v-if="!loading && !groups.length" description="暂无待确认任务——被指定为责任人后，对应计划触发复盘确认时会出现在这里。" />
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 待评价列表（接口 13）：跨计划按 owner_ids 路由。落点 = S1 推送 /idp/responsible。
 * 2026-12-18 改纯入口页：批次卡片不再弹窗逐条评，点「去评价」进批次填写页
 * （/idp/responsible/:planId/:triggerId，对齐移动 M4→M5），任务平铺一次评完。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import PaBackLink from '@/components/PaBackLink.vue'
import { listIdpResponsibleTasks } from '@/api/idp'
import type { IdpResponsibleTaskRow } from '@/types/idp'

const loading = ref(false)
const router = useRouter()
const rows = ref<IdpResponsibleTaskRow[]>([])

interface RespGroup {
  key: string
  planId: number
  triggerId: number
  modeLabel: string
  planName: string
  resourceName: string
  periodStart: string
  periodEnd: string
  items: IdpResponsibleTaskRow[]
  pendingCount: number
}

const groups = computed<RespGroup[]>(() => {
  const map = new Map<number, RespGroup>()
  for (const t of rows.value) {
    let g: RespGroup | undefined = map.get(t.triggerId)
    if (!g) {
      g = {
        key: String(t.triggerId),
        planId: t.planId,
        triggerId: t.triggerId,
        modeLabel: t.evalMode === 2 ? '计划已结束' : `区间${t.periodNo}`,
        planName: t.planName ?? '',
        resourceName: t.resourceName,
        periodStart: t.periodStart ?? '',
        periodEnd: t.periodEnd ?? '',
        items: [],
        pendingCount: 0,
      }
      map.set(t.triggerId, g)
    }
    g.items.push(t)
  }
  const list = [...map.values()]
  for (const g of list) {
    g.pendingCount = g.items.filter(t => !t.evaluated).length
  }
  // 还有待评的批次在前；同排序下按区间号
  return list.sort((a, b) =>
    (b.pendingCount - a.pendingCount) || (a.periodStart.localeCompare(b.periodStart)))
})

const load = async () => {
  loading.value = true
  try {
    rows.value = await listIdpResponsibleTasks()
  } finally {
    loading.value = false
  }
}

onMounted(load)

const goFill = (g: RespGroup) =>
  router.push(`/idp/responsible/${g.planId}/${g.triggerId}`)
</script>

<style scoped>
/* 2026-12-19 挂进 IdpLayout：外层已有 24px 页边距，这里不再补内边距；
   左右缩进与「待办」首页一致（铺满内容区，不再居中限宽） */
.idp-resp {
  width: 100%;
  padding: 0 0 40px;
  box-sizing: border-box;
}
.idp-resp-head {
  margin-bottom: 14px;
}
.idp-resp-title {
  font-size: 20px;
  font-weight: 600;
  margin: 0 0 4px;
}
.idp-resp-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0;
}
.idp-resp-card {
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 10px;
  padding: 14px 16px;
  margin-bottom: 14px;
}
.idp-resp-card-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 10px;
}
.idp-resp-plan {
  font-size: 15px;
}
.idp-resp-meta {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-resp-count {
  font-size: 13px;
  color: var(--color-warning, #d25f00);
  white-space: nowrap;
}
.idp-resp-items {
  list-style: none;
  margin: 0 0 10px;
  padding: 0;
}
.idp-resp-items li {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 6px 0;
  border-top: 1px solid var(--color-border-light, #f0f1f3);
  font-size: 13px;
}
.idp-resp-item-main {
  flex: 1;
  color: var(--color-text-secondary, #4e5969);
}
.idp-resp-item-main em {
  font-style: normal;
  color: var(--color-text, #1d2129);
  font-weight: 500;
  margin-right: 6px;
}
.idp-resp-items i {
  font-style: normal;
  font-size: 12px;
  color: var(--color-warning, #d25f00);
  white-space: nowrap;
  padding-top: 2px;
}
.idp-resp-items i.is-done {
  color: var(--color-success, #008c1e);
}
.idp-resp-card-foot {
  text-align: right;
}
</style>
