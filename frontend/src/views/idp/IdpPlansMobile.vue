<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <div class="m-idp-head-main">
        <div class="m-idp-view" role="tablist">
          <button
            class="m-idp-view-btn"
            role="tab"
            aria-selected="false"
            @click="router.push('/m/idp/my')"
          >我的发展</button>
          <button
            class="m-idp-view-btn is-on"
            role="tab"
            aria-selected="true"
          >人才发展</button>
        </div>
        <p class="m-idp-sub">全部计划（HR 视角）</p>
      </div>
      <!-- 维度切换（2026-12-18 拆出后本页是维度隔离页，切换即整页刷新） -->
      <select class="m-idp-dim" :value="dimensionStore.currentId ?? ''" @change="onDimensionChange">
        <option v-for="d in dimensionStore.dimensions" :key="d.id" :value="d.id">
          {{ d.dimensionName }}
        </option>
      </select>
    </header>

    <div class="m-idp-actions">
      <!-- 人员/年度筛选（2026-12-19 移动端补齐；同日改选人组件与 PC 对齐）：
           选人下拉（同发起计划培养对象，输入即搜、点选即查、× 清空恢复）+ 年度下拉 -->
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
      <button class="m-idp-create" @click="router.push('/m/idp/initiate')">发起计划</button>
    </div>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else>
      <button
        v-for="p in plans"
        :key="p.id"
        class="m-idp-card m-idp-plan"
        @click="router.push(`/m/idp/plan/${p.id}`)"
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
      </button>

      <div v-if="!plans.length" class="m-idp-empty">本维度还没有发展计划，点上方「发起计划」创建。</div>
      <div v-if="total > plans.length" class="m-idp-more" @click="mPage++; mLoad(true)">加载更多</div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * /m/idp/plans：人才发展移动入口页（2026-12-18 从「我的发展」tab 拆出并升级）。
 * HR 视角全部计划（scope=all，后端 requireHr 把门）：状态筛选 + 分页加载 +
 * 发起计划（跳 /m/idp/initiate）；维度切换在页头，切完整页刷新按新维度取数。
 * 仍是 notifyHr（S4 收口/逾期）推送的移动落点。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listIdpPlans } from '@/api/idp'
import { listAuthorizedDimensions } from '@/api/assessDimension'
import { useDimensionStore } from '@/stores/dimension'
import type { IdpPlanRow } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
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

const mLoad = async (append = false) => {
  try {
    const page = await listIdpPlans({
      scope: 'all',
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
  padding: 12px 14px 32px;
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
  font-size: 18px;
  font-weight: 600;
  margin: 0;
}
/* 页内横向双入口（我的发展|人才发展），与 /m/idp/my 同构；我发展跳 /m/idp/my */
.m-idp-view {
  display: inline-flex;
  margin-bottom: 4px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 999px;
  overflow: hidden;
  background: var(--color-card, #fff);
}
.m-idp-view-btn {
  padding: 6px 15px;
  font-size: 13px;
  font-family: inherit;
  border: none;
  background: transparent;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-idp-view-btn.is-on {
  background: var(--color-primary, #2563eb);
  color: #fff;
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
</style>
