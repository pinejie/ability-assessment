<template>
  <div class="idp-page" v-loading="loading">
    <div v-if="detail" class="idp-detail">
      <!-- 头部：计划名 + 灯带 + 基本信息行 -->
      <div class="idp-detail-head">
        <PaBackLink size="pc" @click="router.back()" />
        <div class="idp-detail-title-row">
          <h1 class="idp-detail-title">{{ detail.planName }}</h1>
          <IdpLampBand :status="detail.status" :end-type="detail.endType" size="lg" />
          <IdpStatusTag :status="detail.status" />
        </div>
        <div class="idp-detail-facts">
          <span>培养对象 {{ detail.resourceName }}</span>
          <span>{{ detail.departmentName }} / {{ detail.postName || '—' }}</span>
          <span>直接上级 {{ detail.leaderName }}</span>
          <span>周期 {{ detail.periodStart }} ~ {{ detail.periodEnd }}</span>
          <span>进度 {{ detail.donePeriodCount }}/{{ detail.totalPeriodCount }}</span>
          <span v-if="detail.endReason" class="idp-detail-end-reason">
            结束原因：{{ detail.endReason }}
          </span>
        </div>
      </div>

      <!-- Tab：发展目标 / 发展计划 / 复盘记录 / 时间线 -->
      <el-tabs v-model="tab" class="idp-detail-tabs">
        <el-tab-pane label="发展目标" name="goals">
          <div class="idp-section">
            <h3 class="idp-section-title">绩效目标</h3>
            <ol class="idp-goal-list">
              <li v-for="g in detail.goals" :key="g.sort">{{ g.content }}</li>
              <li v-if="!detail.goals?.length" class="idp-empty">尚未填写（上级确认第一部分后出现）</li>
            </ol>
            <h3 class="idp-section-title">优先发展能力项</h3>
            <el-table :data="detail.planItems" size="small" v-if="detail.planItems?.length">
              <el-table-column prop="itemName" label="能力项" min-width="180" />
              <el-table-column prop="currentLevelName" label="当前等级" width="110" />
              <el-table-column prop="targetLevelName" label="目标等级" width="110" />
            </el-table>
            <p v-else class="idp-empty">尚未填写</p>
          </div>
        </el-tab-pane>

        <el-tab-pane label="发展计划" name="plan">
          <template v-if="detail.details?.length">
            <div v-for="(group, itemName) in groupedDetails" :key="itemName" class="idp-plan-group">
              <h3 class="idp-section-title">{{ itemName }}</h3>
              <div v-for="cat in ['A', 'B', 'C']" :key="cat">
                <template v-if="group[cat]?.length">
                  <div class="idp-plan-cat">{{ CAT_NAMES[cat] }}</div>
                  <el-table :data="group[cat]" size="small">
                    <el-table-column prop="content" label="具体内容" min-width="240" show-overflow-tooltip />
                    <el-table-column prop="measure" label="衡量标准" min-width="180" show-overflow-tooltip />
                    <el-table-column prop="dueDate" label="完成时间" width="110" />
                    <el-table-column label="责任人" min-width="140">
                      <template #default="{ row }">
                        {{ row.owners?.map((o: IdpOwnerRef) => o.name).join('、') || '—' }}
                      </template>
                    </el-table-column>
                    <el-table-column label="状态" width="90">
                      <template #default="{ row }">
                        <span :class="detailStatusCls(row.status)">{{ detailStatusName(row.status) }}</span>
                      </template>
                    </el-table-column>
                  </el-table>
                </template>
              </div>
            </div>
          </template>
          <el-empty v-else description="合并生效后这里展示最终计划明细" />
        </el-tab-pane>

        <el-tab-pane label="复盘记录" name="reviews">
          <template v-if="reviews">
            <div v-for="p in reviews.periods" :key="p.periodId" class="idp-review-block">
              <div class="idp-review-head">
                <b>区间{{ p.periodNo }}</b>
                <span class="idp-review-dates">{{ p.periodStart }} ~ {{ p.periodEnd }}</span>
                <span :class="periodStatusCls(p.status)">{{ periodStatusName(p.status) }}</span>
                <span class="idp-review-stat">任务 {{ p.taskDone }}/{{ p.taskTotal }} 完成</span>
              </div>
              <div v-if="p.selfReview" class="idp-review-card">
                <div class="idp-review-card-head">
                  本人复盘 · {{ p.selfReview.reviewerName }}
                  <time>{{ fmt(p.selfReview.submitTime) }}</time>
                </div>
                <p v-if="p.selfReview.content" class="idp-review-content">{{ p.selfReview.content }}</p>
                <ul class="idp-review-items">
                  <li v-for="it in p.selfReview.items" :key="it.taskId">
                    <b>{{ it.result === 1 ? '✓' : '○' }}</b>
                    {{ it.comment || (it.result === 1 ? '完成' : '进行中') }}
                  </li>
                </ul>
              </div>
              <div v-for="r in p.responsibleReviews" :key="r.reviewId" class="idp-review-card is-resp">
                <div class="idp-review-card-head">
                  责任人评价 · {{ r.reviewerName }}
                  <time>{{ fmt(r.submitTime) }}</time>
                </div>
                <ul class="idp-review-items">
                  <li v-for="it in r.items" :key="it.taskId">{{ it.comment }}</li>
                </ul>
              </div>
              <p v-if="!p.selfReview && !p.responsibleReviews?.length" class="idp-empty">
                本区间暂无复盘记录
              </p>
            </div>
          </template>
          <p v-else class="idp-empty">暂无复盘记录（执行中开始出现）</p>
        </el-tab-pane>

        <el-tab-pane label="时间线" name="logs">
          <IdpTimeline :logs="detail.logs" />
        </el-tab-pane>
      </el-tabs>

      <!-- HR 操作条（已结束/作废后只读） -->
      <div v-if="isHr" class="idp-detail-actions">
        <el-button v-if="detail.status === 3" type="warning" plain @click="finishVisible = true">
          手动提前结束
        </el-button>
        <el-button v-if="detail.status <= 3" type="danger" plain @click="voidVisible = true">
          撤回
        </el-button>
        <el-button v-if="detail.status === 5" type="primary" plain @click="goRelaunch">
          重新发起
        </el-button>
        <el-button v-if="detail.status === 5" type="danger" plain @click="confirmDelete">
          删除
        </el-button>
      </div>
    </div>

    <!-- D3 手动结束/作废弹窗 -->
    <el-dialog v-model="finishVisible" title="手动提前结束" width="440px">
      <p class="idp-dialog-note">总进度停在实际值，未完成批次任务保持原样；原因必填留痕。</p>
      <el-input v-model="reason" type="textarea" :rows="3" placeholder="结束原因（必填）" />
      <template #footer>
        <el-button @click="finishVisible = false">取消</el-button>
        <el-button type="warning" :loading="acting" @click="doFinish">确认结束</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="voidVisible" title="撤回计划" width="440px">
      <el-alert type="warning" :closable="false" class="idp-void-alert">
        <template #title>撤回后计划作废，不可恢复</template>
        双方已填内容保留在系统里但计划不再流转；撤回原因将以通知发送给培养对象与直接上级。
      </el-alert>
      <el-input v-model="reason" type="textarea" :rows="3"
                placeholder="撤回原因（必填，将通知本人与上级）" />
      <template #footer>
        <el-button @click="voidVisible = false">取消</el-button>
        <el-button type="danger" :loading="acting" @click="doVoid">确认撤回</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * P2 计划详情（F7）：头部（灯带+基本信息）+ 四 Tab（目标/计划/复盘/时间线）+ HR 操作。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpTimeline from '@/components/idp/IdpTimeline.vue'
