<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-merge" v-if="view">
      <div class="idp-merge-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-merge-title">对比合并</h1>
        <p class="idp-merge-sub">
          {{ planInfo }} — 本人提交于 {{ fmt(view.selfSubmitTime) }} ·
          上级提交于 {{ fmt(view.leaderSubmitTime) }}
        </p>
        <p class="idp-merge-meta" v-if="view?.periodStart && view?.periodEnd">
          计划周期：{{ view.periodStart }} ~ {{ view.periodEnd }}
        </p>
      </div>

      <!-- 差异摘要（§3.1）置顶：开页先看工作量 -->
      <div class="idp-merge-summary">
        共 {{ flatRows.length }} 行明细 ·
        <span v-if="diffStats.selfOnly"> {{ diffStats.selfOnly }} 行仅本人填写 · </span>
        <span v-if="diffStats.leaderOnly"> {{ diffStats.leaderOnly }} 行仅上级填写 · </span>
        {{ diffStats.both }} 行双方都写了（需裁决）
        <span v-if="diffStats.dropped"> · {{ diffStats.dropped }} 行不采用（进不了正式计划）</span>
        <p class="idp-merge-promise">两份原始填写将永久留痕，可在详情页回看。</p>
      </div>

      <!-- 三层组织对齐填写页（2026-12-11 版式重排）：大类 → 能力项 → 内容行；
           本人稿/上级稿只读完整格式 + 采用按钮，终稿唯一可编辑 -->
      <div v-for="block in catBlocks" :key="block.cat" class="idp-merge-cat-block">
        <h2 class="idp-merge-cat-title">{{ CAT_NAMES[block.cat] }}</h2>
        <table
          v-for="group in block.items"
          :key="group.itemName"
          class="idp-merge-table"
        >
          <colgroup>
            <col class="col-item" />
            <col />
            <col />
            <col class="col-final" />
          </colgroup>
          <thead>
            <tr>
              <th>能力项</th>
              <th>本人稿</th>
              <th>上级稿</th>
              <th class="is-final">终稿</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, rIdx) in group.rows" :key="row.key">
              <td v-if="rIdx === 0" :rowspan="group.rows.length" class="col-item">
                <span class="idp-merge-item-name">{{ group.itemName }}</span>
                <span
                  v-if="itemMode(group)"
                  class="idp-merge-flag"
                  :class="{ 'is-decide': itemMode(group) === 'both' }"
                >
                  {{ MODE_NAMES[itemMode(group)!] }}
                </span>
              </td>
              <td class="col-cell">
                <template v-if="row.self">
                  <div class="idp-merge-view-content">{{ row.self.content }}</div>
                  <div class="idp-merge-view-measure">{{ row.self.measure }}</div>
                  <div class="idp-merge-view-foot">
                    <span class="idp-merge-view-owners">
                      <el-tag v-for="o in toOwners(row.self)" :key="o.resourceId" size="small">
                        {{ o.name }}
                      </el-tag>
                    </span>
                    <span class="idp-merge-view-date">完成时间：{{ row.self.dueDate || '—' }}</span>
                  </div>
                  <div class="idp-merge-cell-foot">
                    <el-button v-if="!row.dropped" link type="primary" size="small" @click="adoptSelf(row)">
                      采用本人
                    </el-button>
                  </div>
                </template>
                <div v-else class="idp-merge-none">（未填）</div>
              </td>
              <td class="col-cell">
                <template v-if="row.leader">
                  <div class="idp-merge-view-content">{{ row.leader.content }}</div>
                  <div class="idp-merge-view-measure">{{ row.leader.measure }}</div>
                  <div class="idp-merge-view-foot">
                    <span class="idp-merge-view-owners">
                      <el-tag v-for="o in toOwners(row.leader)" :key="o.resourceId" size="small">
                        {{ o.name }}
                      </el-tag>
                    </span>
                    <span class="idp-merge-view-date">完成时间：{{ row.leader.dueDate || '—' }}</span>
                  </div>
                  <div class="idp-merge-cell-foot">
                    <el-button v-if="!row.dropped" link type="primary" size="small" @click="adoptLeader(row)">
                      采用上级
                    </el-button>
                  </div>
                </template>
                <div v-else class="idp-merge-none">（未填）</div>
              </td>
              <td class="col-cell is-final" :class="{ 'is-dropped': row.dropped }">
                <!-- 终稿 DOM 常驻：不采用 = 内容置空 + 禁用置灰，不卸载 -->
                <el-input v-model="row.finalContent" type="textarea" :rows="3" maxlength="500"
                          placeholder="终稿内容" :disabled="row.dropped"
                          :class="{ 'is-missing': !row.dropped && !row.finalContent?.trim() }" />
                <el-input v-model="row.finalMeasure" maxlength="200" placeholder="衡量标准"
                          class="idp-merge-final-input" :disabled="row.dropped"
                          :class="{ 'is-missing': !row.dropped && !row.finalMeasure?.trim() }" />
                <!-- 责任人：输入框整行在上，已选责任人单独一行显示，不再互挤 -->
                <div class="idp-merge-final-owners">
                  <IdpOwnerSearch v-model="row.finalOwners" placeholder="责任人（必填，姓名/拼音搜索）"
                                  :disabled="row.dropped"
                                  :class="{ 'is-missing': !row.dropped && !row.finalOwners.length }" />
                </div>
                <div class="idp-merge-final-due-row">
                  <el-date-picker v-model="row.finalDueDate" type="date" value-format="YYYY-MM-DD"
                                  placeholder="完成时间" style="width: 220px" :disabled="row.dropped"
                                  :disabled-date="dueDisabled"
                                  :class="{ 'is-missing': !row.dropped && !row.finalDueDate }" />
                  <el-button v-if="!row.dropped" link type="danger" size="small" @click="toggleDrop(row)">
                    不采用
                  </el-button>
                  <el-button v-else link type="primary" size="small" @click="toggleDrop(row)">
                    恢复采用
                  </el-button>
                </div>
                <div v-if="row.dropped" class="idp-merge-dropped-note">
                  不采用——终稿不含此行，两份稿记录保留
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="!flatRows.length" class="idp-merge-empty">双方均未填写明细</div>

      <div class="idp-merge-actions">
        <el-button @click="rejectVisible = true">退回重填</el-button>
        <el-button type="primary" :loading="submitting" @click="submitMerge">合并生效</el-button>
      </div>
    </div>

    <el-dialog v-model="rejectVisible" title="驳回重填" width="440px">
      <p class="idp-dialog-note">驳回后计划回「双方填写中」，双方在原草稿基础上重填；理由必填留痕。</p>
      <el-input v-model="rejectReason" type="textarea" :rows="3" placeholder="驳回理由（必填）" />
      <template #footer>
        <el-button @click="rejectVisible = false">取消</el-button>
        <el-button type="warning" :loading="acting" @click="doReject">确认驳回</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * P5 对比合并（F4，接口 7/8 + R9 驳回）。
 *
 * 版式（2026-12-11 与填写页对齐）：大类 → 能力项 → 内容行三层；每能力项一张
 * 四列表（能力项 | 本人稿 | 上级稿 | 终稿，表头居中、列宽全站统一）。
 * 本人稿/上级稿只读完整格式（内容/衡量/责任人/完成时间）+ 底部采用按钮；
 * 终稿唯一可编辑，责任人输入框独占一行、已选责任人显示在其下方。
 * 仅一方填的行终稿自动带入该方内容，[合并生效] 前逐项校验终稿无空缺。
 * 「不采用」只是终稿不含该行（提交时过滤+留痕到合并 log），行本身保留在
 * 表格里可随时恢复——两份原始稿的对比记录始终可见。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import IdpOwnerSearch, { type IdpOwnerPicked } from '@/components/idp/IdpOwnerSearch.vue'
