<template>
  <div class="m-idpmy">
    <header class="m-idpmy-header">
      <div class="m-idpmy-view" role="tablist">
        <button
          class="m-idpmy-view-btn is-on"
          role="tab"
          aria-selected="true"
        >我的发展</button>
        <button
          v-if="isHr"
          class="m-idpmy-view-btn"
          role="tab"
          aria-selected="false"
          @click="router.push('/m/idp/plans')"
        >人才发展</button>
      </div>
      <p class="m-idpmy-sub">待办 · 我的计划 · 下属的计划</p>
    </header>

    <div class="m-idpmy-tabs" role="tablist">
      <button
        v-for="t in tabs"
        :key="t.key"
        class="m-idpmy-tab"
        :class="{ 'is-on': active === t.key }"
        role="tab"
        :aria-selected="active === t.key"
        @click="active = t.key"
      >
        {{ t.label }}
        <span v-if="t.count" class="m-idpmy-count" :class="{ 'is-todo': t.key === 'todo' }">{{ t.count }}</span>
      </button>
    </div>

    <div v-if="loading" class="m-idpmy-empty">加载中…</div>

    <template v-else>
      <!-- 待办 -->
      <template v-if="active === 'todo'">
        <button
          v-for="(t, i) in todos"
          :key="i"
          class="m-idpmy-card m-idpmy-todo"
          @click="goTodo(t)"
        >
          <div class="m-idpmy-todo-head">
            <span class="m-idpmy-badge" :class="badgeCls(t.type)">{{ t.typeName }}</span>
            <span v-if="t.dueDate" class="m-idpmy-due" :class="{ 'is-overdue': isOverdue(t) }">
              {{ isOverdue(t) ? '已过截止' : `截止 ${t.dueDate}` }}
            </span>
          </div>
          <p class="m-idpmy-todo-t1">「{{ t.planName }}」{{ t.summary }}</p>
          <p v-if="t.resourceName" class="m-idpmy-todo-t2">相关人：{{ t.resourceName }}</p>
          <button v-if="t.type === 5" class="m-idpmy-ignore" @click.stop="ignoreEvalTodo(t)">忽略</button>
        </button>
        <div v-if="!todos.length" class="m-idpmy-empty">没有需要您处理的事项。消息中心发过提醒的事都办完了。</div>
      </template>

      <!-- 我的计划 / 下属的计划：与 HR 列表一致，点卡片进详情 -->
      <template v-else>
        <button
          v-for="p in active === 'mine' ? myPlans : subPlans"
          :key="p.id"
          class="m-idpmy-card"
          @click="router.push(`/m/idp/plan/${p.id}?maskSelf=1`)"
        >
          <div class="m-idpmy-plan-head">
            <b>{{ p.resourceName }}</b>
            <IdpStatusTag :status="p.status" />
          </div>
          <p class="m-idpmy-plan-name">{{ p.planName }}</p>
          <p class="m-idpmy-plan-meta">{{ p.departmentName }}<template v-if="p.postName"> / {{ p.postName }}</template> · {{ p.periodStart }} ~ {{ p.periodEnd }}</p>
          <div class="m-idpmy-plan-foot">
            <IdpLampBand :status="p.status" :end-type="p.endType" size="mini" />
            <span class="m-idpmy-prog">{{ p.donePeriodCount }}/{{ p.totalPeriodCount }} · {{ p.totalProgress }}%</span>
          </div>
          <p v-if="p.pendingFlag" class="m-idpmy-pending">⚠ {{ p.pendingFlag }}</p>
        </button>
        <div v-if="!(active === 'mine' ? myPlans : subPlans).length" class="m-idpmy-empty">
          {{ active === 'mine' ? '还没有您作为培养对象的计划。' : '暂无由您担任上级的计划。' }}
        </div>
      </template>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 我的发展（移动版 /m/idp/my）：与 PC 版同一接口、同一三块内容。
 * bare 页：无 MainLayout；点计划卡进移动详情 /m/idp/plan/{id}。
 * 2026-12-18 HR 的「人才发展」tab 拆出为独立入口页 /m/idp/plans，本页不再有。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getIdpMyWorkspace, ignoreIdpEvalTodo } from '@/api/idp'
import type { IdpTodoRow, IdpTodoType, IdpPlanRow } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import { useHrRole } from '@/composables/useHrRole'

// 人才发展入口仅 HR 可见（系统管理员/维度管理员），与 PC 页内横向面板同一判定
const { isHr } = useHrRole()

const router = useRouter()
const route = useRoute()
const loading = ref(true)
// tab 记忆：初始读 ?tab=，切换时 replace 回写——从详情页返回时落在离开前的 tab
const VALID_TABS = ['todo', 'mine', 'subs']
const active = ref<'todo' | 'mine' | 'subs'>(
  VALID_TABS.includes(String(route.query.tab))
    ? String(route.query.tab) as 'todo' | 'mine' | 'subs'
    : 'todo',
)
watch(active, (v) => {
  if (String(route.query.tab) !== v) router.replace({ query: { ...route.query, tab: v } })
})
const todos = ref<IdpTodoRow[]>([])
const myPlans = ref<IdpPlanRow[]>([])
const subPlans = ref<IdpPlanRow[]>([])

const tabs = computed(() => [
  { key: 'todo' as const, label: '待办', count: todos.value.length },
  { key: 'mine' as const, label: '我的计划', count: myPlans.value.length },
  { key: 'subs' as const, label: '下属的计划', count: subPlans.value.length },
])

