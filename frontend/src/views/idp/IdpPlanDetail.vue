<template>
  <div class="idp-page" v-loading="loading">
    <div v-if="detail" class="idp-detail">
      <!-- 头部：计划名 + 灯带 + 基本信息行 -->
      <div class="idp-detail-head">
        <PaBackLink size="pc" @click="router.back()" />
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
        <el-tab-pane label="进度监控" name="logs">
          <IdpProgressMonitor
            :logs="detail.logs"
            :status="detail.status"
            :strategy="detail.reviewStrategy"
            :periods="detail.periods"
            :plan="detail"
            :reviews="reviews?.periods ?? null"
          />
        </el-tab-pane>

        <el-tab-pane label="发展计划" name="plan">
          <!-- 三列布局：每列一个大类（在岗历练/他人辅导/课堂学习），列内能力项分节 + 行卡片 -->
          <template v-if="detail.details?.length">
            <div class="idp-plan-cols">
              <div v-for="block in catBlocks" :key="block.cat" class="idp-plan-col">
                <h3 class="idp-plan-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h3>
                <template v-if="block.items.length">
                  <div v-for="item in block.items" :key="item.itemName" class="idp-plan-group">
                    <h4 class="idp-plan-item-title">{{ item.itemName }}</h4>
                    <div v-for="d in item.rows" :key="d.id" class="idp-plan-rowcard" :class="{ 'is-dropped': d.adopted === 0 }">
                      <template v-if="d.adopted !== 0">
                        <p class="idp-plan-rowcard-content">{{ d.content }}</p>
                        <div class="idp-plan-rowcard-meta">
                          <span>衡量标准：{{ d.measure || '—' }}</span>
                          <span>完成时间：{{ d.dueDate || '—' }}</span>
                        </div>
                        <p class="idp-plan-rowcard-owners">
                          责任人：{{ d.owners?.map(o => o.name).join('、') || '—' }}
                          <span class="idp-plan-rowcard-status" :class="detailStatusCls(d.status)">{{ detailStatusName(d.status) }}</span>
                        </p>
                      </template>
                      <p v-else class="idp-plan-rowcard-dropped">不采用</p>
                    </div>
                  </div>
                </template>
                <p v-else class="idp-plan-col-empty">暂无</p>
              </div>
            </div>
          </template>
          <el-empty v-else description="合并生效后这里展示最终计划明细" />
        </el-tab-pane>

        <el-tab-pane label="复盘记录" name="reviews">
          <template v-if="reviews">
            <div v-for="p in reviews.periods" :key="p.periodId" class="idp-review-block" :class="`idp-review-block-${p.periodNo}`">
              <div class="idp-review-head">
                <b>区间{{ p.periodNo }}</b>
                <span class="idp-review-dates">{{ p.periodStart }} ~ {{ p.periodEnd }}</span>
                <span :class="periodStatusCls(p)">{{ periodStatusName(p) }}</span>
                <span class="idp-review-stat">任务 {{ p.taskDone }}/{{ p.taskTotal }} 完成</span>
                <span class="idp-review-actions">
                  <el-button
                    v-if="p.canSelfReview"
                    link type="primary"
                    @click="goReviewFill(p.periodId)"
                  >复盘</el-button>
                  <el-button
                    v-if="p.canEvaluate"
                    link type="primary"
                    @click="openEval(p)"
                  >评价</el-button>
                  <el-button
                    v-if="p.selfReview || p.responsibleReviews?.length"
                    link type="primary"
                    @click="openView(p)"
                  >查看</el-button>
                </span>
              </div>
              <div v-if="p.selfReview" class="idp-review-card">
                <div class="idp-review-card-head">
                  本人复盘 · {{ p.selfReview.reviewerName }}
                  <time>{{ fmt(p.selfReview.submitTime) }}</time>
                </div>
                <p v-if="p.selfReview.content" class="idp-review-content">{{ p.selfReview.content }}</p>
                <ul class="idp-review-items">
                  <li v-for="it in p.selfReview.items" :key="it.taskId">
                    <b>{{ it.result === 1 ? '✓' : '○' }}</b>
                    {{ it.comment || (it.result === 1 ? '完成' : '进行中') }}
                  </li>
                </ul>
              </div>
              <div v-for="r in p.responsibleReviews" :key="r.reviewId" class="idp-review-card is-resp">
                <div class="idp-review-card-head">
                  责任人评价 · {{ r.displayName ?? r.reviewerName }}
                  <time>{{ fmt(r.submitTime) }}</time>
                </div>
                <ul class="idp-review-items">
                  <li v-for="it in r.items" :key="it.taskId">{{ it.comment }}</li>
                </ul>
              </div>
              <p v-if="!p.selfReview && !p.responsibleReviews?.length" class="idp-empty">
                本区间暂无复盘记录
              </p>
            </div>
          </template>
          <p v-else class="idp-empty">暂无复盘记录（执行中开始出现）</p>
        </el-tab-pane>

        <!-- 归档总览（2026-12-17）：计划结束（状态 4）= 流程归档，四层统一查看 -->
        <el-tab-pane v-if="detail.status === 4" label="归档总览" name="archive">
          <template v-if="archive">
            <!-- 收尾层 -->
            <div class="idp-arch-seal">
              <span class="idp-arch-seal-tag">{{ endTypeName(archive.endType) }}</span>
              <span v-if="archive.endReason" class="idp-arch-seal-reason">{{ archive.endReason }}</span>
              <span class="idp-arch-seal-time">结束时间 {{ fmt(archive.finishTime) }}</span>
              <span class="idp-arch-seal-stat">
                任务 {{ archive.doneCount + archive.doneLateCount }}/{{ archive.doneCount + archive.doneLateCount + archive.overdueCount + archive.openCount }} 完成
                · 复盘 {{ archive.periodReviewed }}/{{ archive.periodTotal }} 次
              </span>
            </div>
            <template v-if="archive.details.length">
              <div class="idp-plan-cols">
                <div v-for="block in archBlocks" :key="block.cat" class="idp-plan-col">
                  <h3 class="idp-plan-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h3>
                  <template v-if="block.items.length">
                    <div v-for="item in block.items" :key="item.itemName" class="idp-plan-group">
                      <h4 class="idp-plan-item-title">{{ item.itemName }}</h4>
                      <div v-for="d in item.rows" :key="d.detailId" class="idp-plan-rowcard" :class="{ 'is-dropped': d.adopted === 0 }">
                        <template v-if="d.adopted !== 0">
                          <p class="idp-plan-rowcard-content">{{ d.content }}</p>
                          <div class="idp-plan-rowcard-meta">
                            <span>衡量标准：{{ d.measure || '—' }}</span>
                            <span>完成时间：{{ d.dueDate || '—' }}</span>
                          </div>
                          <p class="idp-plan-rowcard-owners">
                            责任人：{{ d.owners?.join('、') || '—' }}
                            <span class="idp-plan-rowcard-status" :class="archiveStatusCls(d.finalStatus)">{{ archiveStatusName(d.finalStatus) }}</span>
                            <span v-if="d.finishDate" class="idp-arch-finish-date">完成于 {{ d.finishDate }}</span>
                          </p>
                          <p v-if="d.lastSelfComment" class="idp-arch-comment">本人末次备注：{{ d.lastSelfComment }}</p>
                        </template>
                        <p v-else class="idp-plan-rowcard-dropped">不采用</p>
                      </div>
                    </div>
                  </template>
                  <p v-else class="idp-plan-col-empty">暂无</p>
                </div>
              </div>
            </template>
            <p v-else class="idp-empty">无计划明细（未进入合并环节即结束）</p>
            <!-- 过程层：末次本人总结 + 责任人评价摘录 -->
            <div v-if="archive.lastSelfSummary" class="idp-arch-quote">
              <div class="idp-arch-quote-head">末次本人总结</div>
              <p class="idp-review-content">{{ archive.lastSelfSummary }}</p>
            </div>
            <div v-for="(q, i) in archive.ownerQuotes ?? []" :key="i" class="idp-arch-quote is-resp">
              <div class="idp-arch-quote-head">责任人评价 · {{ q.ownerName }} <time>{{ fmt(q.submitTime) }}</time></div>
              <ul class="idp-review-items">
                <li v-for="(c, j) in q.comments" :key="j">{{ c }}</li>
              </ul>
            </div>
          </template>
          <p v-else class="idp-empty">归档数据加载失败</p>
        </el-tab-pane>

      </el-tabs>
        <div v-if="detailActions.length" class="idp-detail-actions is-flow">
          <el-button
            v-for="a in detailActions" :key="a.label"
            type="primary" @click="a.go()"
          >{{ a.label }}</el-button>
        </div>
      </div>

      <!-- HR 操作条（已结束/作废后只读）。撤回/手动提前结束只从列表页走（2026-12-10/16），详情页不重复给入口 -->
      <div v-if="isHr && detail.status === 5" class="idp-detail-actions">
        <el-button type="primary" plain @click="goRelaunch">
          重新发起
        </el-button>
        <el-button type="danger" plain @click="confirmDelete">
          删除
        </el-button>
      </div>
    </div>

    <!-- D3 手动结束/作废弹窗 -->
    <el-dialog v-model="finishVisible" title="手动提前结束" width="440px">
      <p class="idp-dialog-note">总进度停在实际值，未完成批次任务保持原样；原因必填留痕。</p>
      <el-input v-model="reason" type="textarea" :rows="3" placeholder="结束原因（必填）" />
      <template #footer>
        <el-button @click="finishVisible = false">取消</el-button>
        <el-button type="warning" :loading="acting" @click="doFinish">确认结束</el-button>
      </template>
    </el-dialog>

    <!-- 责任人评价弹窗（复盘记录 tab「评价」按钮；逐任务留言，整条不评=不提交） -->
    <el-dialog v-model="evalVisible" title="任务评价" width="560px">
      <p class="idp-dialog-note">
        {{ evalTarget?.periodStart }} ~ {{ evalTarget?.periodEnd }}
        · 本区间您负责 {{ evalTarget?.evaluableTasks?.length ?? 0 }} 项任务（评价可只填部分）
      </p>
      <div v-for="t in evalTarget?.evaluableTasks ?? []" :key="t.taskId" class="idp-eval-task">
        <div class="idp-eval-task-head">
          <span class="idp-eval-cat">{{ CAT_NAMES[catOf(t.category)] }}</span>
          <b>{{ t.itemName }}</b>
        </div>
        <div class="idp-eval-task-content">{{ t.content }}</div>
        <el-input
          v-model="evalComments[t.taskId]" type="textarea" :rows="2" maxlength="500"
          :placeholder="`评价反馈（可选，如「进展正常」；留空 = 该条不评）`"
        />
      </div>
      <template #footer>
        <el-button @click="evalVisible = false">取消</el-button>
        <el-button type="primary" :loading="evaluating" @click="doEval">提交评价</el-button>
      </template>
    </el-dialog>

    <!-- 区间复盘查看弹窗（「查看」按钮：本人复盘 + 责任人评价，姓名按角色脱敏） -->
    <el-dialog v-model="viewVisible" :title="`区间${viewTarget?.periodNo} 复盘详情`" width="620px">
      <template v-if="viewTarget">
        <p class="idp-dialog-note">{{ viewTarget.periodStart }} ~ {{ viewTarget.periodEnd }} · 任务 {{ viewTarget.taskDone }}/{{ viewTarget.taskTotal }} 完成</p>
        <div v-if="viewTarget.selfReview" class="idp-view-card">
          <div class="idp-view-card-head">
            本人复盘 · {{ viewTarget.selfReview.reviewerName }}
            <time>{{ fmt(viewTarget.selfReview.submitTime) }}</time>
          </div>
          <p v-if="viewTarget.selfReview.content" class="idp-review-content">{{ viewTarget.selfReview.content }}</p>
          <ul class="idp-review-items">
            <li v-for="it in viewTarget.selfReview.items" :key="it.taskId">
              <b>{{ it.result === 1 ? '✓' : '○' }}</b>
              {{ it.comment || (it.result === 1 ? '完成' : '进行中') }}
            </li>
          </ul>
        </div>
        <p v-else class="idp-empty">本人尚未提交复盘</p>
        <div v-for="r in viewTarget.responsibleReviews" :key="r.reviewId" class="idp-view-card is-resp">
          <div class="idp-view-card-head">
            责任人评价 · {{ r.displayName ?? r.reviewerName }}
            <time>{{ fmt(r.submitTime) }}</time>
          </div>
          <ul class="idp-review-items">
            <li v-for="it in r.items" :key="it.taskId">{{ it.comment }}</li>
          </ul>
        </div>
        <p v-if="!viewTarget.responsibleReviews?.length" class="idp-empty">暂无责任人评价</p>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * P2 计划详情（F7）：头部（灯带+基本信息）+ 四 Tab（目标/计划/复盘/进度监控）+ HR 操作。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpProgressMonitor from '@/components/idp/IdpProgressMonitor.vue'
