<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <button class="m-back" aria-label="返回" @click="router.back()">‹</button>
      <div class="m-idp-head-main">
        <h1>对比合并</h1>
        <p class="m-idp-sub">
          {{ planTitle }} · 本人提交于 {{ fmt(view?.selfSubmitTime) }} ·
          上级提交于 {{ fmt(view?.leaderSubmitTime) }}
        </p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else-if="view">
      <p class="m-idp-tip">
        共 {{ flatRows.length }} 行 · 不采用 {{ droppedCount }} 行。
        行保留可随时恢复，不采用的不进正式计划。
      </p>

      <!-- 大类分节（与进度监控/填写页同构）：A 在岗历练 / B 他人辅导 / C 课堂学习 -->
      <div v-for="block in catBlocks" :key="block.cat" class="m-merge-cat-block">
        <h6 class="m-merge-cat-title">{{ catName(block.cat) }} ({{ block.cat }})</h6>

        <div v-for="group in block.items" :key="group.itemName" class="m-merge-group">
          <p class="m-merge-group-title">{{ group.itemName }}</p>

          <div v-for="row in group.rows" :key="row.key" class="m-idp-card" :class="{ 'is-dropped': row.dropped }">
            <!-- 本人稿（浅蓝段，对齐进度监控双方填写） -->
            <div class="m-merge-side is-self">
              <p class="m-merge-side-label">
                本人稿<template v-if="view?.selfSubmitTime"> · {{ fmt(view.selfSubmitTime) }}</template>
              </p>
              <template v-if="row.self">
                <div class="m-merge-rowcard">
                  <div class="m-merge-field">
                    <p class="m-merge-field-label">具体行动/学习内容</p>
                    <!-- 样式对齐终稿：一条一个只读输入框（2026-12-19 用户定）；每条前带序号 -->
                    <div v-for="(line, li) in contentLines(row.self.content)" :key="li"
                         class="m-merge-view-content-line">
                      <span v-if="splitLines(row.self.content).length" class="m-merge-content-no">
                        {{ li + 1 }}.
                      </span>
                      <div class="m-idp-native-textarea m-merge-readonly">{{ line }}</div>
                    </div>
                  </div>
                  <div class="m-merge-field">
                    <p class="m-merge-field-label">衡量标准</p>
                    <p class="m-merge-rowcard-content">{{ row.self.measure || '—' }}</p>
                  </div>
                  <div class="m-merge-field">
                    <p class="m-merge-field-label">责任人</p>
                    <p class="m-merge-rowcard-owners">{{ row.self.owners?.map(o => o.name).join('、') || '—' }}</p>
                  </div>
                  <div class="m-merge-field">
                    <p class="m-merge-field-label">计划完成时间</p>
                    <p class="m-merge-rowcard-content">{{ row.self.dueDate || '—' }}</p>
                  </div>
                </div>
                <div v-if="!row.dropped" class="m-merge-adopt-wrap">
                  <button class="m-merge-adopt" @click="adoptSelf(row)">采用本人</button>
                </div>
              </template>
              <p v-else class="m-merge-none">未填写</p>
            </div>

            <!-- 上级稿（浅绿段） -->
            <div class="m-merge-side is-leader">
              <p class="m-merge-side-label">
                上级稿<template v-if="view?.leaderSubmitTime"> · {{ fmt(view.leaderSubmitTime) }}</template>
              </p>
              <template v-if="row.leader">
                <div class="m-merge-rowcard">
                  <div class="m-merge-field">
                    <p class="m-merge-field-label">具体行动/学习内容</p>
                    <!-- 样式对齐终稿：一条一个只读输入框（2026-12-19 用户定）；每条前带序号 -->
                    <div v-for="(line, li) in contentLines(row.leader.content)" :key="li"
                         class="m-merge-view-content-line">
                      <span v-if="splitLines(row.leader.content).length" class="m-merge-content-no">
                        {{ li + 1 }}.
                      </span>
                      <div class="m-idp-native-textarea m-merge-readonly">{{ line }}</div>
                    </div>
                  </div>
                  <div class="m-merge-field">
                    <p class="m-merge-field-label">衡量标准</p>
                    <p class="m-merge-rowcard-content">{{ row.leader.measure || '—' }}</p>
                  </div>
                  <div class="m-merge-field">
                    <p class="m-merge-field-label">责任人</p>
                    <p class="m-merge-rowcard-owners">{{ row.leader.owners?.map(o => o.name).join('、') || '—' }}</p>
                  </div>
                  <div class="m-merge-field">
                    <p class="m-merge-field-label">计划完成时间</p>
                    <p class="m-merge-rowcard-content">{{ row.leader.dueDate || '—' }}</p>
                  </div>
                </div>
                <div v-if="!row.dropped" class="m-merge-adopt-wrap">
                  <button class="m-merge-adopt" @click="adoptLeader(row)">采用上级</button>
                </div>
              </template>
              <p v-else class="m-merge-none">未填写</p>
            </div>

            <!-- 终稿（淡褐底 = 进度监控「合并后」段；唯一可编辑；
                 不采用 = 内容置空 + 整段置灰禁用，DOM 常驻不卸载） -->
            <div class="m-merge-side is-final" :class="{ 'is-off': row.dropped }">
              <p class="m-merge-side-label">终稿</p>
              <p class="m-merge-field-label">具体行动/学习内容 <span class="m-merge-req">至少 1 条</span></p>
              <div v-for="(_, li) in row.finalContents" :key="li" class="m-merge-content-line">
                <span class="m-merge-content-no">{{ li + 1 }}.</span>
                <textarea v-model="row.finalContents[li]" class="m-idp-native-textarea" v-autosize="4"
                          rows="1" maxlength="500"
                          placeholder="一条填一件事" :disabled="row.dropped" />
                <button v-if="row.finalContents.length > 1 && !row.dropped" class="m-merge-del-line"
                        @click="removeFinalContent(row, li)">删除</button>
              </div>
              <button v-if="!row.dropped" class="m-merge-add-line" @click="addFinalContent(row)">+ 添加明细</button>
              <p class="m-merge-field-label">衡量标准</p>
              <textarea v-model="row.finalMeasure" class="m-idp-native-textarea" v-autosize="4"
                        rows="1" maxlength="200"
                        placeholder="衡量标准（必填）" :disabled="row.dropped" />
              <p class="m-merge-field-label">责任人</p>
              <div class="m-merge-owners" :class="{ 'is-off': row.dropped }">
                <IdpOwnerSearch v-model="row.finalOwners" :disabled="row.dropped" />
              </div>
              <p class="m-merge-field-label">计划完成时间</p>
              <input v-model="row.finalDueDate" class="m-idp-native-input m-merge-due" type="date" placeholder="选择日期"
                     :disabled="row.dropped"
                     :min="view?.periodStart" :max="view?.periodEnd" />
              <p v-if="row.dropped" class="m-merge-dropped-note">不采用——终稿不含此行，两份稿记录保留</p>
            </div>
            <div class="m-merge-row-actions">
              <button v-if="!row.dropped" class="m-merge-drop" @click="toggleDrop(row)">不采用</button>
              <button v-else class="m-merge-restore" @click="toggleDrop(row)">恢复采用</button>
            </div>
          </div>
        </div>
      </div>

      <div v-if="!flatRows.length" class="m-idp-empty">双方均未填写明细。</div>

      <button class="m-idp-action is-secondary" :disabled="acting" @click="rejectVisible = true">退回重填</button>
      <button class="m-idp-action is-primary" :disabled="submitting" @click="submitMerge">
        {{ submitting ? '合并中…' : '合并生效' }}
      </button>

      <!-- 驳回理由（原生弹层，04 §五不用桌面组件弹窗） -->
      <div v-if="rejectVisible" class="m-merge-sheet" @click.self="rejectVisible = false">
        <div class="m-merge-sheet-body">
          <p class="m-merge-sheet-title">驳回重填</p>
          <p class="m-merge-sheet-note">驳回后计划回「双方填写中」，双方在原草稿基础上重填。</p>
          <textarea v-model="rejectReason" class="m-idp-native-textarea" rows="3" maxlength="200"
                    placeholder="驳回理由（必填）" />
          <button class="m-idp-action is-primary" :disabled="acting" @click="doReject">确认驳回</button>
          <button class="m-idp-action" @click="rejectVisible = false">取消</button>
        </div>
      </div>
    </template>

    <div v-else class="m-idp-empty">当前没有可合并的计划。</div>
  </div>
