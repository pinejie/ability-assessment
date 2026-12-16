<template>
  <div class="idp-initiate-page">
    <div class="idp-toolbar">
      <h1 class="idp-title">{{ prefill ? '重新发起人才发展计划' : '发起人才发展计划' }}</h1>
      <el-button @click="goBack">取消</el-button>
    </div>
    <div class="idp-initiate-card">
      <IdpInitiateForm ref="formRef" :prefill="prefill" @created="onCreated" />
      <div class="idp-initiate-footer">
        <el-button @click="goBack">取消</el-button>
        <el-button type="primary" :loading="formRef?.submitting()" @click="formRef?.submit()">
          {{ prefill ? '重新发起' : '发起' }}
        </el-button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 发起计划页（2026-12-18 由弹窗改跳转）：/idp/initiate。
 * 重新发起：列表/详情带 ?relaunch=计划id 进来 → 取接口 11 预填 → 提交后回列表页。
 * 普通发起：人才发展列表页「发起计划」跳进来 → 提交后 toast + 回列表首页。
 */
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getRelaunchDraft } from '@/api/idp'
import type { IdpRelaunchDraft } from '@/types/idp'
import IdpInitiateForm from '@/components/idp/IdpInitiateForm.vue'

const router = useRouter()
const route = useRoute()

const formRef = ref<InstanceType<typeof IdpInitiateForm> | null>(null)
const prefill = ref<IdpRelaunchDraft | null>(null)

const prefillPlanId = computed(() => Number(route.query.relaunch) || null)

const goBack = () => {
  // 发起入口只可能来自人才发展列表（返回那里），没有浏览历史时兜底 replace
  if (window.history.state?.back) router.back()
  else router.replace('/idp/plans')
}

const onCreated = () => {
  // 提交完成后跳转到人才发展菜单首页（用户定稿口径）
  ElMessage.success('计划已发起')
  router.replace('/idp/plans')
}

// ?relaunch= 进来：先取预填再进页面（取失败也放行，页面按空表单起）
if (prefillPlanId.value) {
  router.replace({ path: route.path })
  getRelaunchDraft(prefillPlanId.value)
    .then(d => { prefill.value = d })
    .catch(() => { prefill.value = null })
}
</script>

<style scoped>
.idp-initiate-page {
  max-width: 1280px;
}
.idp-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
  gap: 12px;
}
.idp-title {
  font-size: 20px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
  margin: 0;
}
.idp-initiate-card {
  background: var(--color-card, #fff);
  border-radius: 8px;
  padding: 24px 28px;
  max-width: 760px;
}
.idp-initiate-footer {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid var(--color-border, #e5e6eb);
}
.idp-initiate-footer .el-button {
  min-width: 96px;
}
</style>
