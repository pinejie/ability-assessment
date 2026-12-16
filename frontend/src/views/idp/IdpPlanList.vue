<template>
  <div class="idp-page">
    <div class="idp-toolbar">
      <h1 class="idp-title">人才发展计划</h1>
      <el-radio-group v-if="!isHr" v-model="scope" class="idp-scope" @change="onScopeChange">
        <el-radio-button value="subordinate">我下属的</el-radio-button>
        <el-radio-button value="mine">我的</el-radio-button>
      </el-radio-group>
      <el-radio-group
        v-if="isHr"
        v-model="scope"
        class="idp-scope"
        @change="onScopeChange"
      >
        <el-radio-button value="all">全部计划</el-radio-button>
        <el-radio-button value="trash">回收站</el-radio-button>
      </el-radio-group>
      <el-button v-if="isHr && scope !== 'trash'" type="primary" @click="openInitiate">
        发起计划
      </el-button>
    </div>

    <!-- 筛选：部门 / 状态 / 年度（部门树与测评列表页同款：按维度授权分部裁剪） -->
    <div class="idp-filters">
      <el-tree-select
        v-model="filters.departmentId"
        :data="deptTree"
        :props="deptTreeProps"
        node-key="id"
        check-strictly
        filterable
        clearable
        placeholder="部门"
        style="width: 200px"
        @change="reload"
      />
      <el-select v-model="filters.status" placeholder="状态" clearable style="width: 140px"
                 @change="reload">
        <el-option label="全部" value="" />
        <el-option v-for="(s, i) in STATUS_OPTIONS" :key="i" :label="s" :value="i" />
      </el-select>
      <el-select v-model="filters.periodYear" placeholder="年度" clearable style="width: 120px"
                 @change="reload">
        <el-option v-for="y in yearOptions" :key="y" :label="y + ' 年'" :value="y" />
      </el-select>
    </div>

    <el-table v-loading="loading" :data="rows" style="width: 100%" class="idp-table">
      <el-table-column prop="resourceName" label="姓名" width="90" fixed />
      <el-table-column label="部门/岗位" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          {{ row.departmentName }}<template v-if="row.postName"> / {{ row.postName }}</template>
        </template>
      </el-table-column>
      <el-table-column prop="planName" label="计划名" min-width="200" show-overflow-tooltip />
      <el-table-column label="周期" width="150">
        <template #default="{ row }">
          {{ row.periodStart }} ~ {{ row.periodEnd }}
        </template>
      </el-table-column>
      <el-table-column label="状态" width="130" fixed="right">
        <template #default="{ row }">
          <IdpLampBand :status="row.status" :end-type="row.endType" size="mini" />
          <IdpStatusTag :status="row.status" />
        </template>
      </el-table-column>
      <el-table-column label="总进度" width="150">
        <template #default="{ row }">
          <div class="idp-progress">
            <div class="idp-progress-bar">
              <div class="idp-progress-fill" :style="{ width: (row.totalProgress || 0) + '%' }" />
            </div>
            <span class="idp-progress-num">
              {{ row.donePeriodCount || 0 }}/{{ row.totalPeriodCount || 0 }}
            </span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="标记" width="120">
        <template #default="{ row }">
          <span v-if="row.pendingFlag" class="idp-pending">{{ row.pendingFlag }}</span>
        </template>
      </el-table-column>
      <!-- 操作列（2026-12-16 重排）：每个状态最多 3 个按钮，按钮按状态互斥出现，
           一行放得下不折行；「结束」=手动提前结束（F11），「重新发起/删除」只在已作废 -->
      <el-table-column label="操作" width="180" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="goDetail(row.id)">详情</el-button>
          <!-- 本人/上级自助入口（消息链接之外的第二条路，2026-12-16 补）：
               状态 0 只有上级填第一部分；状态 1 双方都填；状态 2 只有上级合并 -->
          <el-button
            v-if="!isHr && row.status === 0 && isLeaderOf(row)"
            link
            type="primary"
            @click="router.push(`/idp/plans/${row.id}/part1`)"
          >填第一部分</el-button>
          <el-button
            v-if="!isHr && row.status === 1 && (isLeaderOf(row) || isSelfOf(row))"
            link
            type="primary"
            @click="router.push(`/idp/plans/${row.id}/fill`)"
          >去填写</el-button>
          <el-button
            v-if="!isHr && row.status === 2 && isLeaderOf(row)"
            link
            type="primary"
            @click="router.push(`/idp/plans/${row.id}/merge`)"
          >去合并</el-button>
          <el-button
            v-if="isHr && row.status <= 3"
            link
            type="danger"
            @click="openVoid(row)"
          >撤回</el-button>
          <el-button v-if="isHr && row.status === 3" link type="warning" @click="openFinish(row)">
            结束
          </el-button>
          <el-button v-if="isHr && row.status === 5" link type="primary" @click="openRelaunch(row)">
            重新发起
          </el-button>
          <el-button v-if="isHr && row.status === 5" link type="danger" @click="confirmDelete(row)">
            删除
          </el-button>
          <!-- 已结束 → 移入回收站（逻辑删除，可恢复；2026-12-16） -->
          <el-button v-if="isHr && row.status === 4 && scope !== 'trash'" link type="danger"
                     @click="confirmTrash(row)">
            移入回收站
          </el-button>
          <!-- 回收站内：恢复 / 彻底删除 -->
          <el-button v-if="isHr && scope === 'trash'" link type="primary"
                     @click="confirmRestore(row)">
            恢复
          </el-button>
          <el-button v-if="isHr && scope === 'trash'" link type="danger" @click="confirmPurge(row)">
            彻底删除
          </el-button>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty
          :description="isHr
            ? (scope === 'trash' ? '回收站是空的' : '还没有发展计划，由 HR 发起后出现在这里')
            : '没有符合条件的发展计划'"
        />
      </template>
    </el-table>

    <el-pagination
      v-model:current-page="pageNum"
      :page-size="pageSize"
      :total="total"
      layout="total, prev, pager, next"
      class="idp-pagination"
      @current-change="load"
    />

    <!-- 发起弹窗（D1，PC 恢复）：原地发起不跳页；移动端走独立页 /m/idp/initiate -->
    <IdpInitiateDialog v-if="isHr" v-model="dialogVisible" :prefill="relaunchDraft"
                       @created="onCreated" />


    <!-- 催办弹窗（D2）：留言可选，1 小时后端幂等 -->
    <el-dialog v-model="urgeVisible" title="催办" width="480px">
      <p class="idp-urge-plan">{{ urgePlan?.planName }}</p>
      <el-input v-model="urgeMessage" type="textarea" :rows="3"
                placeholder="留言（可选，将随通知发送给本人与上级）" maxlength="200" />
      <template #footer>
        <el-button @click="urgeVisible = false">取消</el-button>
        <el-button type="primary" :loading="urging" @click="doUrge">确认催办</el-button>
      </template>
    </el-dialog>

    <!-- 撤回弹窗：=作废+通知本人与上级，交互对齐测评任务撤回 -->
    <el-dialog v-model="voidVisible" title="撤回计划" width="480px" :close-on-click-modal="false">
      <el-alert type="warning" :closable="false" class="idp-void-alert">
        <template #title>撤回后计划作废，不可恢复</template>
        双方已填内容保留在系统里但计划不再流转；撤回原因将以通知发送给培养对象与直接上级。
      </el-alert>
      <p class="idp-urge-plan">{{ voidPlan?.planName }}</p>
      <el-input v-model="voidReason" type="textarea" :rows="3" maxlength="200"
                placeholder="请填写撤回原因（必填，5-200 字，将通知本人与上级）" />
      <template #footer>
        <el-button @click="voidVisible = false">取消</el-button>
        <el-button type="danger" :loading="voiding" :disabled="!canVoid" @click="doVoid">
          确认撤回
        </el-button>
      </template>
    </el-dialog>

    <!-- 手动提前结束（F11，2026-12-16 从详情页挪到列表）：只改状态不改进度，原因必填留痕 -->
    <el-dialog v-model="finishVisible" title="手动提前结束" width="440px">
      <p class="idp-finish-note">总进度停在实际值，未完成批次任务保持原样；原因必填留痕。</p>
      <el-input v-model="finishReason" type="textarea" :rows="3" placeholder="结束原因（必填）" />
      <template #footer>
        <el-button @click="finishVisible = false">取消</el-button>
        <el-button type="warning" :loading="finishing" @click="doFinish">确认结束</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * P1 HR 看板（F9）：状态/总进度一览 + 筛选 + 催办 + 发起入口。
 *
 * 催办按钮置灰 24h（04 文档 §五）：localStorage 记本次催办时间戳——
 * 后端幂等是 1h 兜底，前端 24h 是界面节奏；两边口径不同是有意的。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  deleteIdpPlan, finishIdpPlan, getRelaunchDraft, listIdpPlans, restoreIdpPlan,
  trashIdpPlan, urgeIdpPlan, voidIdpPlan,
} from '@/api/idp'
import type { IdpPlanRow, IdpRelaunchDraft } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpInitiateDialog from '@/components/idp/IdpInitiateDialog.vue'
import { deptTreeProps, useDepartmentTree } from '@/composables/useDepartmentTree'
import { useUserStore } from '@/stores/user'

