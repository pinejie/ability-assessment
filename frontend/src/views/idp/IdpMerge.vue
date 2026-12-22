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

      <!-- 层级（2026-12-21 用户定）：能力项（块标题）→ 721类别（第一列，同类别合并）→ 内容行；
           每能力项一张表：721类别 | 字段 | 本人稿 | 上级稿 | 终稿。
           按字段分行（2026-12-19 用户定）：每条记录拆成 4 个字段行 + 1 个操作行，
           本人稿/上级稿/终稿同一字段落在同一水平线上，逐字段横向对比 -->
      <div v-for="block in itemBlocks" :key="block.itemName" class="idp-merge-cat-block">
        <h2 class="idp-merge-cat-title">{{ block.itemName }}</h2>
        <table class="idp-merge-table">
          <colgroup>
            <col class="col-cat" />
            <col class="col-field" />
            <col class="col-self" />
            <col class="col-leader" />
            <col class="col-final" />
          </colgroup>
          <thead>
            <tr>
              <th>721类别</th>
              <th>字段</th>
              <th>本人稿</th>
              <th>上级稿</th>
              <th class="is-final">终稿</th>
            </tr>
          </thead>
          <tbody>
            <template v-for="group in block.groups" :key="group.category">
            <template v-for="(row, rIdx) in group.rows" :key="row.key">
              <!-- 字段 1：具体行动/学习内容 -->
              <tr class="idp-merge-frow is-content">
                <td v-if="rIdx === 0" :rowspan="group.rows.length * 5" class="col-cat">
                  <span class="idp-merge-cat-tag" :class="`is-cat-${group.category}`">
                    {{ CAT_NAMES[group.category] }}
                  </span>
                  <span
                    v-if="itemMode(group)"
                    class="idp-merge-flag"
                    :class="{ 'is-decide': itemMode(group) === 'both' }"
                  >
                    {{ MODE_NAMES[itemMode(group)!] }}
                  </span>
                </td>
                <td class="col-field">
                  具体行动/学习内容 <span class="idp-merge-req">至少 1 条</span>
                </td>
                <td class="col-cell">
                  <template v-if="row.self">
                    <!-- 样式对齐终稿明细行：一条一个只读输入框；每条前带序号 -->
                    <div
                      v-for="(line, li) in contentLines(row.self.content)"
                      :key="li"
                      class="idp-merge-view-content-line"
                    >
                      <span v-if="splitLines(row.self.content).length" class="idp-merge-content-no">
                        {{ li + 1 }}.
                      </span>
                      <el-input :model-value="line" type="textarea"
                                :autosize="{ minRows: 1, maxRows: 4 }" readonly />
                    </div>
                  </template>
                  <span v-else class="idp-merge-view-empty">（未填）</span>
                </td>
                <td class="col-cell">
                  <template v-if="row.leader">
                    <div
                      v-for="(line, li) in contentLines(row.leader.content)"
                      :key="li"
                      class="idp-merge-view-content-line"
                    >
                      <span v-if="splitLines(row.leader.content).length" class="idp-merge-content-no">
                        {{ li + 1 }}.
                      </span>
                      <el-input :model-value="line" type="textarea"
                                :autosize="{ minRows: 1, maxRows: 4 }" readonly />
                    </div>
                  </template>
                  <span v-else class="idp-merge-view-empty">（未填）</span>
                </td>
                <td class="col-cell is-final" :class="{ 'is-dropped': row.dropped }">
                  <!-- 终稿 DOM 常驻：不采用 = 内容置空 + 禁用置灰，不卸载 -->
                  <div v-for="(_, li) in row.finalContents" :key="li" class="idp-merge-final-content-line">
                    <span class="idp-merge-content-no">{{ li + 1 }}.</span>
                    <el-input v-model="row.finalContents[li]" type="textarea"
                              :autosize="{ minRows: 1, maxRows: 4 }"
                              maxlength="500" placeholder="一条填一件事"
                              :disabled="row.dropped"
                              :class="{ 'is-missing': !row.dropped && !row.finalContents.some(c => c.trim()) }" />
                    <el-button v-if="row.finalContents.length > 1 && !row.dropped" link type="danger"
                               @click="removeFinalContent(row, li)">删除</el-button>
                  </div>
                  <el-button v-if="!row.dropped" link type="primary" size="small" @click="addFinalContent(row)">
                    + 添加明细
                  </el-button>
                </td>
              </tr>
              <!-- 字段 2：衡量标准 -->
              <tr class="idp-merge-frow">
                <td class="col-field">衡量标准</td>
                <td class="col-cell">
                  <div v-if="row.self" class="idp-merge-view-measure">{{ row.self.measure || '—' }}</div>
                  <span v-else class="idp-merge-view-empty">—</span>
                </td>
                <td class="col-cell">
                  <div v-if="row.leader" class="idp-merge-view-measure">{{ row.leader.measure || '—' }}</div>
                  <span v-else class="idp-merge-view-empty">—</span>
                </td>
                <td class="col-cell is-final" :class="{ 'is-dropped': row.dropped }">
                  <el-input v-model="row.finalMeasure" type="textarea"
                            :autosize="{ minRows: 1, maxRows: 4 }" maxlength="200"
                            placeholder="衡量标准（必填）" :disabled="row.dropped"
                            :class="{ 'is-missing': !row.dropped && !row.finalMeasure?.trim() }" />
                </td>
              </tr>
              <!-- 字段 3：责任人 -->
              <tr class="idp-merge-frow">
                <td class="col-field">责任人</td>
                <td class="col-cell">
                  <div v-if="row.self" class="idp-merge-view-owners">
                    <el-tag v-for="o in toOwners(row.self)" :key="o.resourceId" size="small">
                      {{ o.name }}
                    </el-tag>
                    <span v-if="!row.self.owners?.length" class="idp-merge-view-empty">—</span>
                  </div>
                  <span v-else class="idp-merge-view-empty">—</span>
                </td>
                <td class="col-cell">
                  <div v-if="row.leader" class="idp-merge-view-owners">
                    <el-tag v-for="o in toOwners(row.leader)" :key="o.resourceId" size="small">
                      {{ o.name }}
                    </el-tag>
                    <span v-if="!row.leader.owners?.length" class="idp-merge-view-empty">—</span>
                  </div>
                  <span v-else class="idp-merge-view-empty">—</span>
                </td>
                <td class="col-cell is-final" :class="{ 'is-dropped': row.dropped }">
                  <div class="idp-merge-final-owners">
                    <IdpOwnerSearch v-model="row.finalOwners" placeholder="责任人（必填，姓名/拼音搜索）"
                                    :disabled="row.dropped"
                                    :class="{ 'is-missing': !row.dropped && !row.finalOwners.length }" />
                  </div>
                </td>
              </tr>
              <!-- 字段 4：计划完成时间 -->
              <tr class="idp-merge-frow">
                <td class="col-field">计划完成时间</td>
                <td class="col-cell">
                  <div v-if="row.self" class="idp-merge-view-date">{{ row.self.dueDate || '—' }}</div>
                  <span v-else class="idp-merge-view-empty">—</span>
                </td>
                <td class="col-cell">
                  <div v-if="row.leader" class="idp-merge-view-date">{{ row.leader.dueDate || '—' }}</div>
                  <span v-else class="idp-merge-view-empty">—</span>
                </td>
                <td class="col-cell is-final" :class="{ 'is-dropped': row.dropped }">
                  <el-date-picker v-model="row.finalDueDate" type="date" value-format="YYYY-MM-DD"
                                  placeholder="选择日期" style="width: 100%" :disabled="row.dropped"
                                  :disabled-date="dueDisabled"
                                  :class="{ 'is-missing': !row.dropped && !row.finalDueDate }" />
                </td>
              </tr>
              <!-- 操作行：采用本人 / 采用上级 / 不采用 -->
              <tr class="idp-merge-frow is-action">
                <td class="col-field">操作</td>
                <td class="col-cell">
                  <el-button v-if="row.self && !row.dropped" link type="primary" size="small" @click="adoptSelf(row)">
                    采用本人
                  </el-button>
                </td>
                <td class="col-cell">
                  <el-button v-if="row.leader && !row.dropped" link type="primary" size="small" @click="adoptLeader(row)">
                    采用上级
                  </el-button>
                </td>
                <td class="col-cell is-final" :class="{ 'is-dropped': row.dropped }">
                  <div class="idp-merge-final-due-row">
                    <el-button v-if="!row.dropped" link type="danger" size="small" @click="toggleDrop(row)">
                      不采用
                    </el-button>
                    <el-button v-else link type="primary" size="small" @click="toggleDrop(row)">
                      恢复采用
                    </el-button>
                    <span v-if="row.dropped" class="idp-merge-dropped-note">不采用——终稿不含此行，两份稿记录保留</span>
                  </div>
                </td>
              </tr>
            </template>
            </template>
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
  /** 终稿具体行动/学习内容（一对多，至少 1 条非空；提交时换行拼接存后端 content） */
  finalContents: string[]
  finalMeasure: string
  finalDueDate?: string
  finalOwners: IdpOwnerPicked[]
  /** 能力项级扩展（障碍/支持/达成方式/回顾节点），随行带到终稿明细 */
  finalBarriers?: string
  finalSupportNeeded?: string
  finalAchieveWay?: string
  finalReviewNode?: string
}

