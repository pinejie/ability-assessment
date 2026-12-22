<template>
  <div class="idp-page">
    <div class="idp-toolbar">
      <el-radio-group
        v-model="scope"
        class="idp-scope"
        @change="onScopeChange"
      >
        <el-radio-button value="all">全部计划</el-radio-button>
        <el-radio-button value="trash">回收站</el-radio-button>
      </el-radio-group>
      <el-select
        :model-value="dimensionStore.currentId"
        class="idp-dim"
        placeholder="选择维度"
        :loading="dimensionStore.loading"
        :disabled="!dimensionStore.dimensions.length"
        @change="onDimensionChange"
      >
        <el-option
          v-for="d in dimensionStore.dimensions"
          :key="d.id"
          :label="d.dimensionName"
          :value="d.id"
        />
      </el-select>
      <el-button v-if="scope !== 'trash'" type="primary" @click="openInitiate">
        发起计划
      </el-button>
    </div>

    <!-- 筛选：人员 / 部门 / 状态 / 年度（部门树与测评列表页同款：按维度授权分部裁剪；
         2026-12-19 人员筛选改选人组件，与发起计划培养对象同款交互） -->
    <div class="idp-filters">
      <ResourceAutocomplete
        v-model="filters.resourceId"
        placeholder="按培养对象查"
        dimension-scoped
        style="width: 220px"
        @update:model-value="onPersonChange"
      />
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
          <el-button
            v-if="row.status <= 3"
            link
            type="danger"
            @click="openVoid(row)"
          >撤回</el-button>
          <el-button v-if="row.status === 3" link type="warning" @click="openFinish(row)">
            结束
          </el-button>
          <el-button v-if="row.status === 5" link type="primary" @click="openRelaunch(row)">
            重新发起
          </el-button>
          <el-button v-if="row.status === 5" link type="danger" @click="confirmDelete(row)">
            删除
          </el-button>
          <!-- 已结束 → 移入回收站（逻辑删除，可恢复；2026-12-16） -->
          <el-button v-if="row.status === 4 && scope !== 'trash'" link type="danger"
                     @click="confirmTrash(row)">
            移入回收站
          </el-button>
          <!-- 回收站内：恢复 / 彻底删除 -->
          <el-button v-if="scope === 'trash'" link type="primary"
                     @click="confirmRestore(row)">
            恢复
          </el-button>
          <el-button v-if="scope === 'trash'" link type="danger" @click="confirmPurge(row)">
            彻底删除
          </el-button>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty
          :description="scope === 'trash' ? '回收站是空的' : '还没有发展计划，由 HR 发起后出现在这里'"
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
    <IdpInitiateDialog v-model="dialogVisible" :prefill="relaunchDraft"
                       @created="onCreated" />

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
 * 人才发展面板（2026-12-19 从 IdpPlanList 抽出，HR 专用）：
 * 「我的发展」页顶部横向切换的「人才发展」一翼，也可作为独立页渲染（/idp/plans，
 * 推送通知与历史链接的落点）。内容=状态/总进度一览 + 筛选 + 发起弹窗 +
 * 撤回/结束/回收站全套 HR 操作；面板内自带维度切换（切了按新维度重新拉数）。
 * 催办入口 2026-12-16 起在界面上隐藏（用户定），本面板不再带催办状态。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  deleteIdpPlan, finishIdpPlan, getRelaunchDraft, listIdpPlans, restoreIdpPlan,
  trashIdpPlan, voidIdpPlan,
} from '@/api/idp'
import type { IdpPlanRow, IdpRelaunchDraft } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpInitiateDialog from '@/components/idp/IdpInitiateDialog.vue'
import ResourceAutocomplete from '@/components/ResourceAutocomplete.vue'
import { deptTreeProps, useDepartmentTree } from '@/composables/useDepartmentTree'
import { useDimensionStore } from '@/stores/dimension'

const STATUS_OPTIONS = ['待上级填写', '双方填写中', '待合并', '执行中', '已结束', '已作废']

const router = useRouter()
const route = useRoute()
const dimensionStore = useDimensionStore()

/** HR 专用面板：scope 固定 all/trash（后端 requireHr 把门） */
const scope = ref<'all' | 'trash'>('all')

const onScopeChange = () => {
  pageNum.value = 1
  load()
}

/** 面板内维度切换：与布局顶栏同口径——持久化选择后整页刷新（所有请求都换维度） */
const onDimensionChange = (id: number) => {
  if (id === dimensionStore.currentId) return
  dimensionStore.setCurrent(id)
  window.location.reload()
}

const loading = ref(false)
const rows = ref<IdpPlanRow[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = 20
const filters = ref<{
  resourceId?: number
  departmentId?: number
  status?: number | ''
  periodYear?: number
}>({})

const yearOptions = ref<number[]>([])
const { treeData: deptTree, load: loadDeptTree } = useDepartmentTree()

/** 发起弹窗（PC，2026-12-18 恢复）：原地发起不跳页；移动端仍走独立页 */
const dialogVisible = ref(false)
/** 重新发起预填：点「重新发起」时从接口 11 取，弹窗打开时由 prefill 回填 */
const relaunchDraft = ref<IdpRelaunchDraft | null>(null)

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

const load = async () => {
  loading.value = true
  try {
    const page = await listIdpPlans({
      scope: scope.value,
      resourceId: filters.value.resourceId,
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

// 选人组件点 × 清空只发 update:modelValue（change 只在选中时发），
// 这里统一在 v-model 更新时刷新，避免清空后列表还停在旧过滤结果
const onPersonChange = () => reload()

const goDetail = (id: number) => router.push(`/idp/plans/${id}`)

/** 发起计划：打开弹窗（PC 口径，2026-12-18 用户定稿弹窗只取消于移动端） */
const openInitiate = () => {
  relaunchDraft.value = null
  dialogVisible.value = true
}

const onCreated = () => {
  dialogVisible.value = false
  ElMessage.success('计划已发起')
  reload()
}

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
  // 裸页（/idp/my 整页、?bare=1 嵌入）不经 MainLayout，没人拉维度列表；
  // 面板自带维度切换，列表为空就自己补拉一次（带主框架的 /idp/plans 已由布局拉过，这里跳过）
  if (!dimensionStore.dimensions.length) {
    dimensionStore.load().catch(() => { /* 失败保留下拉禁用态，列表取数不依赖它 */ })
  }
  load()
  loadDeptTree()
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
.idp-dim {
  width: 160px;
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