import { deleteIdpPlan, finishIdpPlan, getIdpArchive, getIdpPlan, getIdpReviews, submitIdpResponsibleReview } from '@/api/idp'
import type { IdpArchiveView, IdpDetailRow, IdpPeriodReviews, IdpPlanDetail, IdpReviewsView } from '@/types/idp'
import { useUserStore } from '@/stores/user'

const CAT_NAMES: Record<string, string> = {
  A: '在岗历练',
  B: '他人辅导',
  C: '课堂学习',
}

const TASK_STATUS: Record<number, { name: string; cls: string }> = {
  0: { name: '进行中', cls: 'is-blue' },
  1: { name: '已完成', cls: 'is-green' },
  2: { name: '已逾期', cls: 'is-orange' },
  3: { name: '逾期完成', cls: 'is-ink' },
}

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const isHr = computed(() => userStore.isAdmin)

const planId = computed(() => Number(route.params.id))
const loading = ref(false)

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
const detailActions = computed(() => {
  const d = detail.value
  if (!d) return []
  const actions: { label: string; go: () => void }[] = []
  const to = (path: string) => router.push(`${path}?bare=1`)
  if (isLeader.value && d.status === 0) actions.push({ label: '填写第一部分', go: () => to(`/idp/plans/${d.id}/part1`) })
  if (isLeader.value || isSelf.value) {
    if (d.status === 1) actions.push({ label: '去填写', go: () => to(`/idp/plans/${d.id}/fill`) })
  }
  if (isLeader.value && d.status === 2) actions.push({ label: '去合并', go: () => to(`/idp/plans/${d.id}/merge`) })
  if (isSelf.value && d.status === 3) actions.push({ label: '去复盘', go: () => goReviewFill() })
  return actions
})

