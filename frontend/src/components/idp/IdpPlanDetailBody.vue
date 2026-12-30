<template>
  <div class="idp-detail-body" v-loading="loading">
    <div v-if="detail" class="idp-detail">
      <!-- 头部：计划名 + 灯带 + 基本信息行（独立详情页显示「返回」；嵌入「我的计划」页时不显示） -->
      <div class="idp-detail-head">
        <PaBackLink v-if="showBack" size="pc" @click="emit('back')" />
        <div class="idp-detail-title-row">
          <h1 class="idp-detail-title">{{ detail.planName }}</h1>
          <IdpLampBand :status="detail.status" :end-type="detail.endType" size="lg" />
          <IdpStatusTag :status="detail.status" />
        </div>
        <div class="idp-detail-facts">
          <span>培养对象 {{ detail.resourceName }}</span>
          <span>{{ detail.departmentName }} / {{ detail.postName || '—' }}</span>
          <span>直接上级 {{ detail.leaderName }}</span>
          <span>周期 {{ detail.periodStart }} ~ {{ detail.periodEnd }}</span>
          <span>进度 {{ detail.donePeriodCount }}/{{ detail.totalPeriodCount }}</span>
          <span v-if="detail.endReason" class="idp-detail-end-reason">
            结束原因：{{ detail.endReason }}
          </span>
        </div>
      </div>

      <!-- Tab：进度监控 / 发展计划 / 复盘记录。
           本人/上级流程操作条与 tab 同行右侧（2026-12-15 补齐，与移动端详情页同条件）：
           状态 0 上级填第一部分；1 双方各填；2 上级合并；3 本人复盘。
           后端各接口自身有角色校验，按钮只是把已有的移动端入口在 PC 补齐 -->
      <div class="idp-detail-tabs-wrap">
        <el-tabs v-model="tab" class="idp-detail-tabs">
        <el-tab-pane label="发展计划" name="plan">
          <!-- 列表展示（2026-12-21 用户定）：只显示终稿内容（adopted=0 的「不采用」行不展示），
               版式对齐新版发展计划填写表格；表格本体抽成 IdpPlanDetailTable，
               进度监控「合并生效 → 终稿」tab 共用同一张表 -->
          <IdpPlanDetailTable
            v-if="detail.details?.length"
            :details="detail.details"
            :plan-items="detail.planItems"
          />
          <el-empty v-else description="合并生效后这里展示最终计划明细" />
        </el-tab-pane>

        <el-tab-pane label="进度监控" name="logs">
          <IdpProgressMonitor
            :logs="detail.logs"
            :status="detail.status"
            :strategy="detail.reviewStrategy"
            :periods="detail.periods"
            :plan="detail"
            :reviews="reviews?.periods ?? null"
            :bare="bare"
            :mask-self="maskSelf"
            :readonly="readonly"
            :always-show-responsible="readonly"
            :can-edit-own-draft="canEditOwnDraft"
            @reviewed="load"
            @edit-draft="goEditDraft"
          />
        </el-tab-pane>

        <el-tab-pane label="复盘记录" name="reviews">
          <!-- 2026-12-21 用户定：换成「我的复盘」页同款（进度监控组件去掉顶部一级进度图，hide-track）：
               月点时间轨 + 区间复盘表格（当前区间可就地填写提交 / 已复盘只读）+ 整体总结；
               责任人评价改为表格「责任人评价」列（区间标题行的「评价」按钮 2026-12-21 已去掉，
               评价入口走「待评价」） -->
          <IdpProgressMonitor
            v-if="reviews && (detail.status === 3 || detail.status === 4)"
            :logs="detail.logs"
            :status="detail.status"
            :strategy="detail.reviewStrategy"
            :periods="detail.periods"
            :plan="detail"
            :reviews="reviews.periods"
            :bare="bare"
            :mask-self="maskSelf"
            :readonly="readonly"
            :always-show-responsible="readonly"
            hide-track
            @reviewed="load"
          />
          <p v-else class="idp-empty">暂无复盘记录（执行中开始出现）</p>
        </el-tab-pane>

      </el-tabs>
        <div v-if="!readonly && detailActions.length" class="idp-detail-actions is-flow">
          <el-button
            v-for="a in detailActions" :key="a.label"
            type="primary" @click="a.go()"
          >{{ a.label }}</el-button>
        </div>
      </div>

      <!-- HR 操作条（已结束/作废后只读）。撤回/手动提前结束只从列表页走（2026-12-10/16），详情页不重复给入口。
           readonly（下属的计划页）整条不出现 -->
      <div v-if="!readonly && isHr && detail.status === 5" class="idp-detail-actions">
        <el-button type="primary" plain @click="goRelaunch">
          重新发起
        </el-button>
        <el-button type="danger" plain @click="confirmDelete">
          删除
        </el-button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 计划详情内容（2026-12-19 从 IdpPlanDetail 抽出，独立详情页与「我的计划」菜单页共用）：
 * 头部（灯带+基本信息）+ 三个 Tab（发展计划/进度监控/复盘记录）+ 流程按钮 + 评价弹窗。
 * 复盘记录 tab 2026-12-21 起 = 「我的复盘」页同款进度监控视图（hide-track），不再有旧卡片列表与查看弹窗。
 * 自取数（GET /idp/plans/{id} + 复盘记录），planId 变化自动重载。
 */
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpProgressMonitor from '@/components/idp/IdpProgressMonitor.vue'
import IdpPlanDetailTable from '@/components/idp/IdpPlanDetailTable.vue'
import { deleteIdpPlan, getIdpMyDraft, getIdpPlan, getIdpReviews, withdrawIdpDraft } from '@/api/idp'
import type { IdpMyDraft, IdpPlanDetail, IdpReviewsView } from '@/types/idp'
import { useUserStore } from '@/stores/user'

