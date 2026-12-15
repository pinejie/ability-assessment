<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-review" v-if="fill">
      <div class="idp-review-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-review-title">区间复盘</h1>
        <p class="idp-review-sub">
          区间{{ fill.periodNo }} · {{ fill.periodStart }} ~ {{ fill.periodEnd }}
          <template v-if="fill.reviewDeadline">（截止 {{ fill.reviewDeadline }}）</template>
        </p>
      </div>

      <!-- 已提交：只读回执 -->
      <el-result
        v-if="fill.submitted"
        icon="success"
        title="本区间复盘已提交"
        sub-title="提交后本区间不能改，下一区间复盘可修正。"
      >
        <template #extra>
          <el-button @click="router.replace(`/idp/plans/${planId}?bare=1`)">返回详情</el-button>
        </template>
      </el-result>

      <!-- 填写态：逐批次任务选状态 + 说明 -->
      <template v-else>
        <p class="idp-review-tip">状态只填「完成 / 进行中」两态；逾期与否由系统按计划完成日期自动判定。</p>
        <div v-for="t in fill.tasks" :key="t.taskId" class="idp-review-task">
          <div class="idp-review-task-head">
            <span class="idp-review-cat">{{ CAT_NAMES[t.category] }}</span>
            <b>{{ t.itemName }}</b>
            <el-select v-model="rows[t.taskId].result" style="width: 120px" size="small">
              <el-option label="完成" :value="1" />
              <el-option label="进行中" :value="0" />
            </el-select>
            <span class="idp-review-due">计划完成：{{ t.planDueDate || '—' }}</span>
          </div>
          <div class="idp-review-task-content">{{ t.content }}</div>
          <el-input v-model="rows[t.taskId].comment" type="textarea" :rows="2" maxlength="500"
                    placeholder="说明（可选，如延期原因、进展摘要）" />
        </div>

        <div class="idp-review-content-field">
          <span class="idp-review-content-label">整体总结（可选）</span>
          <el-input v-model="content" type="textarea" :rows="3" maxlength="500" />
        </div>

        <div class="idp-review-actions">
          <el-button type="primary" :loading="submitting" @click="submit">提交复盘</el-button>
          <span class="idp-review-note">
            提交后总进度 +1/N，未完成任务自动结转到下一区间。
          </span>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 本人区间复盘填写页（F6，接口 12 前置 + 12）。
 * 落点 = S1/S2 推送链接 /idp/reviews/{planId}。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import { getIdpReviewFill, submitIdpReview } from '@/api/idp'
import type { IdpReviewFillView } from '@/types/idp'

const CAT_NAMES: Record<number, string> = { 1: '在岗历练', 2: '他人辅导', 3: '课堂学习' }

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.planId))

const loading = ref(false)
const fill = ref<IdpReviewFillView | null>(null)
const rows = reactive<Record<number, { result: 0 | 1; comment?: string }>>({})
const content = ref('')
const submitting = ref(false)

const load = async () => {
  loading.value = true
  try {
    const v = await getIdpReviewFill(planId.value)
    fill.value = v
    for (const t of v.tasks) {
      rows[t.taskId] = { result: 0, comment: undefined }
    }
  } finally {
    loading.value = false
  }
}

onMounted(load)

const submit = async () => {
  if (!fill.value) return
  submitting.value = true
  try {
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
    router.replace(`/idp/plans/${planId.value}?bare=1`)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.idp-review {
  max-width: 760px;
  margin: 0 auto;
  padding: 20px 24px 40px;
  box-sizing: border-box;
}
.idp-review-head {
  margin-bottom: 12px;
}
.idp-review-title {
  font-size: 20px;
  font-weight: 600;
  margin: 8px 0 4px;
}
.idp-review-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0;
}
.idp-review-tip {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
  padding: 8px 12px;
}
.idp-review-task {
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 12px;
  margin-bottom: 10px;
}
.idp-review-task-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}
.idp-review-cat {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  background: var(--color-bg, #f5f7fa);
  border-radius: 4px;
  padding: 1px 6px;
}
.idp-review-due {
  margin-left: auto;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-review-task-content {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: pre-wrap;
  margin-bottom: 8px;
}
.idp-review-content-field {
  margin-top: 12px;
}
.idp-review-content-label {
  display: block;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin-bottom: 6px;
}
.idp-review-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}
.idp-review-note {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
</style>
