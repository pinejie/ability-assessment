<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <button class="m-back" aria-label="返回" @click="router.back()">‹</button>
      <div class="m-idp-head-main">
        <h1>区间复盘</h1>
        <p v-if="fill" class="m-idp-sub">
          区间{{ fill.periodNo }} · {{ fill.periodStart }} ~ {{ fill.periodEnd }}
        </p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else-if="fill">
      <!-- 已提交：全卡只读 + 顶部绿条（04 §3.4 M3） -->
      <div v-if="fill.submitted" class="m-idp-done-banner">
        区间{{ fill.periodNo }}复盘已提交；未完成的任务保留在当前任务集，下个区间复盘继续跟进。
      </div>
      <template v-else>
        <p class="m-idp-tip">提交后本区间不能改；状态只填完成/进行中。</p>
        <div v-for="t in fill.tasks" :key="t.taskId" class="m-idp-card">
          <div class="m-idp-task-head">
            <b>{{ t.itemName }}</b>
            <select v-model="rows[t.taskId].result" class="m-idp-native-select"
                    :aria-label="`${t.itemName} 完成状态`">
              <option :value="0">进行中</option>
              <option :value="1">完成</option>
            </select>
          </div>
          <p class="m-idp-task-cat">{{ catName(t.category) }} · 计划完成 {{ t.planDueDate || '—' }}</p>
          <p class="m-idp-task-content">{{ t.content }}</p>
          <textarea
            v-model="rows[t.taskId].comment"
            class="m-idp-native-textarea"
            rows="2"
            maxlength="500"
            placeholder="说明（可选，如延期原因、进展摘要）"
          />
        </div>

        <div class="m-idp-card">
          <p class="m-idp-field-label">整体总结（可选）</p>
          <textarea v-model="content" class="m-idp-native-textarea" rows="3" maxlength="500"
                    placeholder="本区间整体进展与感受" />
        </div>

        <button class="m-idp-action is-primary" :disabled="submitting" @click="submit">
          {{ submitting ? '提交中…' : '提交复盘' }}
        </button>
      </template>
    </template>

    <div v-else class="m-idp-empty">当前没有待复盘的区间。</div>
  </div>
</template>

<script setup lang="ts">
/**
 * M3 区间复盘（移动，本人最高频页面）：逐批次任务 2 态下拉 + 说明。
 * 原生 select/textarea（04 §五：手机系统自带选择器好用）；落点 = S1/S2 推送 mobile_url。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getIdpReviewFill, getIdpReviews, submitIdpReview } from '@/api/idp'
import type { IdpReviewFillView } from '@/types/idp'

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.id))
const periodId = computed(() => (route.query.periodId ? Number(route.query.periodId) : undefined))
/** 我的发展链路进来的脱敏口径（2026-12-15）：回详情时原样带回；菜单/推送进来则无 */
const maskSelf = computed(() => route.query.maskSelf === '1')

const loading = ref(true)
const fill = ref<IdpReviewFillView | null>(null)
const rows = reactive<Record<number, { result: 0 | 1; comment?: string }>>({})
const content = ref('')
const submitting = ref(false)

const catName = (c: number) => ({ 1: '在岗历练', 2: '他人辅导', 3: '课堂学习' })[c] ?? ''

const load = async () => {
  loading.value = true
  try {
    const v = await getIdpReviewFill(planId.value, periodId.value)
    fill.value = v
    for (const t of v.tasks) rows[t.taskId] = { result: 0, comment: undefined }
  } catch {
    fill.value = null
  } finally {
    loading.value = false
  }
}

onMounted(load)

/** 末区间提交前：有逾期未复盘的区间 → 弹窗提示（允许无视继续提交） */
const confirmOverdueDebt = async (): Promise<boolean> => {
  if (!fill.value) return false
  try {
    const reviews = await getIdpReviews(planId.value)
    const isLast = reviews.periods.every(p => p.periodNo <= fill.value!.periodNo)
    if (!isLast) return true
    const debt = reviews.periods.filter(
      p => p.status === 0 && p.periodId !== fill.value!.periodId && p.overdue === 1,
    )
    if (!debt.length) return true
    const names = debt.map(p => `区间${p.periodNo}`).join('、')
    await ElMessageBox.confirm(
      `${names} 已过复盘截止日但还没提交复盘，先补上再提交本区间更好；也可以无视直接提交本区间（逾期状态各自落账）。`,
      '还有逾期的复盘未提交',
      { confirmButtonText: '直接提交本区间', cancelButtonText: '先不提交', type: 'warning' },
    )
    return true
  } catch {
    return false // 弹窗被取消 → 不提交
  }
}

const submit = async () => {
  if (!fill.value) return
  submitting.value = true
  try {
    if (!(await confirmOverdueDebt())) return
    await submitIdpReview(planId.value, {
      periodId: fill.value.periodId,
      content: content.value || undefined,
      items: fill.value.tasks.map(t => ({
        taskId: t.taskId,
        result: rows[t.taskId].result,
        comment: rows[t.taskId].comment || undefined,
      })),
    })
    ElMessage.success('复盘已提交')
    router.replace(`/m/idp/plan/${planId.value}${maskSelf.value ? '?maskSelf=1' : ''}`)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.m-idp {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 12px 14px 32px;
  box-sizing: border-box;
}
.m-idp-header {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 14px;
}
.m-back {
  width: 36px;
  height: 36px;
  border: none;
  border-radius: 50%;
  background: var(--color-card, #fff);
  font-size: 20px;
  line-height: 1;
  color: var(--color-text, #1d2129);
  cursor: pointer;
  flex-shrink: 0;
  margin-top: 2px;
}
.m-idp-head-main {
  flex: 1;
}
.m-idp-header h1 {
  font-size: 18px;
  font-weight: 600;
  margin: 0;
}
.m-idp-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-loading {
  text-align: center;
  padding: 40px 0;
  color: var(--color-text-muted, #86909c);
}
.m-idp-done-banner {
  background: var(--color-success-light, #e8ffea);
  color: #008c1e;
  border-radius: 10px;
  padding: 14px;
  font-size: 14px;
  margin-bottom: 12px;
}
.m-idp-tip {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  margin: 0 0 10px;
}
.m-idp-card {
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
.m-idp-task-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.m-idp-task-head b {
  font-size: 15px;
}
.m-idp-native-select {
  min-height: 40px;
  padding: 6px 10px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  font-size: 14px;
  color: var(--color-text, #1d2129);
  appearance: auto;
}
.m-idp-task-cat {
  margin: 6px 0 2px;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-task-content {
  margin: 4px 0 10px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: pre-wrap;
  word-break: break-word;
}
.m-idp-native-textarea {
  width: 100%;
  box-sizing: border-box;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 10px;
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  resize: vertical;
}
.m-idp-field-label {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0 0 6px;
}
.m-idp-action {
  display: block;
  width: 100%;
  min-height: 48px;
  margin: 14px 0;
  border: none;
  border-radius: 10px;
  font-size: 15px;
  cursor: pointer;
}
.m-idp-action.is-primary {
  background: var(--color-primary, #2563eb);
  color: #fff;
}
.m-idp-action:disabled {
  opacity: 0.6;
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
</style>
