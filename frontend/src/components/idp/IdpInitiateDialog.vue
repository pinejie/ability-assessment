<template>
  <el-dialog
    v-model="visible"
    :title="prefill ? '重新发起人才发展计划' : '发起人才发展计划'"
    width="640px"
    :close-on-click-modal="false"
  >
    <!-- 每次打开重挂载：表单回到默认态，预填（若有）随挂载即时回填 -->
    <IdpInitiateForm
      :key="openCount"
      ref="formRef"
      :prefill="prefill"
      :preset-resource="presetResource"
      @created="onCreated"
    />
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="formRef?.submitting()" @click="formRef?.submit()">
        {{ prefill ? '重新发起' : '发起' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * D1 发起弹窗（PC，2026-12-18 恢复）：用户定稿「弹窗只取消于移动端」——
 * PC 端 640px 弹窗本身没有窄屏问题，维持弹窗交互（从列表页原地发起，不跳页）。
 * 移动端仍走独立页 /m/idp/initiate。表体 = IdpInitiateForm（PC/移动共用），
 * 本组件只负责弹窗壳（标题/footer 按钮/开合）。
 */
import { computed, ref, watch } from 'vue'
import IdpInitiateForm from '@/components/idp/IdpInitiateForm.vue'
import type { IdpRelaunchDraft } from '@/types/idp'

const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ created: [planId: number] }>()

/** 重新发起预填：父页面从接口 11 取已作废计划的 RelaunchDraft 传进来 */
const props = defineProps<{
  prefill?: IdpRelaunchDraft | null
  /** 指定培养对象（计划发起页行内发起用） */
  presetResource?: { resourceId: number; name?: string } | null
}>()
const prefill = computed(() => props.prefill ?? null)
const presetResource = computed(() => props.presetResource ?? null)

const formRef = ref<InstanceType<typeof IdpInitiateForm> | null>(null)
/** 打开计数：作为表单 key，每次打开强制重挂载（关闭时 el-dialog 不销毁内容） */
const openCount = ref(0)
watch(visible, v => {
  if (v) openCount.value++
})

const onCreated = (planId: number) => {
  visible.value = false
  emit('created', planId)
}
</script>