import { deleteIdpPlan, finishIdpPlan, getIdpPlan, getIdpReviews, voidIdpPlan } from '@/api/idp'
import type { IdpDetailRow, IdpOwnerRef, IdpPlanDetail, IdpReviewsView } from '@/types/idp'
import { useUserStore } from '@/stores/user'

const CAT_NAMES: Record<string, string> = {
  A: '在岗历练',
  B: '他人辅导',
  C: '课堂学习',
}

const TASK_STATUS: Record<number, { name: string; cls: string }> = {
  0: { name: '进行中', cls: 'is-blue' },
  1: { name: '已完成', cls: 'is-green' },
  2: { name: '已逾期', cls: 'is-orange' },
  3: { name: '逾期完成', cls: 'is-ink' },
}

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const isHr = computed(() => userStore.isAdmin)

const planId = computed(() => Number(route.params.id))
const loading = ref(false)
const detail = ref<IdpPlanDetail | null>(null)
const reviews = ref<IdpReviewsView | null>(null)
const tab = ref('goals')

const finishVisible = ref(false)
const voidVisible = ref(false)
const reason = ref('')
const acting = ref(false)

const load = async () => {
  loading.value = true
  try {
    detail.value = await getIdpPlan(planId.value)
    if (detail.value.status >= 3) {
      try {
        reviews.value = await getIdpReviews(planId.value)
      } catch {
        reviews.value = null
      }
    }
  } finally {
    loading.value = false
  }
}