/** 能力项下按 721 类别分组（同一能力项同一类别一条） */
interface CatGroup {
  category: 1 | 2 | 3
  rows: FinalRow[]
}

/** 能力项块：块标题 = 能力项名，表内第一列 = 721 类别（2026-12-21 层级） */
interface ItemBlock {
  itemName: string
  groups: CatGroup[]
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
const itemBlocks = ref<ItemBlock[]>([])
const rejectVisible = ref(false)
const rejectReason = ref('')
const submitting = ref(false)
const acting = ref(false)
let keySeq = 1

const toOwners = (it?: IdpDraftItemRow): IdpOwnerPicked[] =>
  (it?.owners ?? []).map(o => ({ resourceId: o.resourceId, name: o.name }))

/** content 换行拆成多条明细（与填写页同口径：一对多，至少 1 行） */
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

  const groups: (CatGroup & { itemName: string; orderId: number })[] = []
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
        finalContents: toContents(base?.content),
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

  // 能力项块排序：跟随第一部分能力项顺序；块内按 721 类别 在岗历练 → 他人辅导 → 课堂学习
  const orderOf = new Map<number, number>()
  v.planItems?.forEach((p, i) => orderOf.set(p.itemId, i))
  const byItem = new Map<string, CatGroup[]>()
  for (const g of groups) {
    const list = byItem.get(g.itemName) ?? []
    list.push({ category: g.category, rows: g.rows })
    byItem.set(g.itemName, list)
  }
  itemBlocks.value = [...byItem.entries()]
    .map(([itemName, catGroups]) => ({
      itemName,
      orderId: orderOf.get(v.planItems?.find(p => p.itemName === itemName)?.itemId ?? -1) ?? 1e9,
      catOrder: Math.min(...catGroups.map(g => g.category)),
      groups: catGroups.sort((a, b) => a.category - b.category),
    }))
    .sort((a, b) => (a.orderId - b.orderId) || (a.catOrder - b.catOrder) || a.itemName.localeCompare(b.itemName, 'zh-Hans-CN'))
    .map(({ itemName, groups: g }) => ({ itemName, groups: g }))
}