const STATUS_OPTIONS = ['待上级填写', '双方填写中', '待合并', '执行中', '已结束', '已作废']
const URGE_KEY = 'idp-urge-at'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const isHr = computed(() => userStore.isAdmin)

/**
 * 列表视角（2026-12-16 补）：HR 默认 all（2026-12-17 修：原固定 subordinate，HR 进页
 * 空列表且「全部计划」tab 不高亮）；本人/上级二选一切换，默认「我下属的」——
 * 待填/待合并的 actionable 计划都在这边。
 * 后端口径：mine=我是培养对象，subordinate=我是直接上级，all/trash 仅 HR。
 */
const scope = ref<'mine' | 'subordinate' | 'all' | 'trash'>(userStore.isAdmin ? 'all' : 'subordinate')
const myResourceId = computed(() => userStore.user?.resourceId)

const isLeaderOf = (row: IdpPlanRow) => myResourceId.value === row.leaderResourceId
const isSelfOf = (row: IdpPlanRow) => myResourceId.value === row.resourceId

const onScopeChange = () => {
  pageNum.value = 1
  load()
}

const loading = ref(false)
const rows = ref<IdpPlanRow[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = 20
const filters = ref<{
  departmentId?: number
  status?: number | ''
  periodYear?: number
}>({})

const urgedIds = ref<Set<number>>(new Set())

const yearOptions = ref<number[]>([])
const { treeData: deptTree, load: loadDeptTree } = useDepartmentTree()

/** 发起弹窗（PC，2026-12-18 恢复）：原地发起不跳页；移动端仍走独立页 */
const dialogVisible = ref(false)
/** 重新发起预填：点「重新发起」时从接口 11 取，弹窗打开时由 prefill 回填 */
const relaunchDraft = ref<IdpRelaunchDraft | null>(null)

const urgeVisible = ref(false)
const finishVisible = ref(false)
const finishPlan = ref<IdpPlanRow | null>(null)
const finishReason = ref('')
const finishing = ref(false)
const voidVisible = ref(false)
const voidPlan = ref<IdpPlanRow | null>(null)
const voidReason = ref('')
const voiding = ref(false)
const canVoid = computed(() => {
  const r = voidReason.value.trim()
  return r.length >= 5 && r.length <= 200
})
const urgePlan = ref<IdpPlanRow | null>(null)
const urgeMessage = ref('')
const urging = ref(false)

const load = async () => {
  loading.value = true
  try {
    // HR 看全部或回收站；非 HR 用自己的视角
    const page = await listIdpPlans({
      scope: scope.value,
      departmentId: filters.value.departmentId,
      // 「全部」选项值为空串 → 不传状态条件，后端不过滤
      status: filters.value.status === '' ? undefined : filters.value.status,
      periodYear: filters.value.periodYear,
      pageNum: pageNum.value,
      pageSize,
    })
    rows.value = page.list
    total.value = page.total
    const years = new Set<number>()
    for (const r of page.list) if (r.periodYear) years.add(r.periodYear)
    if (years.size) yearOptions.value = [...years].sort((a, b) => b - a)
  } finally {
    loading.value = false
  }
}

const reload = () => {
  pageNum.value = 1
  load()
}

const goDetail = (id: number) => router.push(`/idp/plans/${id}`)

/** 发起计划：打开弹窗（PC 口径，2026-12-18 用户定稿弹窗只取消于移动端） */
const openInitiate = () => {
  relaunchDraft.value = null
  dialogVisible.value = true
}

/** 发起成功：关弹窗 + toast + 刷新列表 */
const onCreated = () => {
  dialogVisible.value = false
  ElMessage.success('计划已发起')
  reload()
}

// 催办先隐藏（2026-12-16 用户定）：按钮在模板里以 v-if=false 保留，本函数随之停用
// const openUrge = (row: IdpPlanRow) => {
//   urgePlan.value = row
//   urgeMessage.value = ''
//   urgeVisible.value = true
// }

const openFinish = (row: IdpPlanRow) => {
  finishPlan.value = row
  finishReason.value = ''
  finishVisible.value = true
}

const doFinish = async () => {
  if (!finishPlan.value || !finishReason.value.trim()) {
    ElMessage.warning('请填写结束原因')
    return
  }
  finishing.value = true
  try {
    await finishIdpPlan(finishPlan.value.id, finishReason.value.trim())
    finishVisible.value = false
    ElMessage.success('计划已结束')
    reload()
  } finally {
    finishing.value = false
  }
}

const openVoid = (row: IdpPlanRow) => {
  voidPlan.value = row
  voidReason.value = ''
  voidVisible.value = true
}

const doVoid = async () => {
  if (!voidPlan.value) return
  voiding.value = true
  try {
    await voidIdpPlan(voidPlan.value.id, voidReason.value.trim())
    voidVisible.value = false
    ElMessage.success('已撤回，通知已发送给本人与上级')
    reload()
  } catch {
    // 错误信息由 request 拦截器统一弹出
  } finally {
    voiding.value = false
  }
}

/** 已作废计划 → 取原配置预填，打开发起弹窗（PC 口径） */
const openRelaunch = async (row: IdpPlanRow) => {
  try {
    relaunchDraft.value = await getRelaunchDraft(row.id)
  } catch {
    relaunchDraft.value = null
  }
  dialogVisible.value = true
}

/** 已作废计划 → 彻底删除（真删，不可恢复） */
const confirmDelete = (row: IdpPlanRow) => {
  ElMessageBox.confirm(
    `确定删除已作废的计划「${row.planName}」吗？双方已填的全部内容（含复盘、评价、填写记录）将一并删除，删除后不可恢复。`,
    '删除计划',
    { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
  )
    .then(async () => {
      await deleteIdpPlan(row.id)
      ElMessage.success('计划已删除')
      reload()
    })
    .catch(() => { /* 用户取消 */ })
}

/** 已结束计划 → 移入回收站（逻辑删除，可恢复；回收站不限量不限时） */
const confirmTrash = (row: IdpPlanRow) => {
  ElMessageBox.confirm(
    `确定把已结束的计划「${row.planName}」移入回收站吗？数据原样保留，可随时恢复。`,
    '移入回收站',
    { confirmButtonText: '移入', cancelButtonText: '取消', type: 'warning' },
  )
    .then(async () => {
      await trashIdpPlan(row.id)
      ElMessage.success('已移入回收站')
      reload()
    })
    .catch(() => { /* 用户取消 */ })
}

/** 回收站恢复：同培养对象同期已建新计划时后端会阻断（40901） */
const confirmRestore = (row: IdpPlanRow) => {
  ElMessageBox.confirm(
    `确定恢复计划「${row.planName}」吗？若该培养对象同期已重新发起计划，恢复将被阻断。`,
    '恢复计划',
    { confirmButtonText: '恢复', cancelButtonText: '取消', type: 'info' },
  )
    .then(async () => {
      await restoreIdpPlan(row.id)
      ElMessage.success('已恢复，回到全部计划列表')
      reload()
    })
    .catch(() => { /* 用户取消 */ })
}

/** 回收站物理删除：真删含全部填写内容，不可恢复 */
const confirmPurge = (row: IdpPlanRow) => {
  ElMessageBox.confirm(
    `确定彻底删除计划「${row.planName}」吗？双方已填的全部内容（含复盘、评价、填写记录）将永久清除，不可恢复。`,
    '彻底删除',
    {
      confirmButtonText: '永久删除',
      cancelButtonText: '取消',
      type: 'warning',
      confirmButtonClass: 'el-button--danger',
    },
  )
    .then(async () => {
      await deleteIdpPlan(row.id)
      ElMessage.success('计划已彻底删除')
      reload()
    })
    .catch(() => { /* 用户取消 */ })
}

const doUrge = async () => {
  if (!urgePlan.value) return
  urging.value = true
  try {
    await urgeIdpPlan(urgePlan.value.id, urgeMessage.value || undefined)
    // 按钮置灰 24h：本机记忆（04 文档 §五），换浏览器不记忆无妨——后端 1h 幂等兜底
    const next = new Set(urgedIds.value)
    next.add(urgePlan.value.id)
    urgedIds.value = next
    try {
      localStorage.setItem(
        URGE_KEY,
        JSON.stringify({ [urgePlan.value.id]: Date.now() + 24 * 3600_000 }),
      )
    } catch { /* 隐私模式等场景忽略 */ }
    urgeVisible.value = false
    ElMessage.success('已催办')
  } finally {
    urging.value = false
  }
}

const restoreUrgeState = () => {
  try {
    const raw = localStorage.getItem(URGE_KEY)
    if (!raw) return
    const map = JSON.parse(raw) as Record<string, number>
    const now = Date.now()
    const alive = new Set<number>()
    for (const [id, until] of Object.entries(map)) {
      if (until > now) alive.add(Number(id))
    }
    urgedIds.value = alive
  } catch {
    urgedIds.value = new Set()
  }
}

/** 详情页「重新发起」跳过来时带 ?relaunch=计划id，取预填并打开弹窗后抹掉参数 */
const restoreRelaunch = async () => {
  const id = Number(route.query.relaunch)
  if (!id) return
  router.replace({ path: route.path })
  try {
    relaunchDraft.value = await getRelaunchDraft(id)
  } catch {
    relaunchDraft.value = null
  }
  dialogVisible.value = true
}

onMounted(() => {
  load()
  loadDeptTree()
  restoreUrgeState()
  restoreRelaunch()
})
</script>

<style scoped>
.idp-page {
  max-width: 1280px;
}
.idp-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
  gap: 12px;
}
.idp-scope {
  margin-right: auto;
}
.idp-title {
  font-size: 20px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
  margin: 0;
}
.idp-filters {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}
.idp-table {
  border-radius: 8px;
}
.idp-table :deep(.row-dim) {
  opacity: 0.55;
}
.idp-progress {
  display: flex;
  align-items: center;
  gap: 8px;
}
.idp-progress-bar {
  flex: 1;
  height: 6px;
  border-radius: 3px;
  background: var(--color-border, #e5e6eb);
  overflow: hidden;
}
.idp-progress-fill {
  height: 100%;
  background: var(--color-primary, #2563eb);
  border-radius: 3px;
}
.idp-progress-num {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.idp-pending {
  color: #d25f00;
  background: #fff7e8;
  border-radius: 4px;
  padding: 1px 8px;
  font-size: 12px;
}
.idp-pagination {
  margin-top: 16px;
  justify-content: flex-end;
}
.idp-urge-plan {
  margin: 0 0 10px;
  color: var(--color-text-secondary, #4e5969);
  font-size: 13px;
}
.idp-void-alert {
  margin-bottom: 12px;
}
.idp-finish-note {
  margin: 0 0 10px;
  color: var(--color-text-secondary, #4e5969);
  font-size: 13px;
}
</style>