const badgeCls = (type: IdpTodoType) =>
  ({ 1: 'is-part1', 2: 'is-fill', 3: 'is-merge', 4: 'is-review', 5: 'is-eval' })[type] ?? 'is-fill'

const isOverdue = (t: IdpTodoRow) => !!t.dueDate && t.dueDate < new Date().toISOString().slice(0, 10)

/** 落点带 ?maskSelf=1（我的发展口径）：详情页和各子页把参数带回，本人视角责任人脱敏 */
const goTodo = (t: IdpTodoRow) => {
  switch (t.type) {
    case 1: router.push(`/m/idp/plan/${t.planId}/part1?maskSelf=1`); break
    case 2: router.push(`/m/idp/plan/${t.planId}/fill?maskSelf=1`); break
    case 3: router.push(`/m/idp/plan/${t.planId}/merge?maskSelf=1`); break
    case 4: router.push(`/m/idp/review/${t.planId}?maskSelf=1`); break
    case 5: router.push(t.triggerId
      ? `/m/idp/responsible/${t.planId}/${t.triggerId}`
      : '/m/idp/responsible'); break
  }
}

/** 忽略评价待办（sql/84）：该批次不再出现在待办；新触发照常出新待办 */
const ignoreEvalTodo = async (t: IdpTodoRow) => {
  if (!t.triggerId) return
  try {
    await ignoreIdpEvalTodo(t.planId, t.triggerId)
    todos.value = todos.value.filter(x => !(x.type === 5 && x.triggerId === t.triggerId))
  } catch {
    // 提示由 request 层统一弹
  }
}

const load = async () => {
  loading.value = true
  try {
    const view = await getIdpMyWorkspace()
    todos.value = view.todos
    myPlans.value = view.myPlans
    subPlans.value = view.subPlans
  } catch {
    // 取数失败按空展示，可下拉/重进刷新
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.m-idpmy {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 12px 14px 32px;
  box-sizing: border-box;
}
.m-idpmy-header h1 {
  font-size: 18px;
  font-weight: 600;
  margin: 0;
}
/* 页内横向双入口（我的发展|人才发展），与 PC /idp/my 同构；人才发展跳 /m/idp/plans */
.m-idpmy-view {
  display: inline-flex;
  margin-bottom: 10px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 999px;
  overflow: hidden;
  background: var(--color-card, #fff);
}
.m-idpmy-view-btn {
  padding: 7px 18px;
  font-size: 13px;
  font-family: inherit;
  border: none;
  background: transparent;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-idpmy-view-btn.is-on {
  background: var(--color-primary, #2563eb);
  color: #fff;
}
.m-idpmy-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idpmy-tabs {
  display: flex;
  gap: 8px;
  margin: 12px 0;
}
.m-idpmy-tab {
  flex: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  border: 1px solid var(--color-border, #e5e6eb);
  background: var(--color-card, #fff);
  border-radius: 999px;
  padding: 7px 0;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-idpmy-tab.is-on {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  color: #fff;
}
.m-idpmy-count {
  min-width: 16px;
  height: 16px;
  line-height: 16px;
  border-radius: 8px;
  background: rgba(29, 33, 41, 0.12);
  font-size: 10px;
  padding: 0 4px;
}
.m-idpmy-tab.is-on .m-idpmy-count {
  background: rgba(255, 255, 255, 0.28);
  color: #fff;
}
.m-idpmy-count.is-todo {
  background: #d25f00;
  color: #fff;
}
.m-idpmy-tab.is-on .m-idpmy-count.is-todo {
  background: rgba(255, 255, 255, 0.4);
}
.m-idpmy-card {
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
.m-idpmy-todo-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.m-idpmy-badge {
  flex-shrink: 0;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 4px;
}
.is-part1 {
  color: #1d4ed8;
  background: #e8f1ff;
}
.is-fill {
  color: var(--color-primary, #2563eb);
  background: var(--color-primary-light, #eff4ff);
}
.is-merge {
  color: #d25f00;
  background: #fff7e8;
}
.is-review {
  color: #008c1e;
  background: #e8ffea;
}
.is-eval {
  color: #722ed1;
  background: #f5eeff;
}
.m-idpmy-due {
  font-size: 11px;
  color: var(--color-text-muted, #86909c);
}
.m-idpmy-due.is-overdue {
  color: var(--color-danger, #f53f3f);
  background: #ffece8;
  padding: 1px 6px;
  border-radius: 4px;
}
.m-idpmy-todo-t1 {
  margin: 8px 0 0;
  font-size: 14px;
  color: var(--color-text, #1d2129);
  line-height: 1.6;
}
.m-idpmy-todo-t2 {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idpmy-ignore {
  display: block;
  margin: 8px 0 0;
  padding: 0;
  border: none;
  background: none;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  text-decoration: underline;
  cursor: pointer;
}
.m-idpmy-ignore:active {
  color: var(--color-text-secondary, #4e5969);
}
.m-idpmy-plan-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.m-idpmy-plan-head b {
  font-size: 15px;
  color: var(--color-text, #1d2129);
}
.m-idpmy-plan-name {
  margin: 4px 0 0;
  font-size: 14px;
  color: var(--color-text, #1d2129);
}
.m-idpmy-plan-meta {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idpmy-plan-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 8px;
}
.m-idpmy-prog {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idpmy-pending {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--color-warning, #d25f00);
}
.m-idpmy-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
  line-height: 1.8;
}
</style>