/** 组内各行状态一致时显示徽标；混合时不显示，以格子内容自明 */
const itemMode = (g: { rows: FinalRow[] }) =>
  g.rows.every(r => r.mode === g.rows[0].mode) ? g.rows[0].mode : undefined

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

/** 不采用：行保留（两份稿留痕可见），终稿置灰；提交时不进正式计划 */
/**
 * 不采用：行保留（两份稿留痕可见），终稿内容置空 + 禁用置灰（DOM 常驻不卸载），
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

const flatRows = computed(() => itemBlocks.value.flatMap(b => b.groups.flatMap(g => g.rows)))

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
    if (!r.finalContents.some(c => c.trim()) || !r.finalMeasure.trim() || !r.finalDueDate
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
        // 一对多明细拼成一段多行文本（与填写页提交同口径）
        content: r.finalContents.map(c => c.trim()).filter(Boolean).join('\n'),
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
/* 2026-12-19 挂进 IdpLayout：外层已有 24px 页边距，这里不再补内边距；
   左右缩进与「待办」首页一致（铺满内容区，不再居中限宽） */
.idp-merge {
  width: 100%;
  padding: 0 0 40px;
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
/* 列宽（2026-12-21 能力项块版）：721类别列 110px、字段列 120px；
   本人稿/上级稿/终稿三列等宽——只给前两列写宽度，剩余宽度 table-layout:fixed 自动三等分。
   下 col 尺寸以 <col> 为准，th/td 的 width 不起作用；<col> 上直接写宽度。 */
.idp-merge-table col.col-cat {
  width: 110px;
}
.idp-merge-table col.col-field {
  width: 120px;
}
/* 721类别列：左右靠左、上下居中（同类别合并单元格）
   选择器带上 .idp-merge-table 压过上面的 `.idp-merge-table td`（否则对齐被盖回 left/top） */
.idp-merge-table td.col-cat {
  vertical-align: middle;
  text-align: left;
}
/* 字段列（2026-12-19 按字段分行版）：字段名，靠左、与三个内容格首行对齐 */
.idp-merge-table td.col-field {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  background: var(--color-bg, #f5f7fa);
  line-height: 1.4;
  vertical-align: middle;
  text-align: left;
}
/* 字段行对齐（2026-12-19 用户定）：本人稿/上级稿/终稿三列（含字段名列）
   一律上下居中、左右靠左——另一格内容再高，本格内容也落在垂直中线、左边对齐 */
.idp-merge-frow td {
  vertical-align: middle;
  text-align: left;
}
/* 具体行动/学习内容行（2026-12-19 用户定）：多条明细时本人稿/上级稿/终稿内容
   靠上靠左对齐（字段名列仍上下居中）；721类别列是 rowspan 跨全组的大格，必须保持上下居中
   （:not(.col-cat) 否则会被这条 top 规则盖掉——它特异性比 td.col-cat 高） */
.idp-merge-frow.is-content td:not(.col-field):not(.col-cat) {
  vertical-align: top;
  text-align: left;
}
/* 操作行：按钮行底色略区分，三个按钮格横向对齐 */
.idp-merge-frow.is-action td {
  vertical-align: middle;
}
/* 721类别标签：按类别着色（在岗历练蓝 / 他人辅导绿 / 课堂学习橙，与新填写页一致） */
.idp-merge-cat-tag {
  display: inline-block;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 4px;
  white-space: nowrap;
}
.idp-merge-cat-tag.is-cat-1 {
  color: #1d4ed8;
  background: #e8f1ff;
}
.idp-merge-cat-tag.is-cat-2 {
  color: #008c1e;
  background: #e8ffea;
}
.idp-merge-cat-tag.is-cat-3 {
  color: #d25f00;
  background: #fff7e8;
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
/* 属性段（2026-12-19 用户定）：每个属性带 label（具体行动/学习内容、衡量标准、责任人、计划完成时间），
   只读稿与终稿同结构，一眼对齐；按字段分行后字段名在字段列，格内不再重复 label */
.idp-merge-req {
  color: var(--color-danger, #f53f3f);
  margin-left: 4px;
}
/* 只读稿「具体行动/学习内容」：与终稿同款多行文本框（2026-12-19 用户定），一条一行，只读；
   每条前面带序号，文本框占满剩余宽度 */
.idp-merge-view-content-line {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-bottom: 6px;
}
.idp-merge-view-content-line:last-child {
  margin-bottom: 0;
}
.idp-merge-view-content-line :deep(.el-textarea) {
  flex: 1;
  min-width: 0;
}
.idp-merge-view-content-line :deep(.el-textarea__inner) {
  background: #fff;
  color: var(--color-text, #1d2129);
}
.idp-merge-content-no {
  flex-shrink: 0;
  min-width: 16px;
  /* 多行文本框下与第一行文字对齐（padding-top 约等于 textarea 内边距） */
  padding-top: 5px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  text-align: right;
  white-space: nowrap;
}
.idp-merge-view-measure {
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
.idp-merge-view-owners {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  min-height: 24px;
  align-items: center;
}
.idp-merge-view-empty {
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
}
.idp-merge-view-date {
  font-size: 13px;
  color: var(--color-text, #1d2129);
  white-space: nowrap;
}
/* 终稿内容一对多明细行：多行文本框 + 删除按钮（顶部对齐，序号与第一行齐平） */
.idp-merge-final-content-line {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 6px;
}
.idp-merge-final-content-line :deep(.el-textarea) {
  flex: 1;
  min-width: 0;
}
.col-cell.is-final {
  background: var(--color-primary-light, #eff4ff);
}
.col-cell.is-final.is-dropped {
  background: var(--color-bg, #fafbfc);
  opacity: 0.72;
}
.idp-merge-dropped-note {
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
}
.idp-merge-final-owners {
  margin-top: 2px;
}
/* 操作行：不采用/恢复采用按钮 + 不采用说明同行（按字段分行版） */
.idp-merge-final-due-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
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