// 2026-12-19 用户定：tab 顺序 发展计划 → 进度监控 → 复盘记录，默认落在「发展计划」
const DETAIL_TABS = ['plan', 'logs', 'reviews']
const DEFAULT_TAB = 'plan'

const props = withDefaults(defineProps<{
  planId: number
  /** 「我的发展」口径：本人视角责任人脱敏（显式 ?maskSelf=1） */
  maskSelf?: boolean
  /** 个人链路免菜单信号：跳复盘时带回 ?bare=1 */
  bare?: boolean
  /** 是否显示左上「返回」（独立详情页显示；嵌入「我的计划」页不显示） */
  showBack?: boolean
  /** 初始 tab（独立详情页从 ?tab= 读；嵌入页不传走默认） */
  initialTab?: string
  /** 只读（「下属的计划」页用）：隐藏全部操作按钮/入口（流程操作、HR 操作、就地复盘、评价） */
  readonly?: boolean
}>(), {
  maskSelf: false,
  bare: false,
  showBack: false,
  initialTab: '',
  readonly: false,
})

const emit = defineEmits<{
  (e: 'back'): void
  (e: 'tab-change', tab: string): void
}>()

const router = useRouter()
const userStore = useUserStore()
const isHr = computed(() => userStore.isAdmin)

const loading = ref(false)

const tab = ref(DETAIL_TABS.includes(props.initialTab) ? props.initialTab : DEFAULT_TAB)
watch(tab, (v) => emit('tab-change', v))

/**
 * 本人/上级流程操作按钮（2026-12-15 补齐，条件与移动端 IdpPlanMobile 一致）：
 * 状态 0 只有上级填第一部分；1 上级或本人各填各的草稿；2 只有上级合并；3 只有本人复盘。
 * HR 看到的是管理视角（撤回/结束在列表页），这里不出现。
 */
const isLeader = computed(() =>
  !!detail.value && userStore.user?.resourceId === detail.value.leaderResourceId,
)
const isSelf = computed(() =>
  !!detail.value && userStore.user?.resourceId === detail.value.resourceId,
)
/** 待合并可改自己草稿（2026-12-29）：本人/上级已提交 + 撤回额度未用（R8 每轮一次）。
 *  myDraft 按登录人角色返回自己那份的提交状态，未提交/额度用完都不显示入口。 */
const myDraft = ref<IdpMyDraft | null>(null)
const canEditOwnDraft = computed(() =>
  !!myDraft.value && !!myDraft.value.submitTime && !myDraft.value.withdrawUsed,
)
const detailActions = computed(() => {
  const d = detail.value
  if (!d || props.readonly) return []
  const actions: { label: string; go: () => void }[] = []
  const to = (path: string) => router.push(props.bare ? `${path}?bare=1` : path)
  if (isLeader.value && d.status === 0) actions.push({ label: '填写第一部分', go: () => to(`/idp/plans/${d.id}/part1`) })
  if (isLeader.value || isSelf.value) {
    if (d.status === 1) actions.push({ label: '去填写', go: () => to(`/idp/plans/${d.id}/fill`) })
    // 2026-12-29：待合并也可改自己草稿（撤回重填，每轮一次）；填写页会带出已提交草稿
    if (d.status === 2 && canEditOwnDraft.value) {
      actions.push({ label: '修改我的草稿', go: () => to(`/idp/plans/${d.id}/fill`) })
    }
  }
  if (isLeader.value && d.status === 2) actions.push({ label: '去合并', go: () => to(`/idp/plans/${d.id}/merge`) })
  // 2026-12-21 用户定：去掉状态 3 的「去复盘」（未复盘区间在「复盘记录 → 具体内容」里直接填）
  return actions
})

