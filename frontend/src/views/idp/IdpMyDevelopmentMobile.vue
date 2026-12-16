<template>
  <div class="m-idpmy">
    <header class="m-idpmy-header">
      <h1>我的发展</h1>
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

      <!-- 人才发展（HR 管理视角，2026-12-18 新增）：仅系统管理员/维度管理员可见 -->
      <template v-else-if="active === 'admin'">
        <div class="m-idpmy-filters">
          <select v-model.number="mStatus" class="m-idpmy-select" @change="mReload">
            <option :value="-1">全部状态</option>
            <option v-for="(s, i) in STATUS_OPTIONS" :key="i" :value="i">{{ s }}</option>
          </select>
          <button class="m-idpmy-create" @click="mCreate">发起计划</button>
        </div>
        <button
          v-for="p in mRows"
          :key="p.id"
          class="m-idpmy-card"
          @click="router.push(`/m/idp/plan/${p.id}`)"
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
        </button>
        <div v-if="!mRows.length" class="m-idpmy-empty">本维度还没有发展计划。</div>
        <div v-if="mTotal > mRows.length" class="m-idpmy-more" @click="mPage++">加载更多</div>

        <!-- 发起计划（移动版）：复用 PC 弹窗组件，el-dialog 在窄屏自动铺开 -->
        <IdpInitiateDialog v-model="mDialogVisible" @created="mOnCreated" />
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
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listAuthorizedDimensions } from '@/api/assessDimension'
import { getIdpMyWorkspace, ignoreIdpEvalTodo, listIdpPlans } from '@/api/idp'
import type { IdpTodoRow, IdpTodoType } from '@/types/idp'
import type { IdpPlanRow } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpInitiateDialog from '@/components/idp/IdpInitiateDialog.vue'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const loading = ref(true)
/**
 * HR 身份（2026-12-18）：系统管理员走缓存里的 admin 标记；维度管理员不走缓存——
 * 缓存里没有这个身份，改用「维度授权人员名单含本人」判定（/assess-dimensions/authorized
 * 的 persons 只给 id 不给名字，普通授权人也拿不到名字）。声明在 active 之前：
 * 初始 tab 校验要用它拦掉非管理员从 URL 直接带 ?tab=admin 进来的情况。
 */
const authorizedDims = ref<import('@/types/assessDimension').AssessDimensionVO[]>([])
const isHr = computed(() => {
  if (userStore.isAdmin) return true
  const uid = userStore.user?.resourceId
  return !!uid && authorizedDims.value.some(
    d => (d.persons ?? []).some(p => p.id === uid),
  )
})
// tab 记忆：初始读 ?tab=，切换时 replace 回写——从详情页返回时落在离开前的 tab
const VALID_TABS = ['todo', 'mine', 'subs', 'admin']
const active = ref<'todo' | 'mine' | 'subs' | 'admin'>(
  VALID_TABS.includes(String(route.query.tab))
    ? ((String(route.query.tab) === 'admin' && !isHr.value) ? 'todo' : String(route.query.tab) as 'todo' | 'mine' | 'subs' | 'admin')
    : 'todo',
)
watch(active, (v) => {
  if (String(route.query.tab) !== v) router.replace({ query: { ...route.query, tab: v } })
})
const todos = ref<IdpTodoRow[]>([])
const myPlans = ref<IdpPlanRow[]>([])
const subPlans = ref<IdpPlanRow[]>([])

/** 管理视角列表（2026-12-18 新增 tab）：按当前维度隔离，发起计划复用 PC 弹窗 */
const STATUS_OPTIONS = ['待上级填写', '双方填写中', '待合并', '执行中', '已结束', '已作废']
const mRows = ref<IdpPlanRow[]>([])
const mTotal = ref(0)
const mPage = ref(1)
const mStatus = ref(-1)
const mDialogVisible = ref(false)

const mLoad = async (append = false) => {
  try {
    const page = await listIdpPlans({
      scope: 'all',
      status: mStatus.value < 0 ? undefined : mStatus.value,
      pageNum: mPage.value,
      pageSize: 20,
    })
    mRows.value = append ? [...mRows.value, ...page.list] : page.list
    mTotal.value = page.total
  } catch {
    // 提示由 request 层统一弹；取数失败按空展示
  }
}
const mReload = () => {
  mPage.value = 1
  mLoad()
}
const mCreate = () => { mDialogVisible.value = true }
const mOnCreated = () => {
  mDialogVisible.value = false
  ElMessage.success('计划已发起')
  mReload()
}

const tabs = computed(() => {
  const list: { key: 'todo' | 'mine' | 'subs' | 'admin'; label: string; count: number }[] = [
    { key: 'todo', label: '待办', count: todos.value.length },
    { key: 'mine', label: '我的计划', count: myPlans.value.length },
    { key: 'subs', label: '下属的计划', count: subPlans.value.length },
  ]
  if (isHr.value) list.push({ key: 'admin', label: '人才发展', count: mTotal.value })
  return list
})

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
    // 维度授权名单先取（HR 身份判定要用），失败不当拦截——拿不到就按非管理员
    authorizedDims.value = await listAuthorizedDimensions().catch(() => [])
    const view = await getIdpMyWorkspace()
    todos.value = view.todos
    myPlans.value = view.myPlans
    subPlans.value = view.subPlans
    if (isHr.value) {
      mPage.value = 1
      mLoad()
    }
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

/* 人才发展 tab（HR 管理视角） */
.m-idpmy-filters {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}
.m-idpmy-select {
  flex: 1;
  height: 36px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  padding: 0 10px;
  font-size: 14px;
  color: var(--color-text, #1d2129);
  font-family: inherit;
}
.m-idpmy-create {
  flex-shrink: 0;
  height: 36px;
  padding: 0 16px;
  border: none;
  border-radius: 8px;
  background: var(--color-primary, #2563eb);
  color: #fff;
  font-size: 14px;
  font-family: inherit;
}
.m-idpmy-more {
  text-align: center;
  padding: 12px;
  color: var(--color-primary, #2563eb);
  font-size: 13px;
  cursor: pointer;
}
</style>