</template>

<script setup lang="ts">
/**
 * M4 对比合并（移动版，上级页面）：能力项×类别一块卡片，本人稿/上级稿纵向堆叠，
 * 终稿原生输入可编辑；「不采用」只摘出终稿（行保留可恢复，留痕到合并 log），
 * 与 PC 版 IdpMerge 同口径。原生 input/textarea + 底部弹层（04 §五）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import IdpOwnerSearch, { type IdpOwnerPicked } from '@/components/idp/IdpOwnerSearch.vue'
import { getIdpMergeView, mergeIdpPlan, rejectIdpPlan } from '@/api/idp'
import { vAutosize } from '@/utils/autosizeTextarea'
import type { IdpDraftItemRow, IdpMergeView } from '@/types/idp'

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.id))

const CAT_NAMES: Record<number, string> = { 1: '在岗历练', 2: '他人辅导', 3: '课堂学习' }
const catName = (c: number) => CAT_NAMES[c] ?? ''

interface FinalRow {
  key: number
  itemName: string
  category: 1 | 2 | 3
  itemId: number
  self: IdpDraftItemRow | null
  leader: IdpDraftItemRow | null
  /** 不采用：行保留展示（两份稿留痕），终稿不进正式计划 */
  dropped: boolean
  /** 终稿具体行动/学习内容（一对多，至少 1 条非空；提交时换行拼接存后端 content） */
  finalContents: string[]
  finalMeasure: string
  finalDueDate?: string
  finalOwners: IdpOwnerPicked[]
}

