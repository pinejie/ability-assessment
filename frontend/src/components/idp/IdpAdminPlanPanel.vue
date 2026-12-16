<template>
  <div class="idp-admin-panel">
    <!-- 筛选：部门 / 状态 / 年度（部门树按维度授权分部裁剪，同测评列表页） -->
    <div class="ap-filters">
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
      <el-button type="primary" class="ap-create" @click="openCreate">发起计划</el-button>
    </div>

    <el-table v-loading="loading" :data="rows" style="width: 100%" class="ap-table">
      <el-table-column prop="resourceName" label="姓名" width="90" fixed />
      <el-table-column label="部门/岗位" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          {{ row.departmentName }}<template v-if="row.postName"> / {{ row.postName }}</template>
        </template>
      </el-table-column>
      <el-table-column prop="planName" label="计划名" min-width="200" show-overflow-tooltip />
      <el-table-column label="周期" width="150">
        <template #default="{ row }">{{ row.periodStart }} ~ {{ row.periodEnd }}</template>
      </el-table-column>
      <el-table-column label="状态" width="130" fixed="right">
        <template #default="{ row }">
          <IdpLampBand :status="row.status" :end-type="row.endType" size="mini" />
          <IdpStatusTag :status="row.status" />
        </template>
      </el-table-column>
      <el-table-column label="总进度" width="150">
        <template #default="{ row }">
          <div class="ap-progress">
            <div class="ap-progress-bar">
              <div class="ap-progress-fill" :style="{ width: (row.totalProgress || 0) + '%' }" />
            </div>
            <span class="ap-progress-num">
              {{ row.donePeriodCount || 0 }}/{{ row.totalPeriodCount || 0 }}
            </span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="150" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="router.push(`/idp/plans/${row.id}?bare=1`)">详情</el-button>
          <el-button
            v-if="row.status <= 3"
            link
            type="danger"
            @click="openVoid(row)"
          >撤回</el-button>
          <el-button v-if="row.status === 3" link type="warning" @click="openFinish(row)">结束</el-button>
          <el-button v-if="row.status === 5" link type="primary" @click="openRelaunch(row)">
            重新发起
          </el-button>
          <el-button v-if="row.status === 5" link type="danger" @click="confirmDelete(row)">删除</el-button>
          <el-button v-if="row.status === 4" link type="danger" @click="confirmTrash(row)">
            移入回收站
          </el-button>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty description="本维度还没有发展计划，由 HR 发起后出现在这里" />
      </template>
    </el-table>

    <el-pagination
      v-model:current-page="pageNum"
      :page-size="pageSize"
      :total="total"
      layout="total, prev, pager, next"
      class="ap-pagination"
      @current-change="load"
    />

    <IdpInitiateDialog v-model="dialogVisible" :prefill="relaunchDraft" @created="onCreated" />

    <!-- 回收站入口：已结束计划的恢复/彻底删除走列表页，这里只给提示 -->
    <!-- 撤回弹窗：=作废+通知本人与上级 -->
    <el-dialog v-model="voidVisible" title="撤回计划" width="480px" :close-on-click-modal="false">
      <el-alert type="warning" :closable="false" class="ap-alert">
        <template #title>撤回后计划作废，不可恢复</template>
        双方已填内容保留在系统里但计划不再流转；撤回原因将以通知发送给培养对象与直接上级。
      </el-alert>
      <p class="ap-dialog-plan">{{ voidPlan?.planName }}</p>
      <el-input v-model="voidReason" type="textarea" :rows="3" maxlength="200"
                placeholder="请填写撤回原因（必填，5-200 字，将通知本人与上级）" />
      <template #footer>
        <el-button @click="voidVisible = false">取消</el-button>
        <el-button type="danger" :loading="voiding" :disabled="!canVoid" @click="doVoid">
          确认撤回
        </el-button>
      </template>
    </el-dialog>

    <!-- 手动提前结束：只改状态不改进度，原因必填留痕 -->
    <el-dialog v-model="finishVisible" title="手动提前结束" width="440px">
      <p class="ap-dialog-plan">总进度停在实际值，未完成批次任务保持原样；原因必填留痕。</p>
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
 * 「我的发展」里 HR 管理视角的「人才发展」tab 内容（2026-12-18 新写，不复用列表页）：
 * 与菜单列表页的差异——没有视角切换（本页天然 HR 视角）、没有回收站（回收站
 * 仍走菜单列表页）、没有催办（按钮 2026-12-16 已停用）；数据按当前维度隔离
 * （后端 list() 已补 dimension_id 条件），跟随「我的发展」入口所选维度联动。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  deleteIdpPlan, finishIdpPlan, getRelaunchDraft, listIdpPlans, trashIdpPlan, voidIdpPlan,
} from '@/api/idp'
import type { IdpPlanRow, IdpRelaunchDraft } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpInitiateDialog from '@/components/idp/IdpInitiateDialog.vue'
import { deptTreeProps, useDepartmentTree } from '@/composables/useDepartmentTree'

const STATUS_OPTIONS = ['待上级填写', '双方填写中', '待合并', '执行中', '已结束', '已作废']

const emit = defineEmits<{ (e: 'loaded', count: number): void }>()

const router = useRouter()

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

const yearOptions = ref<number[]>([])
const { treeData: deptTree, load: loadDeptTree } = useDepartmentTree()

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
      scope: 'all',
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
    emit('loaded', page.total)
  } finally {
    loading.value = false
  }
}

const reload = () => {
  pageNum.value = 1
  load()
}

const openCreate = () => {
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

/** 已作废计划 → 取原配置预填，打开发起弹窗 */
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

/** 已结束计划 → 移入回收站（逻辑删除，可恢复） */
const confirmTrash = (row: IdpPlanRow) => {
  ElMessageBox.confirm(
    `确定把已结束的计划「${row.planName}」移入回收站吗？数据原样保留，可在人才发展列表页恢复。`,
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

onMounted(() => {
  load()
  loadDeptTree()
})
</script>

<style scoped>
.idp-admin-panel {
  width: 100%;
}
.ap-filters {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
  flex-wrap: wrap;
  align-items: center;
}
.ap-create {
  margin-left: auto;
}
.ap-table {
  border-radius: 8px;
}
.ap-progress {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ap-progress-bar {
  flex: 1;
  height: 6px;
  border-radius: 3px;
  background: var(--color-border, #e5e6eb);
  overflow: hidden;
}
.ap-progress-fill {
  height: 100%;
  background: var(--color-primary, #2563eb);
  border-radius: 3px;
}
.ap-progress-num {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.ap-pagination {
  margin-top: 16px;
  justify-content: flex-end;
}
.ap-alert {
  margin-bottom: 12px;
}
.ap-dialog-plan {
  margin: 0 0 10px;
  color: var(--color-text-secondary, #4e5969);
  font-size: 13px;
}
</style>