const detail = ref<IdpPlanDetail | null>(null)
const reviews = ref<IdpReviewsView | null>(null)

/** 待合并改草稿（进度监控「双方填写」节点「修改」按钮）：确认后撤回 → 跳填写页。
 *  撤回每轮一次（R8），动作条「修改我的草稿」直接跳页、由填写页内撤回（同状态 1 口径）。 */
const goEditDraft = async () => {
  const d = detail.value
  if (!d) return
  const to = () => router.push(props.bare ? `/idp/plans/${d.id}/fill?bare=1` : `/idp/plans/${d.id}/fill`)
  try {
    await ElMessageBox.confirm(
      '撤回后将回到编辑状态修改，改完重新提交。撤回每轮只有一次机会，确认撤回？',
      '修改我的草稿',
      { confirmButtonText: '撤回并修改', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await withdrawIdpDraft(d.id)
    ElMessage.success('已撤回，可重新编辑')
    to()
  } catch {
    // 错误信息由 request 拦截器统一弹出
  }
}

const load = async () => {
  if (!props.planId) return
  loading.value = true
  try {
    detail.value = await getIdpPlan(props.planId)
    // 待合并「修改我的草稿」入口判定（接口 5 轻量查询，按登录人角色）
    if (detail.value.status === 2 && !props.readonly) {
      try {
        myDraft.value = await getIdpMyDraft(props.planId)
      } catch {
        myDraft.value = null
      }
    }
    if (detail.value.status >= 3) {
      try {
        reviews.value = await getIdpReviews(props.planId, props.maskSelf)
      } catch {
        reviews.value = null
      }
    } else {
      reviews.value = null
    }
  } finally {
    loading.value = false
  }
}

watch(() => props.planId, () => {
  detail.value = null
  reviews.value = null
  load()
}, { immediate: true })

/** 已作废 → 跳列表页点同款「重新发起」入口（预填由列表页接口 11 取，PC 弹窗口径） */
const goRelaunch = () => {
  router.push({ path: '/idp/plans', query: { relaunch: String(props.planId) } })
}

/** 已作废 → 彻底删除（真删，不可恢复）；删掉后跳回列表 */
const confirmDelete = () => {
  ElMessageBox.confirm(
    `确定删除已作废的计划「${detail.value?.planName ?? ''}」吗？双方已填的全部内容（含复盘、评价、填写记录）将一并删除，删除后不可恢复。`,
    '删除计划',
    { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
  )
    .then(async () => {
      await deleteIdpPlan(props.planId)
      ElMessage.success('计划已删除')
      router.replace('/idp/plans')
    })
    .catch(() => { /* 用户取消 */ })
}
</script>

<style scoped>
.idp-detail-head {
  margin-bottom: 8px;
}
.idp-detail-title-row {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-top: 10px;
}
.idp-detail-title {
  font-size: 20px;
  font-weight: 600;
  margin: 0;
  color: var(--color-text, #1d2129);
}
.idp-detail-facts {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 18px;
  margin: 10px 0 4px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-detail-end-reason {
  color: var(--color-text-muted, #86909c);
}

.idp-empty {
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
  padding: 6px 0;
}
.idp-detail-actions {
  margin-top: 20px;
  display: flex;
  gap: 10px;
}
/* 流程操作条（本人/上级入口，2026-12-15）：与 tab 行同行，绝对定位到右侧；
   el-tabs 2.14 无 extra 插槽，用 wrap 相对定位实现 */
.idp-detail-tabs-wrap {
  position: relative;
}
.idp-detail-actions.is-flow {
  position: absolute;
  top: 0;
  right: 0;
  margin-top: 0;
  transform: translateY(-6px); /* 与 tab 文字基线对齐 */
}
.idp-detail-tabs :deep(.el-tabs__header) {
  margin-right: 0; /* 按钮压在右侧时 tab 不用留白 */
}
.idp-dialog-note {
  margin: 0 0 10px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
</style>