interface RowGroup {
  itemName: string
  rows: FinalRow[]
}

/** 大类分节：A/B/C → 能力项 → 行（与填写页/进度监控同构） */
interface CatBlock {
  cat: 1 | 2 | 3
  items: RowGroup[]
}

const loading = ref(true)
const view = ref<IdpMergeView | null>(null)

/** 页头（2026-12-16 体验补）：计划名 · 培养对象 · 周期 */
const planTitle = computed(() => {
  const d = view.value
  if (!d) return ''
  const parts: string[] = []
  if (d.planName) parts.push(d.planName)
  if (d.resourceName) parts.push(`培养对象 ${d.resourceName}`)
  const period = d.periodStart && d.periodEnd ? `${d.periodStart}~${d.periodEnd}` : ''
  if (period) parts.push(period)
  return parts.join(' · ')
})
const catBlocks = ref<CatBlock[]>([])
const rejectVisible = ref(false)
const rejectReason = ref('')
const submitting = ref(false)
const acting = ref(false)
let keySeq = 1

const toOwners = (it?: IdpDraftItemRow): IdpOwnerPicked[] =>
  (it?.owners ?? []).map(o => ({ resourceId: o.resourceId, name: o.name }))

/** content 换行拆成多条明细（与填写页同口径） */
const splitLines = (content?: string): string[] =>
  (content ?? '').split('\n').map(s => s.trim()).filter(Boolean)

/** 只读稿明细行展示：有行就逐行，没有行显示占位「—」 */
const contentLines = (content?: string): string[] => {
  const lines = splitLines(content)
  return lines.length ? lines : ['—']
}

const toContents = (content?: string): string[] => {
  const lines = splitLines(content)
  return lines.length ? lines : ['']
}