watch(planId, () => {
  if (planId.value) load()
})
load()

/** 明细按能力项 × A/B/C 分组 */
const groupedDetails = computed(() => {
  const out: Record<string, Record<string, IdpDetailRow[]>> = {}
  for (const d of detail.value?.details ?? []) {
    const key = d.itemName || '未命名'
    const cat = String(d.category)
    ;(out[key] ??= { A: [], B: [], C: [] })[cat].push(d)
  }
  return out
})

const detailStatusName = (s?: number) => TASK_STATUS[s ?? 0]?.name ?? '—'
const detailStatusCls = (s?: number) => TASK_STATUS[s ?? 0]?.cls ?? 'is-blue'

const periodStatusName = (s: number) =>
  ({ 0: '未开始', 1: '进行中', 2: '已提交', 3: '已逾期' })[s] ?? '—'
const periodStatusCls = (s: number) =>
  ({ 0: 'st-off', 1: 'st-blue', 2: 'st-green', 3: 'st-orange' })[s] ?? ''

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')

const doFinish = async () => {
  if (!reason.value.trim()) {
    ElMessage.warning('请填写结束原因')
    return
  }
  acting.value = true
  try {
    await finishIdpPlan(planId.value, reason.value.trim())
    finishVisible.value = false
    ElMessage.success('计划已结束')
    load()
  } finally {
    acting.value = false
  }
}

const doVoid = async () => {
  if (!reason.value.trim()) {
    ElMessage.warning('请填写撤回原因')
    return
  }
  acting.value = true
  try {
    await voidIdpPlan(planId.value, reason.value.trim())
    voidVisible.value = false
    ElMessage.success('计划已撤回，通知已发送给本人与上级')
    load()
  } finally {
    acting.value = false
  }
}

/** 已作废 → 跳列表页点同款「重新发起」入口（预填由列表页接口 11 取） */
const goRelaunch = () => {
  router.push({ path: '/idp/plans', query: { relaunch: String(planId.value) } })
}

/** 已作废 → 彻底删除（真删，不可恢复）；删掉后跳回列表 */
const confirmDelete = () => {
  ElMessageBox.confirm(
    `确定删除已作废的计划「${detail.value?.planName ?? ''}」吗？双方已填的全部内容（含复盘、评价、填写记录）将一并删除，删除后不可恢复。`,
    '删除计划',
    { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
  )
    .then(async () => {
      await deleteIdpPlan(planId.value)
      ElMessage.success('计划已删除')
      router.replace('/idp/plans')
    })
    .catch(() => { /* 用户取消 */ })
}
</script>

<style scoped>
.idp-detail-head {
  margin-bottom: 8px;
}
.idp-detail-title-row {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-top: 10px;
}
.idp-detail-title {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
  color: var(--color-text, #1d2129);
}
.idp-detail-facts {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 18px;
  margin: 10px 0 4px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-detail-end-reason {
  color: var(--color-text-muted, #86909c);
}
.idp-section-title {
  font-size: 15px;
  font-weight: 500;
  margin: 14px 0 8px;
}
.idp-goal-list {
  margin: 0 0 6px;
  padding-left: 22px;
  color: var(--color-text, #1d2129);
  font-size: 14px;
  line-height: 1.9;
}
.idp-plan-group {
  margin-bottom: 12px;
}
.idp-plan-cat {
  font-size: 13px;
  font-weight: 500;
  color: var(--color-text-secondary, #4e5969);
  margin: 10px 0 6px;
}
.idp-review-block {
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 12px 16px;
  margin-bottom: 12px;
}
.idp-review-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.idp-review-dates {
  color: var(--color-text-secondary, #4e5969);
  font-size: 13px;
}
.idp-review-stat {
  margin-left: auto;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-review-card {
  margin-top: 10px;
  padding: 10px 12px;
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
}
.idp-review-card.is-resp {
  background: var(--color-primary-light, #eff4ff);
}
.idp-review-card-head {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-review-card-head time {
  font-weight: 400;
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
}
.idp-review-content {
  margin: 6px 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: pre-wrap;
}
.idp-review-items {
  margin: 6px 0 0;
  padding-left: 18px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-review-items li {
  margin-bottom: 2px;
}
.idp-empty {
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
  padding: 6px 0;
}
.st-off {
  color: var(--color-text-muted, #86909c);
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
.idp-detail-actions {
  margin-top: 20px;
  display: flex;
  gap: 10px;
}
.idp-dialog-note {
  margin: 0 0 10px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-void-alert {
  margin-bottom: 12px;
}
</style>