const detail = ref<IdpPlanDetail | null>(null)
const reviews = ref<IdpReviewsView | null>(null)
/** 归档总览（2026-12-17）：计划结束（状态 4）才有，四层一次读出 */
const archive = ref<IdpArchiveView | null>(null)
// 脱敏口径（2026-12-15）：?bare=1 =「我的发展」链路进来 → 本人视角责任人脱敏；
// 菜单「人才发展」直接进（无 bare）→ 本人看真名。URL 上的 bare 只用于布局，这里作为入口信号复用
const maskSelf = route.query.bare === '1'
// tab 记忆：初始读 ?tab=，切换时 replace 回写——返回时落在离开前的 tab。
// 状态 4（已结束）默认落在归档总览 tab——归档=流程归档的统一查看入口
const DETAIL_TABS = ['logs', 'plan', 'reviews', 'archive']
const tab = ref(DETAIL_TABS.includes(String(route.query.tab))
  ? String(route.query.tab)
  : (Number(route.query.tab) === 4 ? 'archive' : 'logs'))
watch(tab, (v) => {
  if (String(route.query.tab) !== v) router.replace({ query: { ...route.query, tab: v } })
})

const finishVisible = ref(false)
const reason = ref('')
const acting = ref(false)

/** 评价/查看弹窗（复盘记录 tab 的区间行按钮） */
const evalVisible = ref(false)
const evalTarget = ref<IdpPeriodReviews | null>(null)
const evalComments = ref<Record<number, string>>({})
const evaluating = ref(false)
const viewVisible = ref(false)
const viewTarget = ref<IdpPeriodReviews | null>(null)

