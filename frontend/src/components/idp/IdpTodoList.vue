<template>
  <div class="idp-todo">
    <p class="tab-desc">
      需要您办理的事项——消息中心发过提醒的都在这里：填第一部分、填行动计划、合并终稿、区间复盘、任务复盘确认。办完对应待办即消失。
    </p>

    <div v-if="todos.length" class="todo-list">
      <button
        v-for="t in todos"
        :key="t.type + '-' + t.planId + '-' + (t.periodNo ?? '')"
        class="todo-row"
        @click="goTodo(t)"
      >
        <span class="todo-badge" :class="badgeCls(t.type)">{{ t.typeName }}</span>
        <span class="todo-main">
          <span class="todo-t1">「{{ t.planName }}」{{ t.summary }}</span>
          <span v-if="t.resourceName" class="todo-t2">相关人：{{ t.resourceName }}</span>
        </span>
        <span v-if="t.dueDate" class="todo-due" :class="{ 'is-overdue': isOverdue(t) }">
          {{ isOverdue(t) ? '已过截止' : `截止 ${t.dueDate}` }}
        </span>
        <el-button v-if="t.type === 5" class="todo-ignore" link size="small"
                   @click.stop="ignoreEvalTodo(t)">忽略</el-button>
        <span class="todo-arrow">›</span>
      </button>
    </div>

    <el-empty v-else-if="!loading" description="没有需要您处理的事项">
      <p class="empty-hint">消息中心发过提醒的事都办完了。新的提醒出现时，待办会重新列出。</p>
    </el-empty>
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 待办列表（2026-12-19 从「我的发展」页待办 tab 抽出，独立菜单页与页内 tab 共用）：
 * 待办 = 消息提醒的镜像，办完消失；点行跳到对应办理页；复盘确认类可「忽略」。
 */
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ignoreIdpEvalTodo } from '@/api/idp'
import type { IdpTodoRow, IdpTodoType } from '@/types/idp'

defineProps<{ todos: IdpTodoRow[]; loading: boolean }>()
const emit = defineEmits<{ (e: 'changed'): void }>()

const router = useRouter()

const badgeCls = (type: IdpTodoType) =>
  ({ 1: 'is-part1', 2: 'is-fill', 3: 'is-merge', 4: 'is-review', 5: 'is-eval' })[type] ?? 'is-fill'

const isOverdue = (t: IdpTodoRow) => !!t.dueDate && t.dueDate < new Date().toISOString().slice(0, 10)

const goTodo = (t: IdpTodoRow) => {
  // 流程页（填写/合并/复盘）路由级裸页，无需布局参数；复盘带 maskSelf=1
  // 串到详情返回链路（与手机端显式 maskSelf 口径一致）
  switch (t.type) {
    case 1: router.push(`/idp/plans/${t.planId}/part1`); break
    case 2: router.push(`/idp/plans/${t.planId}/fill`); break
    case 3: router.push(`/idp/plans/${t.planId}/merge`); break
    case 4: router.push(`/idp/reviews/${t.planId}?maskSelf=1`); break
    case 5: router.push(t.triggerId
      ? `/idp/responsible/${t.planId}/${t.triggerId}`
      : '/idp/responsible'); break
  }
}

/** 忽略评价待办（sql/84）：该批次不再出现在待办；新触发照常出新待办 */
const ignoreEvalTodo = async (t: IdpTodoRow) => {
  try {
    await ElMessageBox.confirm('忽略后该条复盘确认待办不再显示，仍可在「待复盘确认」页主动确认。新触发的复盘确认会重新出现待办。', '忽略复盘确认待办', {
      confirmButtonText: '忽略',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    if (!t.triggerId) return
    await ignoreIdpEvalTodo(t.planId, t.triggerId)
    ElMessage.success('已忽略')
    emit('changed')
  } catch {
    /* 提示由 request 层统一弹 */
  }
}
</script>

<style scoped>
.tab-desc {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  margin: 0 0 14px;
}
.todo-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.todo-row {
  display: flex;
  align-items: center;
  gap: 14px;
  width: 100%;
  text-align: left;
  background: var(--color-card, #fff);
  border: 1px solid transparent;
  border-radius: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
  padding: 13px 18px;
  cursor: pointer;
  font-family: inherit;
  font-size: 14px;
  color: var(--color-text, #1d2129);
}
.todo-row:hover {
  border-color: var(--color-primary, #2563eb);
}
.todo-badge {
  flex-shrink: 0;
  font-size: 12px;
  padding: 2px 10px;
  border-radius: 4px;
  white-space: nowrap;
}
.is-part1 {
  color: #1d4ed8;
  background: #e8f1ff;
}
.is-fill {
  color: var(--color-primary, #2563eb);
  background: var(--color-primary-light, #eff4ff);
}
.is-merge {
  color: #d25f00;
  background: #fff7e8;
}
.is-review {
  color: #008c1e;
  background: #e8ffea;
}
.is-eval {
  color: #722ed1;
  background: #f5eeff;
}
.todo-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.todo-t1 {
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.todo-t2 {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.todo-due {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.todo-due.is-overdue {
  color: var(--color-danger, #f53f3f);
  background: #ffece8;
  padding: 2px 8px;
  border-radius: 4px;
}
.todo-ignore {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.todo-arrow {
  flex-shrink: 0;
  color: var(--color-text-muted, #86909c);
  font-size: 16px;
}
.empty-hint {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  line-height: 1.8;
}
</style>