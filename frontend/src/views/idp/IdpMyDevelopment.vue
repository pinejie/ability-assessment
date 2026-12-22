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

        <!-- 待办列表抽成共用件（2026-12-19）：独立菜单页 /idp/todo 同款 -->
        <IdpTodoList :todos="todos" :loading="loading" @changed="load" />
      </el-tab-pane>

      <el-tab-pane name="mine">
        <template #label>
          <span class="tab-label">
            我的计划
            <span v-if="myPlans.length" class="tab-count">{{ myPlans.length }}</span>
          </span>
        </template>

        <!-- 我的计划表格抽成共用件（2026-12-19）：独立菜单页 /idp/my-plans 同款 -->
        <IdpMyPlanTable :plans="myPlans" :loading="loading" />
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
                @click="router.push(`/idp/plans/${row.id}/part1`)"
              >填第一部分</el-button>
              <el-button
                v-if="row.status === 1"
                link type="primary"
                @click="router.push(`/idp/plans/${row.id}/fill`)"
              >去填写</el-button>
              <el-button
                v-if="row.status === 2"
                link type="primary"
                @click="router.push(`/idp/plans/${row.id}/merge`)"
              >去合并</el-button>
              <el-button link type="primary" @click="router.push(`/idp/plans/${row.id}?maskSelf=1`)">详情</el-button>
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
import { getIdpMyWorkspace } from '@/api/idp'
import type { IdpTodoRow, IdpPlanRow } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpTodoList from '@/components/idp/IdpTodoList.vue'
import IdpMyPlanTable from '@/components/idp/IdpMyPlanTable.vue'
import IdpHrPanel from '@/views/idp/IdpHrPanel.vue'
import { useHrRole } from '@/composables/useHrRole'

const router = useRouter()
const route = useRoute()
const { isHr, hrResolved } = useHrRole()

// 翼切换：人才发展面板只在 ?view=hr 挂载（挂载即拉数），回「我的」卸载
// 初始认 ?view=hr 不能只看 isHr：维度管理员（非 admin 标记）的授权名单没回来前
// isHr=false，直接按 false 判定会让刷新/回退掉回「我的发展」翼。名单到手后再认。
const activeView = ref<'my' | 'hr'>(
  route.query.view === 'hr' && isHr.value ? 'hr' : 'my',
)
watch(activeView, (v) => {
  const query = { ...route.query }
  if (v === 'hr') query.view = 'hr'
  else delete query.view
  router.replace({ query })
})
watch([isHr, hrResolved], ([hr, resolved]) => {
  if (!resolved) return
  // 非 HR 停在人才发展翼（如授权被收）→ 立即送回发展翼
  if (!hr) {
    if (activeView.value === 'hr') activeView.value = 'my'
    return
  }
  // 维度管理员刷新/回退带 ?view=hr：名单回来后补认回人才发展翼
  if (activeView.value === 'my' && route.query.view === 'hr') activeView.value = 'hr'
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
/* 2026-12-19 挂进 IdpLayout：外层已有留白与底色，这里只收内容宽度 */
.idp-my {
  max-width: 1160px;
  margin: 0 auto;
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
