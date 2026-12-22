<template>
  <div class="idp-todo-page">
    <div v-if="loadError" class="idp-todo-error">
      <el-result icon="error" title="加载失败" sub-title="待办事项没能取回来">
        <template #extra>
          <el-button type="primary" @click="load">重新加载</el-button>
        </template>
      </el-result>
    </div>
    <IdpTodoList v-else :todos="todos" :loading="loading" @changed="load" />
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 独立菜单「待办」页（2026-12-19）：内容 = 原「我的发展」页待办 tab。
 * 数据同源 GET /idp/plans/my（todos 部分），按登录人取数、跨维度汇总。
 */
import { onMounted, ref } from 'vue'
import { getIdpMyWorkspace } from '@/api/idp'
import type { IdpTodoRow } from '@/types/idp'
import IdpTodoList from '@/components/idp/IdpTodoList.vue'

const loading = ref(true)
const loadError = ref(false)
const todos = ref<IdpTodoRow[]>([])

const load = async () => {
  loading.value = true
  loadError.value = false
  try {
    const view = await getIdpMyWorkspace()
    todos.value = view.todos
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
/* 内容铺满内容区（不留居中限宽）：外层 IdpLayout 已有统一页边距 */
.idp-todo-page {
  width: 100%;
}
.idp-todo-error {
  margin-top: 24px;
}
</style>