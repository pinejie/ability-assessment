<template>
  <div class="m-todo">
    <header class="m-todo-header">
      <h1>待办</h1>
      <p class="m-todo-sub">需要您办理的事项，办完即消失</p>
    </header>

    <!-- 类型筛选 chips：全部/填写/合并/复盘/评价（示意原型 m0-nav 口径） -->
    <div class="m-todo-chips" role="tablist">
      <button
        v-for="c in chips"
        :key="c.key"
        class="m-todo-chip"
        :class="{ 'is-on': typeFilter === c.key }"
        :aria-selected="typeFilter === c.key"
        @click="typeFilter = c.key"
      >{{ c.label }}</button>
    </div>

    <div v-if="loading" class="m-todo-empty">加载中…</div>

    <template v-else>
      <button
        v-for="(t, i) in filtered"
        :key="i"
        class="m-todo-card"
        @click="goTodo(t)"
      >
        <div class="m-todo-head">
          <span class="m-todo-badge" :class="badgeCls(t.type)">{{ t.typeName }}</span>
          <span v-if="t.dueDate" class="m-todo-due" :class="{ 'is-overdue': isOverdue(t) }">
            {{ isOverdue(t) ? '已过截止' : `截止 ${t.dueDate}` }}
          </span>
        </div>
        <p class="m-todo-t1">「{{ t.planName }}」{{ t.summary }}</p>
        <p v-if="t.resourceName" class="m-todo-t2">相关人：{{ t.resourceName }}</p>
        <button v-if="t.type === 5" class="m-todo-ignore" @click.stop="ignoreEvalTodo(t)">忽略</button>
      </button>
      <div v-if="!filtered.length" class="m-todo-empty">
        {{ typeFilter === 'all' ? '没有需要您处理的事项。消息中心发过提醒的事都办完了。' : '该类型暂无待办。' }}
      </div>
    </template>

    <IdpMobileTabbar />
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 移动端待办首页（/m/idp/todo，2027-01 入口重规划）：原 /m/idp/my 待办 tab 独立成页，
 * 数据同源 GET /idp/plans/my（todos），按类型 chips 过滤；点卡直落流程页（同旧 goTodo 口径）。
 * 提交成功的统一回跳落点也是本页（2027-01 定稿：原回 /m/idp/my）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getIdpMyWorkspace, ignoreIdpEvalTodo } from '@/api/idp'
import type { IdpTodoRow, IdpTodoType } from '@/types/idp'
import IdpMobileTabbar from '@/components/idp/IdpMobileTabbar.vue'

const router = useRouter()
const loading = ref(true)
const todos = ref<IdpTodoRow[]>([])

const chips = [
  { key: 'all', label: '全部' },
  { key: 'fill', label: '填写' },
  { key: 'merge', label: '合并' },
  { key: 'review', label: '复盘' },
  { key: 'eval', label: '评价' },
] as const
type ChipKey = typeof chips[number]['key']
const typeFilter = ref<ChipKey>('all')

/** 类型归组：1 填第一部分/2 填行动计划 → 填写，3 → 合并，4 → 复盘，5 → 评价 */
const typeGroup = (t: IdpTodoType): Exclude<ChipKey, 'all'> =>
  t === 1 || t === 2 ? 'fill' : t === 3 ? 'merge' : t === 4 ? 'review' : 'eval'

const filtered = computed(() =>
  typeFilter.value === 'all' ? todos.value : todos.value.filter(t => typeGroup(t.type) === typeFilter.value),
)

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
  } catch {
    // 取数失败按空展示，可下拉/重进刷新
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.m-todo {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 16px 14px calc(70px + env(safe-area-inset-bottom));
  box-sizing: border-box;
}
.m-todo-header h1 {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
  color: var(--color-text, #1d2129);
}
.m-todo-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-todo-chips {
  display: flex;
  gap: 8px;
  margin: 12px 0;
  overflow-x: auto;
}
.m-todo-chip {
  flex-shrink: 0;
  border: 1px solid var(--color-border, #e5e6eb);
  background: var(--color-card, #fff);
  border-radius: 999px;
  padding: 6px 14px;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
  min-height: 32px;
}
.m-todo-chip.is-on {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  color: #fff;
  font-weight: 600;
}
.m-todo-card {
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
.m-todo-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.m-todo-badge {
  flex-shrink: 0;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 4px;
}
.is-part1 { color: #1d4ed8; background: #e8f1ff; }
.is-fill { color: var(--color-primary, #2563eb); background: var(--color-primary-light, #eff4ff); }
.is-merge { color: #d25f00; background: #fff7e8; }
.is-review { color: #008c1e; background: #e8ffea; }
.is-eval { color: #722ed1; background: #f5eeff; }
.m-todo-due {
  font-size: 11px;
  color: var(--color-text-muted, #86909c);
}
.m-todo-due.is-overdue {
  color: var(--color-danger, #f53f3f);
  background: #ffece8;
  padding: 1px 6px;
  border-radius: 4px;
}
.m-todo-t1 {
  margin: 8px 0 0;
  font-size: 14px;
  color: var(--color-text, #1d2129);
  line-height: 1.6;
}
.m-todo-t2 {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-todo-ignore {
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
.m-todo-ignore:active {
  color: var(--color-text-secondary, #4e5969);
}
.m-todo-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
  line-height: 1.8;
}
</style>
