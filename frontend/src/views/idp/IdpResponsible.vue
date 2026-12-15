<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-resp">
      <div class="idp-resp-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-resp-title">待我评价</h1>
        <p class="idp-resp-sub">您负责的发展计划任务，按区间提交评价（可整条不评）。</p>
      </div>

      <el-table v-loading="loading" :data="rows" style="width: 100%">
        <el-table-column prop="planName" label="计划" min-width="200" show-overflow-tooltip />
        <el-table-column prop="resourceName" label="培养对象" width="100" />
        <el-table-column label="区间" width="190">
          <template #default="{ row }">
            区间{{ row.periodNo }} {{ row.periodStart }} ~ {{ row.periodEnd }}
          </template>
        </el-table-column>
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
        <template #empty>
          <el-empty description="暂无您负责的任务" />
        </template>
      </el-table>

      <!-- 评价弹窗（M5 的 PC 版） -->
      <el-dialog v-model="writeVisible" :title="`评价 · ${writeTarget?.itemName || ''}`" width="520px">
        <p class="idp-dialog-note">
          {{ writeTarget?.planName }} 区间{{ writeTarget?.periodNo }} ·
          培养对象 {{ writeTarget?.resourceName }}
        </p>
        <p class="idp-dialog-task">{{ writeTarget?.content }}</p>
        <el-input v-model="writeComment" type="textarea" :rows="4" maxlength="500"
                  placeholder="评价反馈（可选；留空提交即为「该区间未评」）" />
        <template #footer>
          <el-button @click="writeVisible = false">取消</el-button>
          <el-button type="primary" :loading="submitting" @click="doSubmit">提交评价</el-button>
        </template>
      </el-dialog>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 待我评价列表（接口 13）：跨计划按 owner_ids 路由。落点 = S1 推送 /idp/responsible。
 * 评价按（区间 × 责任人）一次一提——同区间同计划的任务合并到一条评价里提交（接口 14）。
 */
import { onMounted, ref } from 'vue'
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
      periodId: writeTarget.value.periodId,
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