/** 评价弹窗逐条提交：只提留言非空的（整条不评=不调接口，与「待我评价」页同约定） */
const doEval = async () => {
  if (!evalTarget.value) return
  const items = (evalTarget.value.evaluableTasks ?? [])
    .filter((t) => (evalComments.value[t.taskId] ?? '').trim())
    .map((t) => ({ taskId: t.taskId, comment: evalComments.value[t.taskId].trim() }))
  if (!items.length) {
    ElMessage.warning('至少填写一条评价反馈；整条不评请直接关闭')
    return
  }
  evaluating.value = true
  try {
    await submitIdpResponsibleReview({ planId: planId.value, periodId: evalTarget.value.periodId, items })
    ElMessage.success('评价已提交')
    evalVisible.value = false
    reviews.value = await getIdpReviews(planId.value, maskSelf)
  } finally {
    evaluating.value = false
  }
}

const openEval = (p: IdpPeriodReviews) => {
  evalTarget.value = p
  evalComments.value = {}
  evalVisible.value = true
}

const openView = (p: IdpPeriodReviews) => {
  viewTarget.value = p
  viewVisible.value = true
}

/** 未复盘区间点「复盘」：去填写页（任意未复盘区间均可，页内自身会再判权限与状态）；bare 链路原样带回 */
const goReviewFill = (periodId?: number) =>
  router.push(periodId
    ? `/idp/reviews/${planId.value}?periodId=${periodId}${maskSelf ? '&bare=1' : ''}`
    : `/idp/reviews/${planId.value}${maskSelf ? '?bare=1' : ''}`)

