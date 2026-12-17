<template>
  <div class="idp-my">
    <!-- 页内横向双面板（2026-12-19 用户定稿）：我的发展 | 人才发展。
         人才发展翼仅 HR 可见（系统管理员或维度管理员，与侧栏原 hrOnly 同口径），
         状态记在 ?view=hr，刷新/回退不丢。 -->
    <div class="idp-my-head">
      <div class="idp-my-head-row">
        <el-radio-group v-model="activeView" class="idp-my-view" size="large">
          <el-radio-button value="my">我的发展</el-radio-button>
          <el-radio-button v-if="isHr" value="hr">人才发展</el-radio-button>
        </el-radio-group>
      </div>
    </div>

    <!-- 人才发展翼：列表本体抽在 IdpHrPanel（/idp/plans 路由页同款） -->
    <IdpHrPanel v-if="activeView === 'hr'" />

    <template v-else>
    <el-tabs v-model="activeTab" class="idp-my-tabs">
      <el-tab-pane name="todo">
        <template #label>
          <span class="tab-label">
            待办
            <span v-if="todos.length" class="tab-count is-todo">{{ todos.length }}</span>
          </span>
        </template>

        <p class="tab-desc">
          需要您办理的事项——消息中心发过提醒的都在这里：填第一部分、填行动计划、合并终稿、区间复盘、任务评价。办完对应待办即消失。
        </p>

        <div v-if="todos.length" class="todo-list">
          <button
            v-for="t in todos"
            :key="t.type + '-' + t.planId + '-' + (t.periodNo ?? '')"
            class="todo-row"
            @click="goTodo(t)"
          >
            <span class="todo-badge" :class="badgeCls(t.type)">{{ t.typeName }}</span>
            <span class="todo-main">
              <span class="todo-t1">「{{ t.planName }}」{{ t.summary }}</span>
              <span v-if="t.resourceName" class="todo-t2">相关人：{{ t.resourceName }}</span>
            </span>
            <span v-if="t.dueDate" class="todo-due" :class="{ 'is-overdue': isOverdue(t) }">
              {{ isOverdue(t) ? '已过截止' : `截止 ${t.dueDate}` }}
            </span>
            <el-button v-if="t.type === 5" class="todo-ignore" link size="small"
                       :stop-propagation="false" @click.stop="ignoreEvalTodo(t)">忽略</el-button>
            <span class="todo-arrow">›</span>
          </button>
        </div>

        <el-empty v-else-if="!loading" description="没有需要您处理的事项">
          <p class="empty-hint">消息中心发过提醒的事都办完了。新的提醒出现时，待办会重新列出。</p>
        </el-empty>
      </el-tab-pane>

      <el-tab-pane name="mine">
        <template #label>
          <span class="tab-label">
            我的计划
            <span v-if="myPlans.length" class="tab-count">{{ myPlans.length }}</span>
          </span>
        </template>

        <p class="tab-desc">我是培养对象的计划，列与 HR 管理列表一致；操作按钮按我的角色出现（无 HR 专属操作）。</p>

        <el-table v-if="myPlans.length" v-loading="loading" :data="myPlans" border>
          <el-table-column prop="resourceName" label="姓名" width="90" />
          <el-table-column label="部门/岗位" min-width="150" show-overflow-tooltip>
            <template #default="{ row }">
              {{ row.departmentName }}<template v-if="row.postName"> / {{ row.postName }}</template>
            </template>
          </el-table-column>
          <el-table-column prop="planName" label="计划名" min-width="190" show-overflow-tooltip />
          <el-table-column label="周期" width="160">
            <template #default="{ row }">{{ row.periodStart }} ~ {{ row.periodEnd }}</template>
          </el-table-column>
          <el-table-column label="状态" width="130">
            <template #default="{ row }">
              <IdpLampBand :status="row.status" :end-type="row.endType" size="mini" />
              <IdpStatusTag :status="row.status" />
            </template>
          </el-table-column>
          <el-table-column label="总进度" width="140">
            <template #default="{ row }">
              <div class="prog">
                <div class="prog-bar"><div class="prog-fill" :style="{ width: (row.totalProgress || 0) + '%' }" /></div>
                <span class="prog-num">{{ row.donePeriodCount || 0 }}/{{ row.totalPeriodCount || 0 }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="标记" width="100">
            <template #default="{ row }">
              <span v-if="row.pendingFlag" class="pending-flag">{{ row.pendingFlag }}</span>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="140" fixed="right">
            <template #default="{ row }">
              <el-button
                v-if="row.status === 1"
                link type="primary"
                @click="router.push(`/idp/plans/${row.id}/fill?bare=1`)"
              >去填写</el-button>
              <el-button
                v-if="row.status === 3"
                link type="primary"
                @click="router.push(`/idp/reviews/${row.id}?maskSelf=1`)"
              >去复盘</el-button>
              <el-button link type="primary" @click="router.push(`/idp/plans/${row.id}?maskSelf=1&bare=1`)">详情</el-button>
            </template>
          </el-table-column>
        </el-table>

        <el-empty v-else-if="!loading" description="还没有您作为培养对象的计划">
          <p class="empty-hint">人力资源部为您发起培养计划后，这里会显示计划内容与进度。</p>
        </el-empty>
      </el-tab-pane>

      <el-tab-pane v-if="hasSubs" name="subs">
        <template #label>
          <span class="tab-label">
            下属的计划
            <span v-if="subPlans.length" class="tab-count">{{ subPlans.length }}</span>
          </span>
        </template>

        <p class="tab-desc">我是直接上级的计划，列与 HR 管理列表一致；「填第一部分 / 去填写 / 去合并」按状态出现，其余只读详情。</p>

        <el-table v-if="subPlans.length" v-loading="loading" :data="subPlans" border>
          <el-table-column prop="resourceName" label="姓名" width="90" />
          <el-table-column label="部门/岗位" min-width="150" show-overflow-tooltip>
            <template #default="{ row }">
              {{ row.departmentName }}<template v-if="row.postName"> / {{ row.postName }}</template>
            </template>
          </el-table-column>
          <el-table-column prop="planName" label="计划名" min-width="190" show-overflow-tooltip />
          <el-table-column label="周期" width="160">
            <template #default="{ row }">{{ row.periodStart }} ~ {{ row.periodEnd }}</template>
          </el-table-column>
          <el-table-column label="状态" width="130">
            <template #default="{ row }">
              <IdpLampBand :status="row.status" :end-type="row.endType" size="mini" />
              <IdpStatusTag :status="row.status" />
            </template>
          </el-table-column>
          <el-table-column label="总进度" width="140">
            <template #default="{ row }">
              <div class="prog">
                <div class="prog-bar"><div class="prog-fill" :style="{ width: (row.totalProgress || 0) + '%' }" /></div>
                <span class="prog-num">{{ row.donePeriodCount || 0 }}/{{ row.totalPeriodCount || 0 }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="标记" width="100">
            <template #default="{ row }">
              <span v-if="row.pendingFlag" class="pending-flag">{{ row.pendingFlag }}</span>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150" fixed="right">
            <template #default="{ row }">
              <el-button
                v-if="row.status === 0"
                link type="primary"
                @click="router.push(`/idp/plans/${row.id}/part1?bare=1`)"
              >填第一部分</el-button>
              <el-button
                v-if="row.status === 1"
                link type="primary"
                @click="router.push(`/idp/plans/${row.id}/fill?bare=1`)"
              >去填写</el-button>
              <el-button
                v-if="row.status === 2"
                link type="primary"
                @click="router.push(`/idp/plans/${row.id}/merge?bare=1`)"
              >去合并</el-button>
              <el-button link type="primary" @click="router.push(`/idp/plans/${row.id}?maskSelf=1&bare=1`)">详情</el-button>
            </template>
          </el-table-column>
        </el-table>

        <el-empty v-else-if="!loading" description="暂无由您担任上级的计划" />
      </el-tab-pane>
    </el-tabs>

    </template>

    <!-- 加载失败整页重试 -->
    <div v-if="loadError && activeView === 'my'" class="idp-my-error">
      <el-result icon="error" title="加载失败" sub-title="与您有关的发展内容没能取回来">
        <template #extra>
          <el-button type="primary" @click="load">重新加载</el-button>
        </template>
      </el-result>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 我的发展（个人工作台，PC 版）：全员一级菜单。
 *
 * <p>页内横向双面板（2026-12-19 用户定稿）：「我的发展」（默认）与「人才发展」（仅 HR）。
 * 发展翼三个标签：待办（消息提醒的镜像：发过提醒的事都在，办完消失）/
 * 我的计划 / 下属的计划（下属 tab 仅在有下属计划时出现——
 * 没有下属常驻一个空 tab 等于提醒人「你没有下属」，与「我的测评」同款处理）；
 * 人才发展翼=IdpHrPanel（筛选/发起弹窗/撤回/结束/回收站/维度切换全套 HR 操作）。
 * 翼切换记 ?view=hr，刷新与从详情页返回都不丢。</p>
 *
 * <p>取数一个接口（GET /idp/plans/my）一次带回三块；按登录人取数、跨维度汇总（noDimension 免维度门控）。</p>
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getIdpMyWorkspace, ignoreIdpEvalTodo } from '@/api/idp'
import type { IdpTodoRow, IdpTodoType, IdpPlanRow } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpHrPanel from '@/views/idp/IdpHrPanel.vue'
import { useHrRole } from '@/composables/useHrRole'

const router = useRouter()
const route = useRoute()
const { isHr } = useHrRole()

// 翼切换：人才发展面板只在 ?view=hr 挂载（挂载即拉数），回「我的」卸载
const activeView = ref<'my' | 'hr'>(
  route.query.view === 'hr' && isHr.value ? 'hr' : 'my',
)
watch(activeView, (v) => {
  const query = { ...route.query }
  if (v === 'hr') query.view = 'hr'
  else delete query.view
  router.replace({ query })
})
watch(isHr, hr => {
  // 非 HR 停在人才发展翼（如授权被收）→ 立即送回发展翼
  if (!hr && activeView.value === 'hr') activeView.value = 'my'
})

const loading = ref(true)
const loadError = ref(false)
// tab 记忆：初始读 ?tab=，切换时 replace 回写——从详情页返回时落在离开前的 tab
const VALID_TABS = ['todo', 'mine', 'subs']
const activeTab = ref(
  VALID_TABS.includes(String(route.query.tab)) ? String(route.query.tab) : 'todo',
)
watch(activeTab, (v) => {
  if (String(route.query.tab) !== v) router.replace({ query: { ...route.query, tab: v } })
})
const todos = ref<IdpTodoRow[]>([])
const myPlans = ref<IdpPlanRow[]>([])
const subPlans = ref<IdpPlanRow[]>([])

const hasSubs = computed(() => subPlans.value.length > 0)

const badgeCls = (type: IdpTodoType) =>
  ({ 1: 'is-part1', 2: 'is-fill', 3: 'is-merge', 4: 'is-review', 5: 'is-eval' })[type] ?? 'is-fill'

const isOverdue = (t: IdpTodoRow) => !!t.dueDate && t.dueDate < new Date().toISOString().slice(0, 10)

const goTodo = (t: IdpTodoRow) => {
  // 流程页（填写/合并/复盘）路由级裸页，无需布局参数；复盘带 maskSelf=1
  // 串到详情返回链路（与手机端显式 maskSelf 口径一致）
  switch (t.type) {
    case 1: router.push(`/idp/plans/${t.planId}/part1`); break
    case 2: router.push(`/idp/plans/${t.planId}/fill`); break
    case 3: router.push(`/idp/plans/${t.planId}/merge`); break
    case 4: router.push(`/idp/reviews/${t.planId}?maskSelf=1`); break
    case 5: router.push(t.triggerId
      ? `/idp/responsible/${t.planId}/${t.triggerId}`
      : '/idp/responsible'); break
  }
}

/** 忽略评价待办（sql/84）：该批次不再出现在待办；新触发照常出新待办 */
const ignoreEvalTodo = async (t: IdpTodoRow) => {
  try {
    await ElMessageBox.confirm('忽略后该条评价待办不再显示，仍可在「待评价」页主动评价。新触发的评价会重新出现待办。', '忽略评价待办', {
      confirmButtonText: '忽略',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    if (!t.triggerId) return
    await ignoreIdpEvalTodo(t.planId, t.triggerId)
    ElMessage.success('已忽略')
    load()
  } catch {
    /* 提示由 request 层统一弹 */
  }
}

const load = async () => {
  // 人才发展翼下不拉工作台数据（面板自己拉自己的）
  if (activeView.value !== 'my') return
  loading.value = true
  loadError.value = false
  try {
    const view = await getIdpMyWorkspace()
    todos.value = view.todos
    myPlans.value = view.myPlans
    subPlans.value = view.subPlans
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}

// 发展翼（重新）挂载时拉数：默认进页/从人才发展切回，各拉一次
watch(activeView, v => {
  if (v === 'my') load()
})

onMounted(load)
</script>

<style scoped>
/* 2026-12-19 路由改 bare 整页：原本依赖 MainLayout 的留白背景，现在自己补全屏底色 */
.idp-my {
  max-width: 1160px;
  margin: 0 auto;
  padding: 20px 24px 48px;
  min-height: 100vh;
  background: #f5f7fa;
  box-sizing: border-box;
}
.idp-my-head-row {
  display: flex;
  align-items: center;
  gap: 12px;
}
.idp-my-title {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
}
/* 页内横向双面板切换：做成大号分段控件（顶部横向菜单的形态） */
.idp-my-view {
  --el-radio-button-checked-bg-color: var(--color-primary, #2563eb);
  --el-radio-button-checked-text-color: #fff;
  --el-radio-button-checked-border-color: var(--color-primary, #2563eb);
}
.idp-my-tabs {
  margin-top: 16px;
}
.tab-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.tab-count {
  min-width: 18px;
  height: 18px;
  line-height: 18px;
  border-radius: 9px;
  background: var(--color-border, #e5e6eb);
  color: var(--color-text-secondary, #4e5969);
  font-size: 11px;
  text-align: center;
  padding: 0 5px;
}
.tab-count.is-todo {
  background: #fff7e8;
  color: #d25f00;
}
.tab-desc {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  margin: 0 0 14px;
}

/* 待办行 */
.todo-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.todo-row {
  display: flex;
  align-items: center;
  gap: 14px;
  width: 100%;
  text-align: left;
  background: var(--color-card, #fff);
  border: 1px solid transparent;
  border-radius: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
  padding: 13px 18px;
  cursor: pointer;
  font-family: inherit;
  font-size: 14px;
  color: var(--color-text, #1d2129);
}
.todo-row:hover {
  border-color: var(--color-primary, #2563eb);
}
.todo-badge {
  flex-shrink: 0;
  font-size: 12px;
  padding: 2px 10px;
  border-radius: 4px;
  white-space: nowrap;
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
.todo-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.todo-t1 {
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.todo-t2 {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.todo-due {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.todo-due.is-overdue {
  color: var(--color-danger, #f53f3f);
  background: #ffece8;
  padding: 2px 8px;
  border-radius: 4px;
}
.todo-ignore {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.todo-arrow {
  flex-shrink: 0;
  color: var(--color-text-muted, #86909c);
  font-size: 16px;
}
.empty-hint {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  line-height: 1.8;
}

/* 进度（表格内同款） */
.prog {
  display: flex;
  align-items: center;
  gap: 8px;
}
.prog-bar {
  width: 70px;
  height: 6px;
  border-radius: 3px;
  background: var(--color-border, #e5e6eb);
  overflow: hidden;
  flex-shrink: 0;
}
.prog-fill {
  height: 100%;
  background: var(--color-primary, #2563eb);
  border-radius: 3px;
}
.prog-num {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.pending-flag {
  font-size: 12px;
  color: #d25f00;
}
.muted {
  color: var(--color-text-muted, #86909c);
}
.idp-my-error {
  margin-top: 24px;
}
</style>
