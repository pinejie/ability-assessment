<template>
  <div class="m-idpinit">
    <header class="m-idpinit-header">
      <button class="m-back" aria-label="返回" @click="goBack">‹</button>
      <h1>{{ prefill ? '重新发起计划' : '发起计划' }}</h1>
    </header>

    <div class="m-idpinit-card">
      <IdpInitiateForm ref="formRef" :prefill="prefill" @created="onCreated" />
    </div>

    <div class="m-idpinit-footer">
      <button class="m-idpinit-cancel" @click="goBack">取消</button>
      <button class="m-idpinit-submit" :disabled="busy" @click="formRef?.submit()">
        {{ busy ? '提交中…' : prefill ? '重新发起' : '发起' }}
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 发起计划页（移动版，2026-12-18 由弹窗改跳转）：/m/idp/initiate。
 * 重新发起：带 ?relaunch=计划id 进来 → 取接口 11 预填；提交后回人才发展列表页。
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

const busy = computed(() => formRef?.value?.submitting() ?? false)

const goBack = () => {
  if (window.history.state?.back) router.back()
  else router.replace('/m/idp/plans')
}

const onCreated = () => {
  // 提交完成后跳转到人才发展列表页（与 PC 同口径）
  ElMessage.success('计划已发起')
  router.replace('/m/idp/plans')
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
.m-idpinit {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 12px 14px 32px;
  box-sizing: border-box;
}
.m-idpinit-header {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}
.m-idpinit-header h1 {
  font-size: 18px;
  font-weight: 600;
  margin: 0;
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
}
.m-idpinit-card {
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 16px 12px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
.m-idpinit-footer {
  position: sticky;
  bottom: 0;
  display: flex;
  gap: 10px;
  margin-top: 14px;
  padding: 10px 0;
}
.m-idpinit-cancel,
.m-idpinit-submit {
  flex: 1;
  height: 44px;
  border-radius: 10px;
  border: none;
  font-size: 15px;
  font-family: inherit;
  cursor: pointer;
}
.m-idpinit-cancel {
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  color: var(--color-text-secondary, #4e5969);
}
.m-idpinit-submit {
  background: var(--color-primary, #2563eb);
  color: #fff;
}
.m-idpinit-submit:disabled {
  opacity: 0.6;
}
</style>