/** category 数字 → A/B/C 大类字母（1 在岗历练 / 2 他人辅导 / 3 课堂学习） */
const catOf = (c?: number) => ({ 1: 'A', 2: 'B', 3: 'C' })[c ?? 1] ?? 'A'

const load = async () => {
  loading.value = true
  try {
    detail.value = await getIdpPlan(planId.value)
    if (detail.value.status >= 3) {
      try {
        reviews.value = await getIdpReviews(planId.value, maskSelf)
      } catch {
        reviews.value = null
      }
    }
    if (detail.value.status === 4) {
      try {
        archive.value = await getIdpArchive(planId.value)
      } catch {
        archive.value = null
      }
    }
    // 已结束计划且 URL 没点名 tab → 默认落在归档总览（归档=统一查看入口）
    if (detail.value.status === 4 && !route.query.tab) {
      tab.value = 'archive'
    }
  } finally {
    loading.value = false
  }
}

watch(planId, () => {
  if (planId.value) load()
})
load()

/** 明细分三层：大类（A/B/C 三列恒定，空类也保留列位）→ 能力项 → 内容行（与填写页/合并页同构） */
const catBlocks = computed(() => {
  const CAT_OF: Record<number, string> = { 1: 'A', 2: 'B', 3: 'C' }
  const blocks: { cat: string; items: { itemName: string; rows: IdpDetailRow[] }[] }[] = (
    ['A', 'B', 'C'] as const
  ).map((cat) => ({ cat, items: [] }))
  const indexOf = new Map(blocks.map((b) => [b.cat, blocks.indexOf(b)]))
  for (const d of detail.value?.details ?? []) {
    const cat = CAT_OF[Number(d.category)] ?? 'A'
    const block = blocks[indexOf.get(cat)!]
    const key = d.itemName || '未命名'
    let item = block.items.find((i) => i.itemName === key)
    if (!item) {
      item = { itemName: key, rows: [] }
      block.items.push(item)
    }
    item.rows.push(d)
  }
  return blocks
})

/** 归档明细按大类分三层（与「发展计划」tab 同构，数据源换成归档接口） */
const archBlocks = computed(() => {
  const CAT_OF: Record<number, string> = { 1: 'A', 2: 'B', 3: 'C' }
  const blocks: { cat: string; items: { itemName: string; rows: NonNullable<IdpArchiveView['details']> }[] }[] = (
    ['A', 'B', 'C'] as const
  ).map((cat) => ({ cat, items: [] }))
  const indexOf = new Map(blocks.map((b) => [b.cat, blocks.indexOf(b)]))
  for (const d of archive.value?.details ?? []) {
    const cat = CAT_OF[Number(d.category)] ?? 'A'
    const block = blocks[indexOf.get(cat)!]
    const key = d.itemName || '未命名'
    let item = block.items.find((i) => i.itemName === key)
    if (!item) {
      item = { itemName: key, rows: [] }
      block.items.push(item)
    }
    item.rows.push(d)
  }
  return blocks
})

