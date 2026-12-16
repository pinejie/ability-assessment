<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <button class="m-back" aria-label="返回" @click="router.back()">‹</button>
      <div class="m-idp-head-main">
        <h1>评价任务进展</h1>
        <p v-if="head" class="m-idp-sub">
          {{ head.resourceName }} · {{ head.modeLabel }}（{{ head.periodStart }} ~ {{ head.periodEnd }}）
        </p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else-if="head">
      <p class="m-idp-tip">逐条给出文字评价（可选「跳过本条」）；整条不评=不提交。</p>
      <div v-for="t in tasks" :key="t.taskId" class="m-idp-card">
        <div class="m-idp-task-head">
          <b>{{ t.itemName }}</b>
          <span v-if="t.evaluated" class="m-idp-evaluated">已评</span>
        </div>
        <p class="m-idp-task-cat">{{ catName(t.category) }} · 计划完成 {{ t.planDueDate || '—' }}</p>
        <p class="m-idp-task-content">{{ t.content }}</p>
        <!-- 已评只读：展示本人当时的评语，不可再改 -->
        <div v-if="t.evaluated" class="m-idp-readonly-comment">{{ t.myComment || '（无文字评语）' }}</div>
        <textarea
          v-else
          v-model="comments[t.taskId]"
          class="m-idp-native-textarea"
          rows="2"
          maxlength="500"
          placeholder="进展评价（如：里程碑按期达成 / 建议补充数据核查环节）"
        />
      </div>

      <button v-if="hasPending" class="m-idp-action is-primary" :disabled="submitting" @click="submit">
        {{ submitting ? '提交中…' : '提交评价' }}
      </button>
      <p v-else class="m-idp-tip">本区间任务已全部评价。</p>
    </template>

    <div v-else class="m-idp-empty">没有需要评价的任务。</div>
  </div>
</template>

<script setup lang="ts">
/**
 * M5 责任人评价填写（移动）：M4 归组后进此页逐条评。
 * 接口 14（POST /idp/responsible/reviews）按触发批次整条提交；留空=该条不评。
 * 已评任务只读展示本人当时的评语（提交后不可改，2026-12-17 定稿）。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listIdpResponsibleTasks, submitIdpResponsibleReview } from '@/api/idp'
import type { IdpResponsibleTaskRow } from '@/types/idp'

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.planId))
const triggerId = computed(() => Number(route.params.triggerId))

const loading = ref(true)
const tasks = ref<IdpResponsibleTaskRow[]>([])
const resourceName = ref('')
const comments = reactive<Record<number, string>>({})
const submitting = ref(false)

const head = computed(() => {
  const t = tasks.value[0]
  if (!t) return null
  return {
    resourceName: t.resourceName,
    modeLabel: t.evalMode === 2 ? '计划已结束' : `区间${t.periodNo}`,
    periodStart: t.periodStart,
    periodEnd: t.periodEnd,
  }
})

const hasPending = computed(() => tasks.value.some(t => !t.evaluated))

const catName = (c: number) => ({ 1: '在岗历练', 2: '他人辅导', 3: '课堂学习' })[c] ?? ''

const load = async () => {
  loading.value = true
  try {
    const all = await listIdpResponsibleTasks()
    tasks.value = all.filter(t => t.planId === planId.value && t.triggerId === triggerId.value)
    for (const t of tasks.value) if (!t.evaluated) comments[t.taskId] = ''
    if (tasks.value.length) resourceName.value = tasks.value[0].resourceName
  } catch {
    tasks.value = []
  } finally {
    loading.value = false
  }
}

onMounted(load)

const submit = async () => {
  const items = tasks.value
    .filter(t => (comments[t.taskId] || '').trim())
    .map(t => ({ taskId: t.taskId, comment: (comments[t.taskId] || '').trim() }))
  if (!items.length) {
    ElMessage.warning('请至少填写一条评价（整条不评=不提交）')
    return
  }
  submitting.value = true
  try {
    await submitIdpResponsibleReview({ planId: planId.value, triggerId: triggerId.value, items })
    ElMessage.success('评价已提交')
    router.replace('/m/idp/responsible')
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
.m-idp-evaluated {
  font-size: 12px;
  color: var(--color-success, #008c1e);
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
.m-idp-readonly-comment {
  border: 1px dashed var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 10px;
  font-size: 14px;
  color: var(--color-text-secondary, #4e5969);
  background: var(--color-bg, #f5f7fa);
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
