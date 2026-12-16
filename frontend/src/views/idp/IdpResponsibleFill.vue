<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-evalfill">
      <div class="idp-evalfill-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-evalfill-title">评价任务进展</h1>
        <p v-if="head" class="idp-evalfill-sub">
          {{ head.planName }} · 培养对象 {{ head.resourceName }}
          · {{ head.modeLabel }}（{{ head.periodStart }} ~ {{ head.periodEnd }}）
        </p>
      </div>

      <template v-if="tasks.length">
        <p class="idp-evalfill-tip">
          逐条给出文字评价（可只评部分）；整条不评=不提交。提交后不可修改。
        </p>

        <div v-for="t in tasks" :key="t.taskId" class="idp-evalfill-task">
          <div class="idp-evalfill-task-head">
            <span class="idp-evalfill-cat">{{ catName(t.category) }}</span>
            <b>{{ t.itemName }}</b>
            <span v-if="t.evaluated" class="idp-evalfill-done">已评</span>
            <span class="idp-evalfill-due">
              计划完成 {{ t.planDueDate || '—' }} · {{ statusName(t.status) }}
            </span>
          </div>
          <div class="idp-evalfill-content">{{ t.content }}</div>
          <!-- 已评只读：展示本人当时的评语，不可再改 -->
          <div v-if="t.evaluated" class="idp-evalfill-readonly">
            {{ t.myComment || '（无文字评语）' }}
          </div>
          <el-input
            v-else v-model="comments[t.taskId]" type="textarea" :rows="3" maxlength="500"
            placeholder="评价反馈（可选，如「里程碑按期达成 / 建议补充数据核查环节」）"
          />
        </div>

        <div class="idp-evalfill-actions">
          <el-button
            v-if="pendingCount" type="primary" size="large" :loading="submitting"
            @click="submit"
          >提交评价（{{ pendingCount }} 条待评）</el-button>
          <span v-else class="idp-evalfill-all">本批次任务已全部评价。</span>
        </div>
      </template>

      <el-empty v-else-if="!loading" description="该评价批次没有您的任务，或批次已不存在。" />
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 责任人评价批次填写页（PC 版，对齐移动 M5）：
 *   /idp/responsible/:planId/:triggerId —— 一批一页，任务逐条平铺直接填，一次整批提交。
 * 落点 = 我的发展待办（type 5 带 triggerId）/ 评价批次推送 /「待我评价」列表页「去评价」。
 * 已评任务只读展示本人评语（提交后不可改，2026-12-17 定稿）。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import { listIdpResponsibleTasks, submitIdpResponsibleReview } from '@/api/idp'
import type { IdpResponsibleTaskRow } from '@/types/idp'

const STATUS: Record<number, string> = {
  0: '进行中', 1: '已完成', 2: '已逾期', 3: '逾期完成',
}
const CATS: Record<number, string> = { 1: '在岗历练', 2: '他人辅导', 3: '课堂学习' }

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.planId))
const triggerId = computed(() => Number(route.params.triggerId))

const loading = ref(true)
const tasks = ref<IdpResponsibleTaskRow[]>([])
const comments = reactive<Record<number, string>>({})
const submitting = ref(false)

const head = computed(() => {
  const t = tasks.value[0]
  if (!t) return null
  return {
    planName: t.planName,
    resourceName: t.resourceName,
    modeLabel: t.evalMode === 2 ? '计划已结束' : `区间${t.periodNo}`,
    periodStart: t.periodStart,
    periodEnd: t.periodEnd,
  }
})

const pendingCount = computed(() => tasks.value.filter(t => !t.evaluated).length)

const catName = (c: number) => CATS[c] ?? '—'
const statusName = (s: number) => STATUS[s] ?? '—'

const load = async () => {
  loading.value = true
  try {
    const all = await listIdpResponsibleTasks()
    tasks.value = all.filter(t => t.planId === planId.value && t.triggerId === triggerId.value)
    for (const t of tasks.value) if (!t.evaluated) comments[t.taskId] = ''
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
    await submitIdpResponsibleReview({
      planId: planId.value, triggerId: triggerId.value, items,
    })
    ElMessage.success('评价已提交')
    // 评完回「待我评价」列表：剩下的批次（如还有）在那边继续
    await router.replace('/idp/responsible')
    window.scrollTo(0, 0)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.idp-evalfill {
  max-width: 860px;
  margin: 0 auto;
  padding: 20px 24px 40px;
  box-sizing: border-box;
}
.idp-evalfill-head {
  margin-bottom: 14px;
}
.idp-evalfill-title {
  font-size: 20px;
  font-weight: 600;
  margin: 8px 0 4px;
}
.idp-evalfill-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0;
}
.idp-evalfill-tip {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
  padding: 8px 12px;
  margin: 0 0 10px;
}
.idp-evalfill-task {
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 12px;
  margin-bottom: 10px;
}
.idp-evalfill-task-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}
.idp-evalfill-cat {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  background: var(--color-bg, #f5f7fa);
  border-radius: 4px;
  padding: 1px 6px;
}
.idp-evalfill-done {
  font-size: 12px;
  color: var(--color-success, #008c1e);
}
.idp-evalfill-due {
  margin-left: auto;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-evalfill-content {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: pre-wrap;
  margin-bottom: 8px;
}
.idp-evalfill-readonly {
  font-size: 13px;
  color: var(--color-text, #1d2129);
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
  padding: 8px 10px;
  white-space: pre-wrap;
}
.idp-evalfill-actions {
  margin-top: 16px;
}
.idp-evalfill-all {
  font-size: 13px;
  color: var(--color-success, #008c1e);
}
</style>