import { getIdpMergeView, mergeIdpPlan, rejectIdpPlan } from '@/api/idp'
import type { IdpDraftItemRow, IdpMergeView } from '@/types/idp'

const CAT_NAMES: Record<number, string> = { 1: '在岗历练 (A)', 2: '他人辅导 (B)', 3: '课堂学习 (C)' }
const MODE_NAMES: Record<'self' | 'leader' | 'both', string> = {
  self: '仅本人稿',
  leader: '仅上级稿',
  both: '需裁决',
}

interface FinalRow {
  key: number
  itemName: string
  category: 1 | 2 | 3
  mode: 'self' | 'leader' | 'both'
  self: IdpDraftItemRow | null
  leader: IdpDraftItemRow | null
  /** 不采用：行保留展示（两份稿留痕），终稿置灰不进正式计划 */
  dropped: boolean
  finalContent: string
  finalMeasure: string
  finalDueDate?: string
  finalOwners: IdpOwnerPicked[]
  /** 能力项级扩展（障碍/支持/达成方式/回顾节点），随行带到终稿明细 */
  finalBarriers?: string
  finalSupportNeeded?: string
  finalAchieveWay?: string
  finalReviewNode?: string
}

interface ItemGroup {
  itemName: string
  rows: FinalRow[]
}

