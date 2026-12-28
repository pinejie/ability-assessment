<template>
  <!-- 发起表单模式（旧链接 / 重新发起 / 指定人直达）：整页表单 -->
  <div v-if="mode === 'form'" class="m-idpinit">
    <header class="m-idpinit-header">
      <button class="m-back" aria-label="返回" @click="goBack">‹</button>
      <h1>{{ prefill ? '重新发起计划' : '发起计划' }}</h1>
    </header>

    <div class="m-idpinit-card">
      <IdpInitiateForm ref="formRef" :prefill="prefill" :preset-resource="presetResource" @created="onCreated" />
    </div>

    <div class="m-idpinit-footer">
      <button class="m-idpinit-cancel" @click="goBack">取消</button>
      <button class="m-idpinit-submit" :disabled="busy" @click="formRef?.submit()">
        {{ busy ? '提交中…' : prefill ? '重新发起' : '发起' }}
      </button>
    </div>
  </div>

  <!-- 列表模式（2027-01 对齐 PC /idp/plan-initiate）：新入职人员分页列表 → 行内发起 -->
  <div v-else class="m-idpinit">
    <header class="m-idpinit-header">
      <button class="m-back" aria-label="返回" @click="goBack">‹</button>
      <div class="m-idpinit-head-main">
        <h1>计划发起</h1>
        <p class="m-idpinit-sub">泛微新入职、待发起发展计划的人员</p>
      </div>
    </header>

    <!-- 页内二级切换（对齐 PC「人才发展 | 计划发起」两菜单） -->
    <div class="m-idpinit-seg" role="tablist">
      <button class="m-idpinit-seg-btn" role="tab" aria-selected="false" @click="router.replace('/m/idp/plans')">人才发展</button>
      <button class="m-idpinit-seg-btn is-on" role="tab" aria-selected="true">计划发起</button>
    </div>

    <div v-if="loadError" class="m-idpinit-empty">
      待发起人员没能取回来。<button class="m-idpinit-retry" @click="loadCands">重新加载</button>
    </div>

    <template v-else>
      <div v-if="candLoading" class="m-idpinit-empty">加载中…</div>
      <template v-else>
        <div v-for="r in candRows" :key="r.resourceId" class="m-idpinit-row">
          <div class="m-idpinit-row-main">
            <b>{{ r.name }}</b>
            <p>{{ r.departmentName || r.companyName || '—' }}<template v-if="r.postName"> · {{ r.postName }}</template></p>
          </div>
          <button class="m-idpinit-row-go" @click="openInitiate(r)">计划发起</button>
        </div>
        <div v-if="!candRows.length" class="m-idpinit-empty">暂无待发起人员。</div>
        <div v-if="candTotal > candRows.length" class="m-idpinit-more" @click="candPage++; loadCands()">加载更多</div>

        <!-- 空表单自选人员（同 PC 顶部「发起计划」按钮） -->
        <button class="m-idpinit-blank" @click="openInitiate()">不选列表，直接发起（自选人员）</button>
      </template>
    </template>

    <!-- 发起表单：行内发起盖在列表上（preset 预填该人），自选=空表单 -->
    <div v-if="formOpen" class="m-idpinit-mask" @click.self="closeForm">
      <div class="m-idpinit-formwrap">
        <div class="m-idpinit-formhead">
          <b>{{ presetResource ? `为 ${presetResource.name} 发起计划` : '发起计划' }}</b>
          <button class="m-idpinit-close" aria-label="关闭" @click="closeForm">×</button>
        </div>
        <div class="m-idpinit-formbody">
          <IdpInitiateForm ref="formRef" :preset-resource="presetResource" @created="onCreated" />
        </div>
        <div class="m-idpinit-footer is-inline">
          <button class="m-idpinit-cancel" @click="closeForm">取消</button>
          <button class="m-idpinit-submit" :disabled="busy" @click="formRef?.submit()">
            {{ busy ? '提交中…' : '发起' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 计划发起页（移动版，2027-01 重构对齐 PC /idp/plan-initiate 新版）：
 * 默认列表模式 = 泛微新入职待发起人员分页列表（接口 /idp/plan-initiate/candidates，
 * 泛微侧未就绪时返回空分页显空态）→ 行内「计划发起」弹出表单（presetResource 预填该人，
 * 复用 IdpInitiateForm 公共件）；「自选人员」= 空表单。
 * 兼容旧入口：?relaunch=计划id（重新发起预填）与旧直链 /m/idp/initiate（无 query 时
 * 旧行为=整页空表单）→ 走 form 模式，行为与旧版一致。
 * 提交成功回人才发展列表（HR 发起后待办在上级，与 PC 同口径）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getRelaunchDraft, listIdpPlanInitiateCandidates } from '@/api/idp'
import type { IdpPlanInitiateCandidateRow, IdpRelaunchDraft } from '@/types/idp'
import IdpInitiateForm from '@/components/idp/IdpInitiateForm.vue'

const router = useRouter()
const route = useRoute()

const formRef = ref<InstanceType<typeof IdpInitiateForm> | null>(null)
const prefill = ref<IdpRelaunchDraft | null>(null)
/** 行内发起时预填的培养对象；null = 空表单自选 */
const presetResource = ref<{ resourceId: number; name?: string } | null>(null)

const prefillPlanId = computed(() => Number(route.query.relaunch) || null)

/** form 模式：重新发起（?relaunch=）或旧直链（= 直接进空表单，与旧版行为一致） */
const mode = ref<'list' | 'form'>(prefillPlanId.value ? 'form' : 'list')

const busy = computed(() => formRef?.value?.submitting() ?? false)

// ---------------- 列表模式（新入职待发起） ----------------
const candRows = ref<IdpPlanInitiateCandidateRow[]>([])
const candTotal = ref(0)
const candPage = ref(1)
const candLoading = ref(false)
const loadError = ref(false)

const loadCands = async () => {
  candLoading.value = true
  loadError.value = false
  try {
    const page = await listIdpPlanInitiateCandidates({ pageNum: candPage.value, pageSize: 20 })
    candRows.value = candPage.value > 1 ? [...candRows.value, ...page.list] : page.list
    candTotal.value = page.total
  } catch {
    loadError.value = true
  } finally {
    candLoading.value = false
  }
}

const formOpen = ref(false)
const openInitiate = (row?: IdpPlanInitiateCandidateRow) => {
  presetResource.value = row ? { resourceId: row.resourceId, name: row.name } : null
  formOpen.value = true
}
const closeForm = () => { formOpen.value = false }

const onCreated = () => {
  formOpen.value = false
  ElMessage.success('计划已发起')
  if (mode.value === 'list') loadCands()
  else router.replace('/m/idp/plans')
}

const goBack = () => {
  if (window.history.state?.back) router.back()
  else router.replace('/m/idp/plans')
}

onMounted(() => {
  if (mode.value === 'form') {
    // ?relaunch= 进来：先取预填再进页面（取失败也放行，页面按空表单起）
    if (prefillPlanId.value) {
      router.replace({ path: route.path })
      getRelaunchDraft(prefillPlanId.value)
        .then(d => { prefill.value = d })
        .catch(() => { prefill.value = null })
    }
  } else {
    loadCands()
  }
})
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
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 12px;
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
.m-idpinit-head-main {
  flex: 1;
}
.m-idpinit-header h1 {
  font-size: 18px;
  font-weight: 600;
  margin: 0;
}
.m-idpinit-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idpinit-seg {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
}
.m-idpinit-seg-btn {
  flex: 1;
  border: 1px solid var(--color-border, #e5e6eb);
  background: var(--color-card, #fff);
  border-radius: 999px;
  padding: 8px 0;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-idpinit-seg-btn.is-on {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  color: #fff;
  font-weight: 600;
}
.m-idpinit-row {
  display: flex;
  align-items: center;
  gap: 10px;
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 12px 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
.m-idpinit-row-main {
  flex: 1;
  min-width: 0;
}
.m-idpinit-row-main b {
  font-size: 14px;
  color: var(--color-text, #1d2129);
}
.m-idpinit-row-main p {
  margin: 3px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idpinit-row-go {
  flex-shrink: 0;
  border: none;
  border-radius: 8px;
  background: var(--color-primary, #2563eb);
  color: #fff;
  padding: 8px 14px;
  font-size: 13px;
  font-family: inherit;
  cursor: pointer;
}
.m-idpinit-more {
  text-align: center;
  padding: 12px;
  color: var(--color-primary, #2563eb);
  font-size: 13px;
  cursor: pointer;
}
.m-idpinit-blank {
  display: block;
  width: 100%;
  margin-top: 6px;
  padding: 12px 0;
  border: 1px dashed var(--color-border, #e5e6eb);
  border-radius: 10px;
  background: transparent;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-idpinit-empty {
  text-align: center;
  padding: 40px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
  line-height: 1.8;
}
.m-idpinit-retry {
  display: inline-block;
  margin-left: 8px;
  border: none;
  background: none;
  color: var(--color-primary, #2563eb);
  font-size: 13px;
  font-family: inherit;
  text-decoration: underline;
  cursor: pointer;
}
/* 发起表单浮层：全屏化（原 a951a83 弹窗窄屏全屏化的后继——独立浮层壳） */
.m-idpinit-mask {
  position: fixed;
  inset: 0;
  z-index: 40;
  background: rgba(29, 33, 41, 0.45);
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.m-idpinit-formwrap {
  width: 100%;
  max-width: 560px;
  max-height: 92vh;
  display: flex;
  flex-direction: column;
  background: var(--color-bg, #f5f7fa);
  border-radius: 14px 14px 0 0;
  overflow: hidden;
}
.m-idpinit-formhead {
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: var(--color-card, #fff);
  padding: 14px 16px;
}
.m-idpinit-formhead b {
  font-size: 16px;
  color: var(--color-text, #1d2129);
}
.m-idpinit-close {
  width: 32px;
  height: 32px;
  border: none;
  border-radius: 50%;
  background: var(--color-bg, #f5f7fa);
  font-size: 18px;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-idpinit-formbody {
  flex: 1;
  overflow-y: auto;
  padding: 12px 0;
}
.m-idpinit-formbody :deep(.m-idpinit-card) {
  box-shadow: none;
}
.m-idpinit-footer {
  display: flex;
  gap: 10px;
  padding-top: 12px;
}
.m-idpinit-footer.is-inline {
  background: var(--color-card, #fff);
  padding: 12px 16px calc(12px + env(safe-area-inset-bottom));
}
.m-idpinit-cancel {
  flex: 1;
  height: 44px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  cursor: pointer;
}
.m-idpinit-submit {
  flex: 2;
  height: 44px;
  border: none;
  border-radius: 8px;
  background: var(--color-primary, #2563eb);
  color: #fff;
  font-size: 14px;
  font-family: inherit;
  cursor: pointer;
}
.m-idpinit-submit:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
/* form 模式（整页表单）私有 */
.m-idpinit-card {
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 14px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
</style>
