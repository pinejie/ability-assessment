<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-resp">
      <div class="idp-resp-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-resp-title">待我评价</h1>
        <p class="idp-resp-sub">您负责的发展计划任务，按评价批次提交（可整条不评；提交后不可改）。</p>
      </div>

      <div v-for="g in groups" :key="g.key" class="idp-resp-card">
        <div class="idp-resp-card-head">
          <div>
            <b class="idp-resp-plan">{{ g.planName }}</b>
            <p class="idp-resp-meta">
              培养对象 {{ g.resourceName }}
              · {{ g.modeLabel }}（{{ g.periodStart }} ~ {{ g.periodEnd }}）
            </p>
          </div>
          <span class="idp-resp-count">{{ g.pendingCount }}/{{ g.items.length }} 待评</span>
        </div>
        <el-table :data="g.items" style="width: 100%">
          <el-table-column prop="itemName" label="能力项" width="140" show-overflow-tooltip />
          <el-table-column prop="content" label="任务内容" min-width="220" show-overflow-tooltip />
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <span :class="statusCls(row.status)">{{ statusName(row.status) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="120" fixed="right">
            <template #default="{ row }">
              <el-button v-if="!row.evaluated" link type="primary" @click="openWrite(row)">
                评价
              </el-button>
              <span v-else class="idp-resp-done">已评</span>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <template v-if="groups.length">
        <!-- 评价弹窗（一次一个任务；同批次可连续评） -->
        <el-dialog v-model="writeVisible" :title="`评价 · ${writeTarget?.itemName || ''}`" width="520px">
          <p class="idp-dialog-note">
            {{ writeTarget?.planName }} {{ batchLabel(writeTarget) }} ·
            培养对象 {{ writeTarget?.resourceName }}
          </p>
          <p class="idp-dialog-task">{{ writeTarget?.content }}</p>
          <el-input v-model="writeComment" type="textarea" :rows="4" maxlength="500"
                    placeholder="评价反馈（可选；提交后不可修改）" />
          <template #footer>
            <el-button @click="writeVisible = false">取消</el-button>
            <el-button type="primary" :loading="submitting" @click="doSubmit">提交评价</el-button>
          </template>
        </el-dialog>
      </template>

      <el-empty v-if="!loading && !groups.length" description="暂无待评价任务——被指定为责任人后，对应计划触发评价时会出现在这里。" />
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 待我评价列表（接口 13）：跨计划按 owner_ids 路由。落点 = S1 推送 /idp/responsible。
 * 2026-12-17 按评价触发批次（sql/84）归组：一次触发一轮评价，同批任务一次评完；
 * 已评任务只读，跨批次（新触发）可再评。
 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useRouter } from 'vue-router'
import PaBackLink from '@/components/PaBackLink.vue'
import { listIdpResponsibleTasks, submitIdpResponsibleReview } from '@/api/idp'
import type { IdpResponsibleTaskRow } from '@/types/idp'

const STATUS: Record<number, { name: string; cls: string }> = {
  0: { name: '进行中', cls: 'st-blue' },
  1: { name: '已完成', cls: 'st-green' },
  2: { name: '已逾期', cls: 'st-orange' },
  3: { name: '逾期完成', cls: 'st-ink' },
}

const loading = ref(false)
const router = useRouter()
const rows = ref<IdpResponsibleTaskRow[]>([])
const writeVisible = ref(false)
const writeTarget = ref<IdpResponsibleTaskRow | null>(null)
const writeComment = ref('')
const submitting = ref(false)

interface RespGroup {
  key: string
  planId: number
  triggerId: number
  modeLabel: string
  planName: string
  resourceName: string
  periodNo: number
  periodStart: string
  periodEnd: string
  items: IdpResponsibleTaskRow[]
  pendingCount: number
}

const batchLabel = (row: IdpResponsibleTaskRow | null) =>
  row ? (row.evalMode === 2 ? '计划已结束' : `区间${row.periodNo}`) : ''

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
        periodNo: t.periodNo ?? 0,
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
    (b.pendingCount - a.pendingCount) || (a.periodNo - b.periodNo))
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

const statusName = (s: number) => STATUS[s]?.name ?? '—'
const statusCls = (s: number) => STATUS[s]?.cls ?? ''

const openWrite = (row: IdpResponsibleTaskRow) => {
  writeTarget.value = row
  writeComment.value = ''
  writeVisible.value = true
}

const doSubmit = async () => {
  if (!writeTarget.value) return
  submitting.value = true
  try {
    await submitIdpResponsibleReview({
      planId: writeTarget.value.planId,
      triggerId: writeTarget.value.triggerId,
      items: [{ taskId: writeTarget.value.taskId, comment: writeComment.value || undefined }],
    })
    writeVisible.value = false
    ElMessage.success('评价已提交')
    load()
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.idp-resp {
  max-width: 1100px;
  margin: 0 auto;
  padding: 20px 24px 40px;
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
.idp-resp-done {
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
}
.st-blue {
  color: #1d4ed8;
}
.st-green {
  color: #008c1e;
}
.st-orange {
  color: #d25f00;
}
.st-ink {
  color: #1d2129;
}
.idp-dialog-note {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-dialog-task {
  margin: 0 0 10px;
  font-size: 13px;
  color: var(--color-text, #1d2129);
  white-space: pre-wrap;
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
  padding: 8px 10px;
}
</style>