interface CatBlock {
  cat: 1 | 2 | 3
  items: ItemGroup[]
}

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.id))

const loading = ref(false)
const view = ref<IdpMergeView | null>(null)

/** 页头基础信息（2026-12-16 体验补）：计划名 · 培养对象 × 直接上级 · 部门/岗位 */
const planInfo = computed(() => {
  const d = view.value
  const parts: string[] = []
  if (d?.planName) parts.push(d.planName)
  if (d?.resourceName) {
    parts.push(d.leaderName ? `培养对象 ${d.resourceName} × 直接上级 ${d.leaderName}` : d.resourceName)
  }
  const dept = [d?.departmentName, d?.postName].filter(Boolean).join(' / ')
  if (dept) parts.push(dept)
  return parts.length ? parts.join(' · ') : `计划 #${planId.value}`
})
const catBlocks = ref<CatBlock[]>([])
const rejectVisible = ref(false)
const rejectReason = ref('')
const submitting = ref(false)
const acting = ref(false)
let keySeq = 1

const toOwners = (it?: IdpDraftItemRow): IdpOwnerPicked[] =>
  (it?.owners ?? []).map(o => ({ resourceId: o.resourceId, name: o.name }))

/**
 * 终稿完成时间只能在计划周期内选（2026-12-17，与填写页同口径）；
 * 周期边界缺失（旧数据）时不限制，交由后端兜底校验。
 */
const dueDisabled = (d: Date) => {
  const s = view.value?.periodStart
  const e = view.value?.periodEnd
  if (!s || !e) return false
  const day = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
  return day < s || day > e
}

/** 两份草稿按（能力项, 类别）聚合；同格内多行按序配对，剩余的单侧行 */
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

  // 能力项级扩展来自第一部分存的能力项行（障碍/支持/达成方式/回顾节点），按 itemId 对齐
  const extOf = (itemId: number) => v.planItems?.find(p => p.itemId === itemId)

  const groups: (ItemGroup & { category: 1 | 2 | 3; orderId: number })[] = []
  for (const [k, cell] of byKey) {
    const [itemName, catStr] = k.split('|')
    const category = Number(catStr) as 1 | 2 | 3
    const max = Math.max(cell.self.length, cell.leader.length)
    const rows: FinalRow[] = []
    for (let i = 0; i < max; i++) {
      const self = cell.self[i] ?? null
      const leader = cell.leader[i] ?? null
      const mode: FinalRow['mode'] = self && leader ? 'both' : self ? 'self' : 'leader'
      // 仅一方填的行终稿自动带入该方内容（§3.1）
      const base = mode === 'self' ? self : mode === 'leader' ? leader : null
      const ext = extOf((self ?? leader)!.itemId)
      rows.push({
        key: keySeq++,
        itemName: itemName!,
        category,
        mode,
        self,
        leader,
        dropped: false,
        finalContent: base?.content ?? '',
        finalMeasure: base?.measure ?? '',
        finalDueDate: base?.dueDate,
        finalOwners: toOwners(base ?? undefined),
        finalBarriers: ext?.barriers || undefined,
        finalSupportNeeded: ext?.supportNeeded || undefined,
        finalAchieveWay: ext?.achieveWay || undefined,
        finalReviewNode: ext?.reviewNode || undefined,
      })
    }
    groups.push({
      itemName: itemName!,
      rows,
      category,
      // 排序跟随第一部分的能力项顺序，与填写页一致
      orderId: v.planItems?.find(p => p.itemName === itemName)?.itemId ?? 0,
    })
  }

  const orderOf = new Map<number, number>()
  v.planItems?.forEach((p, i) => orderOf.set(p.itemId, i))
  catBlocks.value = ([1, 2, 3] as const)
    .map(cat => ({
      cat,
      items: groups
        .filter(g => g.category === cat)
        .sort((a, b) => (orderOf.get(a.orderId) ?? 1e9) - (orderOf.get(b.orderId) ?? 1e9))
        .map(({ itemName, rows }) => ({ itemName, rows })),
    }))
    .filter(b => b.items.length)
}

