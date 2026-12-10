<template>
  <div class="idp-page">
    <div class="idp-toolbar">
      <h1 class="idp-title">人才发展计划</h1>
      <el-button v-if="isHr" type="primary" @click="dialogVisible = true">发起计划</el-button>
    </div>

    <!-- 筛选：部门 / 状态 / 年度（P1 线框：筛选在标题行下） -->
    <div class="idp-filters">
      <el-select v-model="filters.scope" style="width: 130px" @change="reload">
        <el-option label="全部计划" value="all" />
        <el-option label="我发起的（下属）" value="subordinate" />
        <el-option label="我的计划" value="mine" />
      </el-select>
      <el-select v-model="filters.departmentId" placeholder="部门" clearable filterable
                 style="width: 180px" @change="reload">
        <el-option v-for="d in deptOptions" :key="d.id" :label="d.name" :value="d.id" />
      </el-select>
      <el-select v-model="filters.status" placeholder="状态" clearable style="width: 140px"
                 @change="reload">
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
      <el-table-column label="操作" width="180" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="goDetail(row.id)">详情</el-button>
          <el-button
            v-if="isHr && row.status <= 2"
            link
            type="danger"
            @click="openVoid(row)"
          >撤回</el-button>
          <el-button
            v-if="isHr && row.status <= 3"
            link
            type="warning"
            :disabled="urgedIds.has(row.id)"
            @click="openUrge(row)"
          >
            {{ urgedIds.has(row.id) ? '已催办' : '催办' }}
          </el-button>
          <el-button v-if="isHr && row.status === 5" link type="primary" @click="openRelaunch(row)">
            重新发起
          </el-button>
          <el-button v-if="isHr && row.status === 5" link type="danger" @click="confirmDelete(row)">
            删除
          </el-button>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty description="还没有发展计划，由 HR 发起后出现在这里" />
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
import { deleteIdpPlan, getRelaunchDraft, listIdpPlans, urgeIdpPlan, voidIdpPlan } from '@/api/idp'
import type { IdpPlanRow, IdpRelaunchDraft } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpInitiateDialog from '@/components/idp/IdpInitiateDialog.vue'
import { useUserStore } from '@/stores/user'
import { listSubCompanyTree } from '@/api/ecology'

const STATUS_OPTIONS = ['待上级填写', '双方填写中', '待合并', '执行中', '已结束', '已作废']
const URGE_KEY = 'idp-urge-at'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const isHr = computed(() => userStore.isAdmin)

const loading = ref(false)
const rows = ref<IdpPlanRow[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = 20
const filters = ref<{
  scope: 'all' | 'subordinate' | 'mine'
  departmentId?: number
  status?: number
  periodYear?: number
}>({ scope: 'all' })

const urgedIds = ref<Set<number>>(new Set())

const yearOptions = ref<number[]>([])
const deptOptions = ref<{ id: number; name: string }[]>([])

const dialogVisible = ref(false)
/** 重新发起预填：点「重新发起」时从接口 11 取，弹窗打开时由 prefill 回填 */
const relaunchDraft = ref<IdpRelaunchDraft | null>(null)
const urgeVisible = ref(false)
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
    const page = await listIdpPlans({
      scope: filters.value.scope,
      departmentId: filters.value.departmentId,
      status: filters.value.status,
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

const loadDepts = async () => {
  try {
    const tree = await listSubCompanyTree()
    const flat: { id: number; name: string }[] = []
    const walk = (nodes: { id: number; name: string; children?: unknown[] }[]) => {
      for (const n of nodes) {
        flat.push({ id: n.id, name: n.name })
        if (n.children) walk(n.children as typeof nodes)
      }
    }
    walk(tree)
    deptOptions.value = flat
  } catch {
    deptOptions.value = []
  }
}

const goDetail = (id: number) => router.push(`/idp/plans/${id}`)

const onCreated = () => {
  dialogVisible.value = false
  ElMessage.success('计划已发起')
  reload()
}

const openUrge = (row: IdpPlanRow) => {
  urgePlan.value = row
  urgeMessage.value = ''
  urgeVisible.value = true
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
  loadDepts()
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
</style>