const addFinalContent = (row: FinalRow) => {
  row.finalContents.push('')
}
const removeFinalContent = (row: FinalRow, index: number) => {
  if (row.finalContents.length <= 1) return
  row.finalContents.splice(index, 1)
}

/** 两份草稿按（能力项, 类别）聚合；同格内多行按序配对（与 PC build 同逻辑） */
const build = (v: IdpMergeView) => {
  const byKey = new Map<string, { self: IdpDraftItemRow[]; leader: IdpDraftItemRow[] }>()
  const push = (side: 'self' | 'leader', it: IdpDraftItemRow) => {
    const k = `${it.itemName}|${it.category}`
    const cell = byKey.get(k) ?? { self: [], leader: [] }
    cell[side].push(it)
    byKey.set(k, cell)
  }
  for (const it of v.selfItems) push('self', it)
  for (const it of v.leaderItems) push('leader', it)

  // 排序跟随第一部分的能力项顺序
  const orderOf = new Map<number, number>()
  v.planItems?.forEach((p, i) => orderOf.set(p.itemId, i))
  const orderName = (itemName: string) =>
    orderOf.get(v.planItems?.find(p => p.itemName === itemName)?.itemId ?? -1) ?? 1e9

  const groups: (RowGroup & { category: 1 | 2 | 3 })[] = []
  for (const [k, cell] of byKey) {
    const [itemName, catStr] = k.split('|')
    const category = Number(catStr) as 1 | 2 | 3
    const max = Math.max(cell.self.length, cell.leader.length)
    const rows: FinalRow[] = []
    for (let i = 0; i < max; i++) {
      const self = cell.self[i] ?? null
      const leader = cell.leader[i] ?? null
      // 仅一方填的行终稿自动带入该方内容（§3.1）
      const base = self && leader ? null : (self ?? leader)
      rows.push({
        key: keySeq++,
        itemName: itemName!,
        category,
        itemId: (self ?? leader)!.itemId,
        self,
        leader,
        dropped: false,
        finalContents: toContents(base?.content),
        finalMeasure: base?.measure ?? '',
        finalDueDate: base?.dueDate,
        finalOwners: toOwners(base ?? undefined),
      })
    }
    groups.push({ itemName: itemName!, rows, category })
  }

  catBlocks.value = ([1, 2, 3] as const)
    .map(cat => ({
      cat,
      items: groups
        .filter(g => g.category === cat)
        .sort((a, b) => orderName(a.itemName) - orderName(b.itemName))
        .map(({ itemName, rows }) => ({ itemName, rows })),
    }))
    .filter(b => b.items.length)
}

const flatRows = computed(() => catBlocks.value.flatMap(b => b.items.flatMap(g => g.rows)))
const droppedCount = computed(() => flatRows.value.filter(r => r.dropped).length)
const adoptedRows = computed(() => flatRows.value.filter(r => !r.dropped))

const adoptSelf = (row: FinalRow) => {
  if (!row.self) return
  row.finalContents = toContents(row.self.content)
  row.finalMeasure = row.self.measure
  row.finalDueDate = row.self.dueDate
  row.finalOwners = toOwners(row.self)
}

const adoptLeader = (row: FinalRow) => {
  if (!row.leader) return
  row.finalContents = toContents(row.leader.content)
  row.finalMeasure = row.leader.measure
  row.finalDueDate = row.leader.dueDate
  row.finalOwners = toOwners(row.leader)
}

/**
 * 不采用：行保留（两份稿留痕可见），终稿内容置空 + 置灰禁用（DOM 常驻不卸载），
 * 提交时不进正式计划；恢复采用后输入框回到可编辑态，内容需重新填或重新采用。
 */
const toggleDrop = (row: FinalRow) => {
  row.dropped = !row.dropped
  if (row.dropped) {
    row.finalContents = ['']
    row.finalMeasure = ''
    row.finalDueDate = undefined
    row.finalOwners = []
  }
}