/** 组内各行状态一致时显示徽标；混合时不显示，以格子内容自明 */
const itemMode = (g: ItemGroup) =>
  g.rows.every(r => r.mode === g.rows[0].mode) ? g.rows[0].mode : undefined

const adoptSelf = (row: FinalRow) => {
  if (!row.self) return
  row.finalContent = row.self.content
  row.finalMeasure = row.self.measure
  row.finalDueDate = row.self.dueDate
  row.finalOwners = toOwners(row.self)
}

const adoptLeader = (row: FinalRow) => {
  if (!row.leader) return
  row.finalContent = row.leader.content
  row.finalMeasure = row.leader.measure
  row.finalDueDate = row.leader.dueDate
  row.finalOwners = toOwners(row.leader)
}

/** 不采用：行保留（两份稿留痕可见），终稿置灰；提交时不进正式计划 */
/**
 * 不采用：行保留（两份稿留痕可见），终稿内容置空 + 禁用置灰（DOM 常驻不卸载），
 * 提交时不进正式计划；恢复采用后输入框回到可编辑态，内容需重新填或重新采用。
 */
const toggleDrop = (row: FinalRow) => {
  row.dropped = !row.dropped
  if (row.dropped) {
    row.finalContent = ''
    row.finalMeasure = ''
    row.finalDueDate = undefined
    row.finalOwners = []
  }
}

const flatRows = computed(() => catBlocks.value.flatMap(b => b.items.flatMap(g => g.rows)))

const adoptedRows = computed(() => flatRows.value.filter(r => !r.dropped))

const diffStats = computed(() => {
  let selfOnly = 0
  let leaderOnly = 0
  let both = 0
  let dropped = 0
  for (const r of flatRows.value) {
    if (r.dropped) dropped++
    else if (r.mode === 'self') selfOnly++
    else if (r.mode === 'leader') leaderOnly++
    else both++
  }
  return { selfOnly, leaderOnly, both, dropped }
})

const load = async () => {
  loading.value = true
  try {
    const v = await getIdpMergeView(planId.value)
    view.value = v
    build(v)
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
    router.replace('/idp/my')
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
  for (const [i, r] of flat.entries()) {
    if (!r.finalContent.trim() || !r.finalMeasure.trim() || !r.finalDueDate
        || !r.finalOwners.length) {
      ElMessage.warning(`第 ${i + 1} 行终稿有缺格（内容/衡量/时间/责任人），已高亮`)
      return
    }
  }
  submitting.value = true
  try {
    // 未采用行的留痕数据：itemName+类别即足够（内容/衡量等不参与正式计划）
    const dropped = flatRows.value.filter(r => r.dropped).map(r => ({
      itemId: (r.self ?? r.leader)!.itemId,
      itemName: r.itemName,
      category: r.category,
      content: '',
      measure: '',
      dueDate: '1970-01-01',
      ownerIds: [],
    }))
    await mergeIdpPlan(planId.value, {
      items: flat.map(r => ({
        itemId: (r.self ?? r.leader)!.itemId,
        itemName: r.itemName,
        category: r.category,
        content: r.finalContent.trim(),
        measure: r.finalMeasure.trim(),
        dueDate: r.finalDueDate!,
        ownerIds: r.finalOwners.map(o => o.resourceId),
        barriers: r.finalBarriers || undefined,
        supportNeeded: r.finalSupportNeeded || undefined,
        achieveWay: r.finalAchieveWay || undefined,
        reviewNode: r.finalReviewNode || undefined,
      })),
      droppedItems: dropped.length ? dropped : undefined,
    })
    ElMessage.success('合并完成，计划已生效')
    // 提交后统一回「我的发展」（待办所在地），用户定稿 2026-12-18
    router.replace('/idp/my')
  } finally {
    submitting.value = false
  }
}

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '—')
</script>