const detailStatusName = (s?: number) => TASK_STATUS[s ?? 0]?.name ?? '—'
const detailStatusCls = (s?: number) => TASK_STATUS[s ?? 0]?.cls ?? 'is-blue'

/** 归档收尾层：结束方式文案（1 周期到 / 2 提前完成 / 3 手动 / 4 离职终止） */
const END_TYPE_NAMES: Record<number, string> = {
  1: '周期走完',
  2: '提前完成',
  3: '手动结束',
  4: '离职终止',
}
const endTypeName = (t?: number) => (t ? END_TYPE_NAMES[t] ?? `方式${t}` : '—')

/** 归档明细最终状态徽标（未采用行无结果，显示「—」） */
const archiveStatusName = (s?: number | null) => (s == null ? '—' : detailStatusName(s))
const archiveStatusCls = (s?: number | null) => (s == null ? 'st-off' : detailStatusCls(s))

/** 区间状态（两态模型 sql/82）：0 未复盘 / 1 已复盘；逾期未复盘的未提交区间读侧实时算 */
const periodStatusName = (p: { status: number; overdue?: number }) =>
  p.status === 1 ? '已复盘' : p.overdue === 1 ? '逾期未复盘' : '未复盘'
const periodStatusCls = (p: { status: number; overdue?: number }) =>
  p.status === 1 ? 'st-green' : p.overdue === 1 ? 'st-orange' : 'st-off'

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')



const doFinish = async () => {
  if (!reason.value.trim()) {
    ElMessage.warning('请填写结束原因')
    return
  }
  acting.value = true
  try {
    await finishIdpPlan(planId.value, reason.value.trim())
    finishVisible.value = false
    ElMessage.success('计划已结束')
    load()
  } finally {
    acting.value = false
  }
}

/** 已作废 → 跳列表页点同款「重新发起」入口（预填由列表页接口 11 取） */
const goRelaunch = () => {
  router.push({ path: '/idp/plans', query: { relaunch: String(planId.value) } })
}