const load = async () => {
  loading.value = true
  try {
    const v = await getIdpMergeView(planId.value)
    view.value = v
    build(v)
  } catch {
    view.value = null
  } finally {
    loading.value = false
  }
}

onMounted(load)

const doReject = async () => {
  if (!rejectReason.value.trim()) {
    ElMessage.warning('请填写驳回理由')
    return
  }
  acting.value = true
  try {
    await rejectIdpPlan(planId.value, rejectReason.value.trim())
    rejectVisible.value = false
    ElMessage.success('已驳回，双方可重新填写')
    // 提交后统一回「我的发展」（待办所在地），用户定稿 2026-12-18
    router.replace('/m/idp/my')
  } finally {
    acting.value = false
  }
}

const submitMerge = async () => {
  // 不采用的行不进正式计划（行仍保留在页面上作记录）
  const flat = adoptedRows.value
  if (!flat.length) {
    ElMessage.warning('不采用全部行则终稿为空，无法合并生效')
    return
  }
  for (const r of flat) {
    if (!r.finalContents.some(c => c.trim()) || !r.finalMeasure.trim() || !r.finalDueDate || !r.finalOwners.length) {
      ElMessage.warning(`「${r.itemName}」终稿有缺格（内容/衡量/时间/责任人）`)
      return
    }
  }
  submitting.value = true
  try {
    // 未采用行的留痕数据：itemName+类别即足够
    const dropped = flatRows.value.filter(r => r.dropped).map(r => ({
      itemId: r.itemId,
      itemName: r.itemName,
      category: r.category,
      content: '',
      measure: '',
      dueDate: '1970-01-01',
      ownerIds: [],
    }))
    await mergeIdpPlan(planId.value, {
      items: flat.map(r => ({
        itemId: r.itemId,
        itemName: r.itemName,
        category: r.category,
        // 一对多明细拼成一段多行文本（与填写页提交同口径）
        content: r.finalContents.map(c => c.trim()).filter(Boolean).join('\n'),
        measure: r.finalMeasure.trim(),
        dueDate: r.finalDueDate!,
        ownerIds: r.finalOwners.map(o => o.resourceId),
      })),
      droppedItems: dropped.length ? dropped : undefined,
    })
    ElMessage.success('合并完成，计划已生效')
    // 提交后统一回「我的发展」（待办所在地），用户定稿 2026-12-18
    router.replace('/m/idp/my')
  } finally {
    submitting.value = false
  }
}

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '—')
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
.m-idp-head-main {
  flex: 1;
}
.m-idp-header h1 {
  font-size: 18px;
  font-weight: 600;
  margin: 0;
}
.m-idp-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-loading,
.m-idp-empty {
  text-align: center;
  padding: 40px 0;
  color: var(--color-text-muted, #86909c);
}
.m-idp-tip {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  margin: 0 0 10px;
}
.m-idp-card {
  background: var(--color-card, #fff);
  border-radius: 10px;
  padding: 14px;
  margin-bottom: 10px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
.m-idp-card.is-dropped {
  opacity: 0.62;
}
/* 大类分节：与进度监控/填写页同构的 A/B/C 小节标题 */
.m-merge-cat-block {
  margin-bottom: 14px;
}
.m-merge-cat-title {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
}
.m-merge-group {
  margin-bottom: 12px;
}
.m-merge-group-title {
  margin: 0 0 8px;
  font-size: 12px;
  font-weight: 500;
  color: var(--color-text-secondary, #4e5969);
}
/* 两份稿+终稿纵向堆叠：三段底色对齐进度监控（本人浅蓝 / 上级浅绿 / 终稿淡褐） */
.m-merge-side {
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 6px;
  padding: 8px 10px;
  margin-bottom: 8px;
  background: #fff;
}
.m-merge-side.is-self {
  background: #f0f6ff;
  border-color: #d9e2f2;
}
.m-merge-side.is-self .m-merge-side-label {
  color: var(--color-primary, #2563eb);
}
.m-merge-side.is-self .m-merge-rowcard {
  background: rgba(255, 255, 255, 0.8);
  border-color: #d9e2f2;
}
.m-merge-side.is-leader {
  background: #f0faf3;
  border-color: #d6ecd9;
}
.m-merge-side.is-leader .m-merge-side-label {
  color: #2e9e5b;
}
.m-merge-side.is-leader .m-merge-rowcard {
  background: rgba(255, 255, 255, 0.8);
  border-color: #d6ecd9;
}
/* 终稿段：沿用 PC 合并列的淡褐点纹底色，标识「最终生效」 */
.m-merge-side.is-final {
  background:
    radial-gradient(circle at 1px 1px, rgba(146, 118, 74, 0.10) 1px, transparent 1.3px) 0 0 / 9px 9px,
    linear-gradient(180deg, #f7f1e4 0%, #f2e9d9 55%, #f8f3ea 100%);
  border-color: #e2d5bd;
}
.m-merge-side.is-final .m-merge-side-label {
  color: #a0793f;
}
.m-merge-side.is-final.is-off {
  background: var(--color-bg, #fafbfc);
  border-style: dashed;
  opacity: 0.72;
}
.m-merge-side.is-final.is-off .m-merge-side-label {
  color: var(--color-text-muted, #86909c);
}
.m-merge-side.is-final .m-idp-native-textarea,
.m-merge-side.is-final .m-idp-native-input {
  background: rgba(255, 255, 255, 0.85);
  border-color: #e2d5bd;
}
/* 不采用行：输入框禁用态置灰（原生 disabled + 罩一层降透明度） */
.m-merge-side.is-final.is-off .m-idp-native-textarea,
.m-merge-side.is-final.is-off .m-idp-native-input {
  background: var(--color-bg, #f2f3f5);
  border-color: var(--color-border, #e5e6eb);
  color: var(--color-text-muted, #86909c);
}
.m-merge-side-label {
  margin: 0 0 4px;
  font-size: 11px;
  font-weight: 600;
  color: var(--color-text-secondary, #4e5969);
}
/* 段内记录卡（同进度监控 idp-nd-rowcard）：白底小卡 */
.m-merge-rowcard {
  background: rgba(255, 255, 255, 0.8);
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 6px;
  padding: 8px 10px;
  margin-bottom: 6px;
}
.m-merge-rowcard:last-of-type {
  margin-bottom: 0;
}
/* 属性段（2026-12-19 用户定）：每个属性带 label */
.m-merge-field {
  margin-bottom: 6px;
}
.m-merge-field:last-child {
  margin-bottom: 0;
}
.m-merge-field-label {
  margin: 6px 0 3px;
  font-size: 11px;
  font-weight: 600;
  color: var(--color-text-secondary, #4e5969);
}
.m-merge-rowcard .m-merge-field-label {
  margin-top: 0;
}
.m-merge-req {
  color: var(--color-danger, #f53f3f);
  font-weight: 400;
  margin-left: 4px;
}
.m-merge-rowcard-content {
  margin: 0 0 4px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--color-text, #1d2129);
  white-space: pre-wrap;
  word-break: break-word;
}
.m-merge-rowcard-owners {
  margin: 0;
  font-size: 12px;
  color: var(--color-text, #1d2129);
}
/* 只读稿「具体行动/学习内容」：与终稿 textarea 同款外观，拼成只读框（非输入控件） */
.m-merge-view-content-line {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-bottom: 6px;
}
.m-merge-view-content-line:last-child {
  margin-bottom: 0;
}
.m-merge-view-content-line .m-merge-readonly {
  flex: 1;
  min-width: 0;
}
.m-merge-readonly {
  min-height: 0;
  resize: none;
  white-space: pre-wrap;
  word-break: break-word;
}
/* 序号：每条内容输入框前（2026-12-19），与输入框顶部对齐 */
.m-merge-content-no {
  flex-shrink: 0;
  min-width: 16px;
  padding-top: 10px;
  font-size: 13px;
  line-height: 1.4;
  color: var(--color-text-secondary, #4e5969);
  text-align: right;
  white-space: nowrap;
}
/* 终稿内容一对多明细行：textarea + 删除按钮 */
.m-merge-content-line {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-bottom: 4px;
}
.m-merge-content-line .m-idp-native-textarea {
  flex: 1;
  min-width: 0;
}
.m-merge-del-line {
  flex-shrink: 0;
  border: none;
  background: none;
  color: var(--color-danger, #f53f3f);
  font-size: 12px;
  padding: 8px 2px;
  cursor: pointer;
}
.m-merge-add-line {
  border: none;
  background: none;
  color: var(--color-primary, #2563eb);
  font-size: 12px;
  padding: 2px 0 4px;
  cursor: pointer;
}
.m-merge-due {
  margin-top: 0;
}
.m-merge-none {
  margin: 0;
  padding: 8px 0;
  text-align: center;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  background: rgba(255, 255, 255, 0.7);
  border: 1px dashed var(--color-border, #e5e6eb);
  border-radius: 6px;
}
/* 采用本人/采用上级：放在所在稿段最下面靠右（2026-12-19 用户定），距右边缘留内边距 */
.m-merge-side {
  display: flex;
  flex-direction: column;
}
.m-merge-adopt-wrap {
  display: flex;
  justify-content: flex-end;
  margin-top: 8px;
  padding-right: 2px;
}
.m-merge-adopt {
  min-height: 34px;
  padding: 4px 16px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  color: var(--color-primary, #2563eb);
  font-size: 13px;
  cursor: pointer;
}
.m-idp-native-textarea {
  width: 100%;
  box-sizing: border-box;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 10px;
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  background: var(--color-card, #fff);
  resize: vertical;
}
.m-idp-native-input {
  width: 100%;
  box-sizing: border-box;
  margin-top: 4px;
  min-height: 40px;
  padding: 8px 10px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  background: var(--color-card, #fff);
}
.m-merge-owners {
  margin-top: 8px;
}
.m-merge-owners :deep(.idp-owner-search) {
  flex-wrap: wrap;
}
.m-merge-owners :deep(.idp-owner-search-input) {
  width: 100%;
}
/* 行动作：不采用/恢复，靠右窄按钮不占整行 */
.m-merge-row-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 4px;
}
.m-merge-drop,
.m-merge-restore {
  min-height: 32px;
  padding: 4px 16px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  font-size: 13px;
  cursor: pointer;
}
.m-merge-drop {
  color: #d54941;
  border-color: #f3d3d0;
}
.m-merge-restore {
  color: var(--color-primary, #2563eb);
  border-color: #c6d6f5;
}
.m-merge-dropped-note {
  margin: 0;
  padding: 6px 0;
  text-align: center;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.m-idp-action {
  display: block;
  width: 100%;
  min-height: 48px;
  margin: 6px 0 12px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 10px;
  background: var(--color-card, #fff);
  color: var(--color-text, #1d2129);
  font-size: 15px;
  cursor: pointer;
}
.m-idp-action.is-primary {
  border: none;
  background: var(--color-primary, #2563eb);
  color: #fff;
}
.m-idp-action.is-secondary {
  border: none;
  background: #fff7e8;
  color: #d25f00;
}
.m-idp-action:disabled {
  opacity: 0.6;
}
/* 底部弹层（驳回理由）：半透明遮罩 + 底部滑出卡 */
.m-merge-sheet {
  position: fixed;
  inset: 0;
  z-index: 60;
  background: rgba(29, 33, 41, 0.45);
  display: flex;
  align-items: flex-end;
}
.m-merge-sheet-body {
  width: 100%;
  box-sizing: border-box;
  background: var(--color-card, #fff);
  border-radius: 16px 16px 0 0;
  padding: 18px 16px 24px;
}
.m-merge-sheet-title {
  margin: 0 0 4px;
  font-size: 16px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
}
.m-merge-sheet-note {
  margin: 0 0 10px;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
</style>