<style scoped>
.idp-merge {
  max-width: 1280px;
  margin: 0 auto;
  padding: 20px 24px 40px;
  box-sizing: border-box;
}
.idp-merge-head {
  margin-bottom: 12px;
}
.idp-merge-title {
  font-size: 20px;
  font-weight: 600;
  margin: 8px 0 4px;
}
.idp-merge-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0;
}
.idp-merge-meta {
  font-size: 12px;
  color: var(--color-text-tertiary, #86909c);
  margin: 2px 0 0;
}
.idp-merge-summary {
  margin-bottom: 16px;
  padding: 10px 14px;
  background: var(--color-bg, #f5f7fa);
  border-radius: 8px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-merge-promise {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-merge-cat-block {
  margin-bottom: 18px;
}
.idp-merge-cat-title {
  font-size: 16px;
  font-weight: 600;
  margin: 0 0 10px;
  padding-left: 8px;
  border-left: 3px solid var(--color-primary, #2563eb);
}
.idp-merge-table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  overflow: hidden;
  margin-bottom: 14px;
}
.idp-merge-table th,
.idp-merge-table td {
  border: 1px solid var(--color-border, #e5e6eb);
  padding: 10px;
  vertical-align: top;
  text-align: left;
  font-size: 13px;
}
.idp-merge-table th {
  background: var(--color-bg, #f5f7fa);
  font-weight: 500;
  color: var(--color-text-secondary, #4e5969);
  text-align: center;
}
/* 列宽全站统一：能力项窄列，本人/上级等宽弹性，终稿加宽（唯一可编辑区） */
.col-item {
  width: 150px;
}
.col-final {
  width: 40%;
}
.col-item {
  vertical-align: top;
}
.idp-merge-item-name {
  display: block;
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-merge-flag {
  display: inline-block;
  margin-top: 6px;
  font-size: 11px;
  color: var(--color-text-muted, #86909c);
  background: var(--color-bg, #f5f7fa);
  border-radius: 4px;
  padding: 1px 6px;
}
.idp-merge-flag.is-decide {
  color: #d25f00;
  background: #fff7e8;
}
/* 只读稿与终稿同格式：内容/衡量为带边框盒子，责任人+时间一行 */
.idp-merge-view-content {
  min-height: 76px;
  padding: 8px 10px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 6px;
  background: #fff;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--color-text, #1d2129);
  box-sizing: border-box;
}
.idp-merge-view-measure {
  margin-top: 6px;
  min-height: 34px;
  padding: 6px 10px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 6px;
  background: #fff;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--color-text, #1d2129);
  box-sizing: border-box;
}
.idp-merge-view-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 6px;
}
.idp-merge-view-owners {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.idp-merge-view-date {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  white-space: nowrap;
}
.idp-merge-none {
  border: 1px dashed var(--color-border, #e5e6eb);
  border-radius: 6px;
  padding: 24px 10px;
  text-align: center;
  color: var(--color-text-muted, #86909c);
  background: var(--color-bg, #fafbfc);
}
.idp-merge-cell-foot {
  text-align: right;
  margin-top: 6px;
}
.col-cell.is-final {
  background: var(--color-primary-light, #eff4ff);
}
.col-cell.is-final.is-dropped {
  background: var(--color-bg, #fafbfc);
  opacity: 0.72;
}
.idp-merge-dropped-note {
  margin-top: 6px;
  padding: 6px 10px;
  border: 1px dashed var(--color-border, #e5e6eb);
  border-radius: 6px;
  text-align: center;
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
}
.idp-merge-final-input {
  margin-top: 6px;
}
.idp-merge-final-owners {
  margin-top: 6px;
}
/* 完成时间 + 不采用按钮同行：按钮在日期框右侧，不再独占一行 */
.idp-merge-final-due-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 6px;
}
/* 责任人独占一行：搜索框占满整行，已选 tag 顺势落到下一行，不再互挤 */
.idp-merge-final-owners :deep(.idp-owner-search) {
  flex-wrap: wrap;
}
.idp-merge-final-owners :deep(.idp-owner-search-input) {
  width: 100%;
}
/* 缺格高亮与填写页同款：内描边红框，填上即灭 */
.idp-merge :deep(.el-textarea.is-missing .el-textarea__inner),
.idp-merge :deep(.el-input.is-missing .el-input__wrapper),
.idp-merge :deep(.el-date-editor.is-missing),
.idp-merge :deep(.idp-owner-search.is-missing .el-input__wrapper) {
  box-shadow: 0 0 0 1px #f56c6c inset;
}
.idp-merge-empty {
  padding: 24px;
  text-align: center;
  color: var(--color-text-muted, #86909c);
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
}
.idp-merge-actions {
  display: flex;
  gap: 12px;
  margin-top: 16px;
}
.idp-dialog-note {
  margin: 0 0 10px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
</style>
