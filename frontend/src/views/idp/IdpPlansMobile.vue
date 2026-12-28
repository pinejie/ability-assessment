<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <div class="m-idp-head-main">
        <h1>人才发展</h1>
        <p class="m-idp-sub">全部计划（HR 视角）</p>
      </div>
      <!-- 维度切换（本页是维度隔离页，切换即整页刷新） -->
      <select class="m-idp-dim" :value="dimensionStore.currentId ?? ''" @change="onDimensionChange">
        <option v-for="d in dimensionStore.dimensions" :key="d.id" :value="d.id">
          {{ d.dimensionName }}
        </option>
      </select>
    </header>

    <!-- 页内二级切换（对齐 PC「人才发展 | 计划发起」两菜单） -->
    <div class="m-idp-seg" role="tablist">
      <button class="m-idp-seg-btn is-on" role="tab" aria-selected="true">人才发展</button>
      <button class="m-idp-seg-btn" role="tab" aria-selected="false" @click="router.push('/m/idp/initiate')">计划发起</button>
    </div>

    <!-- 视图切换：全部计划 | 回收站（2026-12-16 回收站口径，对齐 PC IdpHrPanel） -->
    <div class="m-idp-scope" role="tablist">
      <button
        class="m-idp-scope-btn"
        :class="{ 'is-on': mScope === 'all' }"
        :aria-selected="mScope === 'all'"
        @click="switchScope('all')"
      >全部计划</button>
      <button
        class="m-idp-scope-btn"
        :class="{ 'is-on': mScope === 'trash' }"
        :aria-selected="mScope === 'trash'"
        @click="switchScope('trash')"
      >回收站</button>
    </div>

    <div class="m-idp-actions">
      <!-- 人员/年度筛选（选人下拉同发起计划培养对象 + 年度下拉） -->
      <ResourceAutocomplete
        v-model="mResourceId"
        class="m-idp-name"
        placeholder="按培养对象查"
        dimension-scoped
        @update:model-value="mReload"
      />
      <select v-model.number="mYear" class="m-idp-year" @change="mReload">
        <option :value="0">全部年度</option>
        <option v-for="y in yearOptions" :key="y" :value="y">{{ y }}</option>
      </select>
      <select v-model.number="mStatus" class="m-idp-status" @change="mReload">
        <option :value="-1">全部状态</option>
        <option v-for="(s, i) in STATUS_OPTIONS" :key="i" :value="i">{{ s }}</option>
      </select>
      <button v-if="mScope === 'all'" class="m-idp-create" @click="router.push('/m/idp/initiate')">发起计划</button>
    </div>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else>
      <button
        v-for="p in plans"
        :key="p.id"
        class="m-idp-card m-idp-plan"
        @click="goPlan(p)"
      >
        <div class="m-idp-plan-head">
          <b>{{ p.resourceName }}</b>
          <IdpStatusTag :status="p.status" />
        </div>
        <p class="m-idp-sub">{{ p.planName }}</p>
        <p class="m-idp-meta">{{ p.departmentName }}<template v-if="p.postName"> / {{ p.postName }}</template> · {{ p.periodStart }} ~ {{ p.periodEnd }}</p>
        <div class="m-idp-plan-meta">
          <IdpLampBand :status="p.status" size="mini" />
          <span class="m-idp-progress">{{ p.donePeriodCount }}/{{ p.totalPeriodCount }} · {{ p.totalProgress }}%</span>
        </div>
        <p v-if="p.pendingFlag" class="m-idp-pending">⚠ {{ p.pendingFlag }}</p>
        <!-- 行内操作（对齐 PC IdpHrPanel：按状态互斥，回收站口径不同） -->
        <div class="m-idp-ops" @click.stop>
          <button v-if="mScope !== 'trash' && p.status <= 3" class="m-idp-op is-danger" @click="openVoid(p)">撤回</button>
          <button v-if="mScope !== 'trash' && p.status === 3" class="m-idp-op is-warning" @click="openFinish(p)">结束</button>
          <button v-if="mScope !== 'trash' && p.status === 4" class="m-idp-op is-danger" @click="confirmTrash(p)">移入回收站</button>
          <button v-if="mScope === 'trash'" class="m-idp-op" @click="confirmRestore(p)">恢复</button>
          <button v-if="mScope === 'trash'" class="m-idp-op is-danger" @click="confirmPurge(p)">彻底删除</button>
        </div>
      </button>

      <div v-if="!plans.length" class="m-idp-empty">
        {{ mScope === 'trash' ? '回收站是空的。' : '本维度还没有发展计划，点上方「发起计划」创建。' }}
      </div>
      <div v-if="total > plans.length" class="m-idp-more" @click="mPage++; mLoad(true)">加载更多</div>
    </template>

    <!-- 撤回弹窗：=作废+通知本人与上级（对齐 PC IdpHrPanel 撤回） -->
    <div v-if="voidVisible" class="m-idp-mask" @click.self="voidVisible = false">
      <div class="m-idp-sheet">
        <h3>撤回计划</h3>
        <p class="m-idp-sheet-warn">撤回后计划作废，不可恢复。双方已填内容保留在系统里但计划不再流转；撤回原因将以通知发送给培养对象与直接上级。</p>
        <p class="m-idp-sheet-plan">{{ voidPlan?.planName }}</p>
        <textarea v-model="voidReason" class="m-idp-sheet-input" rows="3" maxlength="200"
                  placeholder="请填写撤回原因（必填，5-200 字）" />
        <div class="m-idp-sheet-foot">
          <button class="m-idp-sheet-btn" @click="voidVisible = false">取消</button>
          <button class="m-idp-sheet-btn is-danger" :disabled="!canVoid || voiding" @click="doVoid">
            {{ voiding ? '提交中…' : '确认撤回' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 手动提前结束弹窗（F11）：只改状态不改进度，原因必填留痕 -->
    <div v-if="finishVisible" class="m-idp-mask" @click.self="finishVisible = false">
      <div class="m-idp-sheet">
        <h3>手动提前结束</h3>
        <p class="m-idp-sheet-warn">总进度停在实际值，未完成批次任务保持原样；原因必填留痕。</p>
        <p class="m-idp-sheet-plan">{{ finishPlan?.planName }}</p>
        <textarea v-model="finishReason" class="m-idp-sheet-input" rows="3" maxlength="200"
                  placeholder="请填写结束原因（必填）" />
        <div class="m-idp-sheet-foot">
          <button class="m-idp-sheet-btn" @click="finishVisible = false">取消</button>
          <button class="m-idp-sheet-btn is-warning" :disabled="!finishReason.trim() || finishing" @click="doFinish">
            {{ finishing ? '提交中…' : '确认结束' }}
          </button>
        </div>
      </div>
    </div>

    <IdpMobileTabbar />
  </div>
</template>

<script setup lang="ts">
/**
 * /m/idp/plans：人才发展移动入口页（2027-01 入口重规划对齐 PC IdpHrPanel）。
 * HR 视角全部计划（scope=all，后端 requireHr 把门）：状态/人员/年度筛选 + 分页加载 +
 * 回收站（全部计划|回收站切换：移入回收站/恢复/彻底删除）+ 撤回/手动结束（原因必填弹窗）+
 * 计划发起（跳 /m/idp/initiate，页内二级切换）；维度切换在页头，切完整页刷新按新维度取数。
 * 仍是 notifyHr（S4 收口/逾期）推送的移动落点。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  finishIdpPlan, listIdpPlans, restoreIdpPlan, trashIdpPlan,
  voidIdpPlan, deleteIdpPlan,
} from '@/api/idp'
import { listAuthorizedDimensions } from '@/api/assessDimension'
import { useDimensionStore } from '@/stores/dimension'
import type { IdpPlanRow } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpMobileTabbar from '@/components/idp/IdpMobileTabbar.vue'
import ResourceAutocomplete from '@/components/ResourceAutocomplete.vue'

const STATUS_OPTIONS = ['待上级填写', '双方填写中', '待合并', '执行中', '已结束', '已作废']

const router = useRouter()
const dimensionStore = useDimensionStore()

const loading = ref(true)
const plans = ref<IdpPlanRow[]>([])
const total = ref(0)
const mPage = ref(1)
const mStatus = ref(-1)
/** 选人组件（同发起计划培养对象）：选中按人 ID 精确过滤，× 清空恢复全部 */
const mResourceId = ref<number>()
const mYear = ref(0)
const yearOptions = ref<number[]>([])
/** 视图：全部计划 | 回收站（回收站列表=已结束软删行） */
const mScope = ref<'all' | 'trash'>('all')

const switchScope = (s: 'all' | 'trash') => {
  if (mScope.value === s) return
  mScope.value = s
  mReload()
}

const mLoad = async (append = false) => {
  try {
    const page = await listIdpPlans({
      scope: mScope.value,
      status: mStatus.value < 0 ? undefined : mStatus.value,
      periodYear: mYear.value > 0 ? mYear.value : undefined,
      resourceId: mResourceId.value || undefined,
      pageNum: mPage.value,
      pageSize: 20,
    })
    plans.value = append ? [...plans.value, ...page.list] : page.list
    total.value = page.total
    // 年度选项从无筛选的结果集收集（人员/年度筛选会影响可见集，保持「所见即所得」）
    if (!mResourceId.value && mYear.value === 0) {
      const years = new Set<number>()
      for (const p of plans.value) if (p.periodYear) years.add(p.periodYear)
      if (years.size) yearOptions.value = [...years].sort((a, b) => b - a)
    }
  } catch {
    // 提示由 request 层统一弹；取数失败按空展示
  } finally {
    loading.value = false
  }
}

const mReload = () => {
  mPage.value = 1
  loading.value = true
  mLoad()
}

const goPlan = (p: IdpPlanRow) => router.push(`/m/idp/plan/${p.id}`)

// ---------------- 撤回（=作废+通知，原因必填 5-200 字） ----------------
const voidVisible = ref(false)
const voidPlan = ref<IdpPlanRow | null>(null)
const voidReason = ref('')
const voiding = ref(false)
const canVoid = computed(() => voidReason.value.trim().length >= 5)

const openVoid = (p: IdpPlanRow) => {
  voidPlan.value = p
  voidReason.value = ''
  voidVisible.value = true
}

const doVoid = async () => {
  if (!voidPlan.value || !canVoid.value) return
  voiding.value = true
  try {
    await voidIdpPlan(voidPlan.value.id, voidReason.value.trim())
    voidVisible.value = false
    ElMessage.success('已撤回')
    mReload()
  } catch {
    // 提示由 request 层统一弹
  } finally {
    voiding.value = false
  }
}

// ---------------- 手动提前结束（原因必填） ----------------
const finishVisible = ref(false)
const finishPlan = ref<IdpPlanRow | null>(null)
const finishReason = ref('')
const finishing = ref(false)

const openFinish = (p: IdpPlanRow) => {
  finishPlan.value = p
  finishReason.value = ''
  finishVisible.value = true
}

const doFinish = async () => {
  if (!finishPlan.value || !finishReason.value.trim()) return
  finishing.value = true
  try {
    await finishIdpPlan(finishPlan.value.id, finishReason.value.trim())
    finishVisible.value = false
    ElMessage.success('已结束')
    mReload()
  } catch {
    // 提示由 request 层统一弹
  } finally {
    finishing.value = false
  }
}

// ---------------- 回收站：移入 / 恢复 / 彻底删除（强确认） ----------------
const confirmTrash = (p: IdpPlanRow) => {
  ElMessageBox.confirm(
    `「${p.planName}」将移入回收站（列表不可见，可恢复）。确认移入？`,
    '移入回收站',
    { confirmButtonText: '移入', cancelButtonText: '取消', type: 'warning' },
  ).then(() => trashIdpPlan(p.id)).then(() => {
    ElMessage.success('已移入回收站')
    mReload()
  }).catch(() => { /* 取消或失败由 request 层提示 */ })
}

const confirmRestore = (p: IdpPlanRow) => {
  ElMessageBox.confirm(
    `恢复「${p.planName}」？若该培养对象已有新的在途计划（周期重叠），恢复会被阻断。`,
    '恢复计划',
    { confirmButtonText: '恢复', cancelButtonText: '取消', type: 'info' },
  ).then(() => restoreIdpPlan(p.id)).then(() => {
    ElMessage.success('已恢复')
    mReload()
  }).catch(() => { /* 取消或失败由 request 层提示 */ })
}

const confirmPurge = (p: IdpPlanRow) => {
  ElMessageBox.confirm(
    `彻底删除「${p.planName}」？此操作不可恢复，计划及其全部填写内容将被物理删除。`,
    '彻底删除',
    { confirmButtonText: '彻底删除', cancelButtonText: '取消', type: 'error', confirmButtonClass: 'el-button--danger' },
  ).then(() => deleteIdpPlan(p.id)).then(() => {
    ElMessage.success('已彻底删除')
    mReload()
  }).catch(() => { /* 取消或失败由 request 层提示 */ })
}

const onDimensionChange = async (e: Event) => {
  const id = Number((e.target as HTMLSelectElement).value)
  if (!id || id === dimensionStore.currentId) return
  dimensionStore.setCurrent(id)
  window.location.reload()
}

const dimsLoaded = computed(() => dimensionStore.dimensions.length > 0)

onMounted(async () => {
  // 裸页不经 MainLayout 的 onMounted，维度列表这里自己拉（失败不挡列表）
  if (!dimsLoaded.value) {
    await listAuthorizedDimensions()
      .then(dims => dimensionStore.dimensions.splice(0, dimensionStore.dimensions.length, ...dims))
      .catch(() => { /* 维度切换器留空 */ })
  }
  mLoad()
})
</script>

<style scoped>
.m-idp {
  min-height: 100vh;
  background: var(--color-bg, #f5f7fa);
  padding: 12px 14px calc(70px + env(safe-area-inset-bottom));
  box-sizing: border-box;
}
.m-idp-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 12px;
}
.m-idp-header h1 {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
}
.m-idp-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-dim {
  max-width: 140px;
  height: 34px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  padding: 0 8px;
  font-size: 13px;
  color: var(--color-text, #1d2129);
  font-family: inherit;
  flex-shrink: 0;
}
.m-idp-seg {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
}
.m-idp-seg-btn {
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
.m-idp-seg-btn.is-on {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  color: #fff;
  font-weight: 600;
}
.m-idp-scope {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
}
.m-idp-scope-btn {
  border: 1px solid var(--color-border, #e5e6eb);
  background: var(--color-card, #fff);
  border-radius: 999px;
  padding: 6px 16px;
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-idp-scope-btn.is-on {
  background: var(--color-primary-light, #eff4ff);
  border-color: var(--color-primary, #2563eb);
  color: var(--color-primary, #2563eb);
  font-weight: 600;
}
.m-idp-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}
/* 选人组件占满第一行剩余宽度；内部输入框与状态下拉同高 */
.m-idp-name {
  flex: 1 1 100%;
  width: 100%;
}
.m-idp-name :deep(input) {
  height: 36px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  padding: 0 10px;
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  box-sizing: border-box;
  -webkit-appearance: none;
}
.m-idp-name :deep(input::placeholder) {
  color: var(--color-text-muted, #86909c);
}
.m-idp-year {
  height: 36px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  padding: 0 8px;
  font-size: 14px;
  color: var(--color-text, #1d2129);
  font-family: inherit;
  max-width: 110px;
}
.m-idp-status {
  flex: 1;
  height: 36px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  padding: 0 10px;
  font-size: 14px;
  color: var(--color-text, #1d2129);
  font-family: inherit;
}
.m-idp-create {
  flex-shrink: 0;
  height: 36px;
  padding: 0 16px;
  border: none;
  border-radius: 8px;
  background: var(--color-primary, #2563eb);
  color: #fff;
  font-size: 14px;
  font-family: inherit;
  cursor: pointer;
}
.m-idp-loading {
  text-align: center;
  padding: 40px 0;
  color: var(--color-text-muted, #86909c);
}
.m-idp-card {
  display: block;
  width: 100%;
  text-align: left;
  background: var(--color-card, #fff);
  border: none;
  border-radius: 10px;
  padding: 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
  cursor: pointer;
  box-sizing: border-box;
  font-family: inherit;
}
.m-idp-plan-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.m-idp-plan-head b {
  font-size: 15px;
  color: var(--color-text, #1d2129);
}
.m-idp-meta {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-plan-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 8px;
}
.m-idp-progress {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-pending {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--color-warning, #d25f00);
}
.m-idp-ops {
  display: flex;
  gap: 8px;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--color-border, #e5e6eb);
}
.m-idp-op {
  flex: 1;
  height: 32px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  font-size: 13px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  cursor: pointer;
}
.m-idp-op.is-danger {
  color: var(--color-danger, #f53f3f);
  border-color: #fdcaca;
}
.m-idp-op.is-warning {
  color: var(--color-warning, #d25f00);
  border-color: #ffd9a8;
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
  line-height: 1.8;
}
.m-idp-more {
  text-align: center;
  padding: 12px;
  color: var(--color-primary, #2563eb);
  font-size: 13px;
  cursor: pointer;
}
/* 底部弹层（撤回/结束）：底部抽屉式，移动惯例 */
.m-idp-mask {
  position: fixed;
  inset: 0;
  z-index: 40;
  background: rgba(29, 33, 41, 0.45);
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.m-idp-sheet {
  width: 100%;
  max-width: 560px;
  background: var(--color-card, #fff);
  border-radius: 14px 14px 0 0;
  padding: 16px 16px calc(20px + env(safe-area-inset-bottom));
  box-sizing: border-box;
}
.m-idp-sheet h3 {
  margin: 0 0 8px;
  font-size: 16px;
  color: var(--color-text, #1d2129);
}
.m-idp-sheet-warn {
  margin: 0 0 8px;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  line-height: 1.7;
}
.m-idp-sheet-plan {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
}
.m-idp-sheet-input {
  width: 100%;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 10px;
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  box-sizing: border-box;
  resize: none;
}
.m-idp-sheet-foot {
  display: flex;
  gap: 10px;
  margin-top: 12px;
}
.m-idp-sheet-btn {
  flex: 1;
  height: 42px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  cursor: pointer;
}
.m-idp-sheet-btn.is-danger {
  background: var(--color-danger, #f53f3f);
  border-color: var(--color-danger, #f53f3f);
  color: #fff;
}
.m-idp-sheet-btn.is-warning {
  background: var(--color-warning, #d25f00);
  border-color: var(--color-warning, #d25f00);
  color: #fff;
}
.m-idp-sheet-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
</style>