/** 已作废 → 彻底删除（真删，不可恢复）；删掉后跳回列表 */
const confirmDelete = () => {
  ElMessageBox.confirm(
    `确定删除已作废的计划「${detail.value?.planName ?? ''}」吗？双方已填的全部内容（含复盘、评价、填写记录）将一并删除，删除后不可恢复。`,
    '删除计划',
    { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
  )
    .then(async () => {
      await deleteIdpPlan(planId.value)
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
.idp-section-title {
  font-size: 15px;
  font-weight: 500;
  margin: 14px 0 8px;
}
.idp-goal-list {
  margin: 0 0 6px;
  padding-left: 22px;
  color: var(--color-text, #1d2129);
  font-size: 14px;
  line-height: 1.9;
}
/* 发展计划：三列布局，每列一个大类，列内能力项分节 + 行卡片 */
.idp-plan-cols {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 14px;
  align-items: start;
}
.idp-plan-col {
  background: #fff;
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 8px;
  padding: 14px 16px;
}
.idp-plan-cat-title {
  font-size: 15px;
  font-weight: 600;
  margin: 0 0 10px;
  padding-left: 8px;
  border-left: 3px solid var(--color-primary, #2563eb);
}
.idp-plan-col-empty {
  margin: 4px 0;
  font-size: 13px;
  color: var(--color-text-muted, #86909c);
}
.idp-plan-group {
  margin-bottom: 12px;
}
.idp-plan-group:last-child {
  margin-bottom: 0;
}
.idp-plan-item-title {
  font-size: 13px;
  font-weight: 500;
  margin: 0 0 6px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-plan-rowcard {
  background: var(--color-bg, #f5f7fa);
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 6px;
  padding: 8px 10px;
  margin-bottom: 6px;
}
.idp-plan-rowcard:last-child {
  margin-bottom: 0;
}
.idp-plan-rowcard-content {
  margin: 0 0 4px;
  font-size: 13px;
  line-height: 1.55;
  color: var(--color-text, #1d2129);
  word-break: break-word;
}
.idp-plan-rowcard-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 2px 12px;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  margin-bottom: 3px;
}
.idp-plan-rowcard-owners {
  margin: 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-plan-rowcard-status {
  margin-left: 8px;
}
/* 行状态色（与进度监控一致） */
.idp-plan-rowcard-status.is-blue { color: var(--color-primary, #2563eb); }
.idp-plan-rowcard-status.is-green { color: var(--color-success, #00b42a); }
.idp-plan-rowcard-status.is-orange { color: var(--color-warning, #ff7d00); }
.idp-plan-rowcard-status.is-ink { color: var(--color-text, #1d2129); }
/* 未采用行：置灰虚线占位，只显「不采用」 */
.idp-plan-rowcard.is-dropped {
  border-style: dashed;
  opacity: 0.65;
}
.idp-plan-rowcard-dropped {
  margin: 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  letter-spacing: 1px;
}
/* 窄屏降级单列 */
@media (max-width: 1000px) {
  .idp-plan-cols {
    grid-template-columns: 1fr;
  }
}
.idp-review-block {
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 12px 16px;
  margin-bottom: 12px;
}
.idp-review-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.idp-review-dates {
  color: var(--color-text-secondary, #4e5969);
  font-size: 13px;
}
.idp-review-stat {
  margin-left: auto;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-review-actions {
  flex-shrink: 0;
  white-space: nowrap;
}
.idp-review-actions .el-button + .el-button {
  margin-left: 2px;
}

/* 评价弹窗任务块 */
.idp-eval-task {
  margin-bottom: 12px;
}
.idp-eval-task-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.idp-eval-cat {
  font-size: 12px;
  color: var(--color-primary, #2563eb);
}
.idp-eval-task-content {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 4px 0 6px;
}

/* 查看弹窗卡片 */
.idp-view-card {
  margin-bottom: 10px;
  padding: 10px 12px;
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
}
.idp-view-card.is-resp {
  background: var(--color-primary-light, #eff4ff);
}
.idp-view-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  color: var(--color-text, #1d2129);
}
.idp-review-card {
  margin-top: 10px;
  padding: 10px 12px;
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
}
.idp-review-card.is-resp {
  background: var(--color-primary-light, #eff4ff);
}
.idp-review-card-head {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-review-card-head time {
  font-weight: 400;
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
}
.idp-review-content {
  margin: 6px 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: pre-wrap;
}
.idp-review-items {
  margin: 6px 0 0;
  padding-left: 18px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-review-items li {
  margin-bottom: 2px;
}
.idp-empty {
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
  padding: 6px 0;
}
.st-off {
  color: var(--color-text-muted, #86909c);
}
.st-blue {
  color: #1d4ed8;
}
.st-green {
  color: #008c1e;
}
.st-orange {
  color: #d25f00;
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
/* 归档总览（2026-12-17） */
.idp-arch-seal {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 14px;
  margin-bottom: 14px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-bg-secondary, #f7f8fa);
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-arch-seal-tag {
  font-weight: 600;
  color: var(--color-text, #1d2129);
}
.idp-arch-seal-reason {
  color: var(--color-text-muted, #86909c);
}
.idp-arch-seal-stat {
  margin-left: auto;
  color: var(--color-text-muted, #86909c);
}
.idp-arch-finish-date {
  margin-left: 6px;
  color: var(--color-text-muted, #86909c);
}
.idp-arch-comment {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-arch-quote {
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 12px 16px;
  margin-bottom: 12px;
}
.idp-arch-quote.is-resp {
  border-left: 3px solid var(--color-primary-light, #94bfff);
}
.idp-arch-quote-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  font-weight: 500;
  font-size: 13px;
  color: var(--color-text, #1d2129);
  margin-bottom: 6px;
}
.idp-arch-quote-head time {
  font-weight: 400;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
</style>
