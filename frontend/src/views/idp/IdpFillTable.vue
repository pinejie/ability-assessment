<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-fill-table-page" v-if="draft">
      <div class="idp-ft-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-ft-title">发展计划填写</h1>
        <p class="idp-ft-sub">
          {{ planInfo }} —
          <span class="idp-ft-role">{{ roleLabel }}</span>
        </p>
        <p class="idp-ft-meta" v-if="draft?.periodStart && draft?.periodEnd">
          计划周期：{{ draft.periodStart }} ~ {{ draft.periodEnd }}
        </p>
        <p class="idp-ft-hint">
          {{ draft.authorRole === 1
            ? '您正在填写自己的版本，上级版本将在合并时对比。'
            : '您正在填写上级版本，本人版本将在合并时对比。' }}
        </p>
      </div>

      <!-- 已提交（未撤回）：锁定回执 -->
      <el-result
        v-if="draft.submitTime && !editing"
        icon="success"
        title="发展计划已提交"
        :sub-title="`提交于 ${fmt(draft.submitTime)}；${draft.canWithdraw === false ? '终稿已生效，不可再修改' : '合并生效前可撤回重新编辑'}`"
      >
        <template #extra>
          <el-button v-if="draft.canWithdraw !== false" :loading="acting" @click="withdraw">
            撤回重新编辑
          </el-button>
          <el-button @click="router.replace(`/idp/plans/${planId}`)">返回详情</el-button>
        </template>
      </el-result>

      <!-- 编辑态（2026-12-25 一对一版）：
           一行 = 一条具体行动/学习内容，每行各带 衡量标准/责任人/计划完成时间（复盘与状态也按行独立）；
           能力项 × 721类别 下可加多条行动行（+ 添加行动行）。 -->
      <template v-else>
        <p class="idp-ft-tip">
          能力项已在第一部分选好；每个能力项按 70-20-10 分三类（在岗历练、他人辅导、课堂学习）。
          一行 = 一条具体行动/学习内容，<b>衡量标准、责任人、计划完成时间按行各填各的</b>（全部必填）。
          填到一半会自动暂存（离开输入框或选完日期/责任人即保存本能力项）。
        </p>

        <el-table
          v-if="rows.length"
          :data="rows"
          border
          stripe
          row-key="key"
          class="idp-ft-table"
          :row-class-name="rowClass"
          :span-method="planSpanMethod"
          :cell-class-name="planCellClass"
        >
          <el-table-column label="能力项" width="110" fixed="left" class-name="col-mid">
            <template #default="{ row }">
              <span class="idp-ft-item-name">{{ row.itemName }}</span>
            </template>
          </el-table-column>
          <el-table-column label="当前等级" width="100" class-name="col-mid">
            <template #default="{ row }">
              <span class="idp-ft-level">{{ row.currentLevelName || '暂无' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="目标等级" width="100" class-name="col-mid">
            <template #default="{ row }">
              <span class="idp-ft-level is-target">{{ row.targetLevelName || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="721类型" width="130" class-name="col-mid">
            <template #default="{ row }">
              <span class="idp-ft-cat" :class="`is-cat-${row.category}`">
                {{ CAT_NAMES[row.category] }}
              </span>
              <!-- 加行（2026-12-25 用户定）：+ 在该行下方插同类别新行 -->
              <span class="idp-ft-cat-ops">
                <el-icon class="idp-ft-cat-add" title="加一条行动" @click="addRowAfter(row)"><Plus /></el-icon>
              </span>
            </template>
          </el-table-column>
          <el-table-column label="具体行动/学习内容" min-width="280">
            <template #default="{ row }">
              <el-input
                v-model="row.content"
                type="textarea"
                :autosize="{ minRows: 1, maxRows: 4 }"
                maxlength="500"
                :class="{ 'is-missing': isMissing(row, 'content') }"
                placeholder="一条填一件事"
                @change="onFieldChange(row)"
              />
            </template>
          </el-table-column>
          <el-table-column label="衡量标准" min-width="180" class-name="col-mid">
            <template #default="{ row }">
              <el-input
                v-model="row.measure"
                type="textarea"
                :autosize="{ minRows: 1, maxRows: 4 }"
                maxlength="200"
                :class="{ 'is-missing': isMissing(row, 'measure') }"
                placeholder="衡量标准"
                @change="onFieldChange(row)"
              />
            </template>
          </el-table-column>
          <el-table-column label="责任人" min-width="180" class-name="col-mid">
            <template #default="{ row }">
              <IdpOwnerSearch
                v-model="row.owners"
                placeholder="姓名/拼音搜索"
                :class="{ 'is-missing': isMissing(row, 'owners') }"
                @update:model-value="onFieldChange(row)"
              />
            </template>
          </el-table-column>
          <el-table-column label="计划完成时间" width="160" class-name="col-mid">
            <template #default="{ row }">
              <el-date-picker
                v-model="row.dueDate"
                type="date"
                value-format="YYYY-MM-DD"
                :class="{ 'is-missing': isMissing(row, 'dueDate') }"
                :disabled-date="dueDisabled"
                placeholder="选择日期"
                style="width: 100%"
                @change="onFieldChange(row)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" class-name="col-mid">
            <template #default="{ row }">
              <el-button
                v-if="siblingCount(row) > 1"
                link
                type="danger"
                size="small"
                @click="removeRow(row)"
              >删除</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div class="idp-ft-actions">
          <el-button type="primary" :loading="submitting" :disabled="!rows.length" @click="submit">
            提交发展计划
          </el-button>
          <span class="idp-ft-save-state" :class="{ 'is-failed': saveFailedCount > 0 }">
            {{ saveStateText }}
          </span>
          <span class="idp-ft-note" v-if="rows.length">
            一行一条行动，四项按行必填；完成时间须在计划周期内；双方提交后自动进入合并。
          </span>
          <span class="idp-ft-note" v-else>尚未选择能力项，无法填写发展计划。</span>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * P4 发展计划填写 · 表格列表版（2026-12-19 新版，对比用；旧页 IdpFill 不动）。
 *
 * 一改「按能力项分组折叠」的卡片式，改为管理后台式平铺表格：
 * 一行 = 能力项 + 721 类型 的组合（每行都显示能力项，不做纵向合并，按行交替底色）；
 * 「具体行动/学习内容」是子明细（每条一个 1~4 行自动长高文本框，可增删，至少 1 条）；
 * 衡量标准、责任人、计划完成时间必填。
 *
 * 数据、暂存、提交与旧页完全同口径（同一批接口：接口 5 读取 / 接口 6 提交 + 暂存 / R8 撤回）。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import PaBackLink from '@/components/PaBackLink.vue'
import IdpOwnerSearch, { type IdpOwnerPicked } from '@/components/idp/IdpOwnerSearch.vue'
import { cacheIdpDraftItem, getIdpMyDraft, submitIdpDraft, withdrawIdpDraft } from '@/api/idp'
import type { IdpDraftCacheItemRequest, IdpMyDraft } from '@/types/idp'

const CAT_NAMES: Record<number, string> = { 1: '在岗历练 (A)', 2: '他人辅导 (B)', 3: '课堂学习 (C)' }
const CATS = [1, 2, 3] as const

interface EditRow {
  key: number
  itemId: number
  itemName: string
  currentLevelName?: string
  targetLevelName?: string
  category: 1 | 2 | 3
  /** 具体行动/学习内容（一行一条，2026-12-25 一对一版） */
  content: string
  measure: string
  dueDate?: string
  owners: IdpOwnerPicked[]
}

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.id))

const loading = ref(false)
const draft = ref<IdpMyDraft | null>(null)
const rows = ref<EditRow[]>([])
const editing = ref(false)
const submitting = ref(false)
const acting = ref(false)
/** 校验未过的明细行（key 集合）：行内缺格输入框标红 */
const missingFields = ref<Set<number>>(new Set())
/** 能力项级暂存：最近保存时间（itemId → HH:mm），从 myDraft.caches 回显 */
const savedAt = ref<Record<number, string>>({})
const savingItems = ref<Set<number>>(new Set())
const saveFailed = ref<Set<number>>(new Set())
const saveTimers = new Map<number, number>()
const lastSavedSig = new Map<number, string>()
const inflight = new Map<number, Promise<void>>()
let autosaveStopped = false
let keySeq = 1

const roleLabel = computed(() => (draft.value?.authorRole === 1 ? '本人视角' : '上级视角'))
const planInfo = computed(() => {
  const d = draft.value
  const parts: string[] = []
  if (d?.planName) parts.push(d.planName)
  if (d?.resourceName) {
    parts.push(d.leaderName ? `培养对象 ${d.resourceName} × 直接上级 ${d.leaderName}` : d.resourceName)
  }
  const dept = [d?.departmentName, d?.postName].filter(Boolean).join(' / ')
  if (dept) parts.push(dept)
  return parts.length ? parts.join(' · ') : `计划 #${planId.value}`
})

/**
 * 完成时间只能在计划周期内选（与旧页同口径）：周期外的日期在选择器里置灰。
 */
const dueDisabled = (d: Date) => {
  const s = draft.value?.periodStart
  const e = draft.value?.periodEnd
  if (!s || !e) return false
  const day = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
  return day < s || day > e
}

/** 一行四项是否填全（与提交校验同口径） */
const rowComplete = (row: EditRow) =>
  !!row.content.trim() && !!row.measure.trim() && !!row.dueDate && row.owners.length > 0

/** 缺格行加底色（校验后未填全的行）+ 类别块首行标记（块与块之间画稍深分隔线用） */
const rowClass = ({ row }: { row: EditRow }) => {
  const cls: string[] = []
  if (missingFields.value.has(row.key) && !rowComplete(row)) cls.push('is-missing-row')
  const spans = rowCatSpans.value.get(row.key)
  if (spans) cls.push('is-cat-block-start')
  return cls.join(' ')
}

/** 同能力项连续段（能力项/当前等级/目标等级三列合并用）：itemId → [起始下标, 跨度] */
const itemSpans = computed(() => {
  const spans = new Map<number, [number, number]>()
  const list = rows.value
  let i = 0
  while (i < list.length) {
    const itemId = list[i].itemId
    let j = i + 1
    while (j < list.length && list[j].itemId === itemId) j++
    spans.set(itemId, [i, j - i])
    i = j
  }
  return spans
})

/** 同能力项同类别连续段（721类型列合并用；点 + 加的行连续排在该段内）：`${itemId}|${category}` → [起始下标, 跨度] */
const catSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = rows.value
  let i = 0
  while (i < list.length) {
    const key = `${list[i].itemId}|${list[i].category}`
    let j = i + 1
    while (j < list.length && `${list[j].itemId}|${list[j].category}` === key) j++
    spans.set(key, [i, j - i])
    i = j
  }
  return spans
})

/** 行 key → 是否类别块首行（块边界分隔线用；给该行打 is-cat-block-start 类） */
const rowCatSpans = computed(() => {
  const map = new Map<number, boolean>()
  for (const [, [start]] of catSpans.value) {
    map.set(rows.value[start].key, true)
  }
  return map
})

/** 前四列（能力项/当前等级/目标等级/721类型）不参与隔行底色（2026-12-21 用户定） */
const planCellClass = ({ columnIndex }: { columnIndex: number }) =>
  columnIndex < 4 ? 'col-plain' : ''

/**
 * el-table 合并单元格（2026-12-25 用户定）：
 * 能力项(0)/当前等级(1)/目标等级(2) 按同能力项合并；721类型(3) 按同能力项+同类别合并。
 */
const planSpanMethod = ({ rowIndex, columnIndex }: { rowIndex: number; columnIndex: number }) => {
  const row = rows.value[rowIndex]
  if (!row) return [1, 1]
  if (columnIndex === 3) {
    const span = catSpans.value.get(`${row.itemId}|${row.category}`)
    if (!span) return [1, 1]
    const [start, count] = span
    return rowIndex === start ? [count, 1] : [0, 0]
  }
  if (columnIndex !== 0 && columnIndex !== 1 && columnIndex !== 2) return [1, 1]
  const span = itemSpans.value.get(row.itemId)
  if (!span) return [1, 1]
  const [start, count] = span
  if (rowIndex === start) return [count, 1]
  return [0, 0]
}

/** 校验高亮：该行在缺格名单里且对应字段当前仍为空（填上即灭） */
const isMissing = (row: EditRow, field: 'content' | 'measure' | 'dueDate' | 'owners') => {
  if (!missingFields.value.has(row.key)) return false
  if (field === 'owners') return row.owners.length === 0
  if (field === 'dueDate') return !row.dueDate
  if (field === 'content') return !row.content.trim()
  return !row.measure.trim()
}

/**
 * 行增删（2026-12-25 一对一版）：一行 = 一条行动，「+加一行」在该行下方插同能力项同类别的新行；
 * 每个能力项每类别至少保留 1 行（删到 1 行不给删），增删即触发该能力项自动保存。
 */
const siblingCount = (row: EditRow) =>
  rows.value.filter(r => r.itemId === row.itemId && r.category === row.category).length

const addRowAfter = (row: EditRow) => {
  const idx = rows.value.findIndex(r => r.key === row.key)
  if (idx < 0) return
  const newRow: EditRow = {
    key: keySeq++,
    itemId: row.itemId,
    itemName: row.itemName,
    currentLevelName: row.currentLevelName,
    targetLevelName: row.targetLevelName,
    category: row.category,
    content: '',
    measure: '',
    dueDate: undefined,
    owners: [],
  }
  rows.value.splice(idx + 1, 0, newRow)
  scheduleSave(row.itemId)
}

const removeRow = (row: EditRow) => {
  if (siblingCount(row) <= 1) return
  const itemId = row.itemId
  rows.value = rows.value.filter(r => r.key !== row.key)
  scheduleSave(itemId)
}

/**
 * 固定网格回填（2026-12-25 一对一版）：每个能力项固定展开在岗历练/他人辅导/课堂学习三行。
 * 能力项级暂存优先于正式草稿；同能力项同类别多条草稿逐条一行（旧版一行的多行内容拆回多行，
 * 共用的衡量/责任人/时间带到第一行，其余行留空待填）。
 */
const hydrate = (d: IdpMyDraft) => {
  missingFields.value.clear()
  clearSaveTimers()
  lastSavedSig.clear()
  saveFailed.value = new Set()
  savingItems.value = new Set()
  savedAt.value = {}
  const out: EditRow[] = []
  const toRow = (
    pi: { itemId: number; itemName: string; currentLevelName?: string; targetLevelName?: string },
    cat: 1 | 2 | 3,
    hit?: IdpMyDraft['items'][number],
  ): EditRow => ({
    key: keySeq++,
    itemId: pi.itemId,
    itemName: pi.itemName,
    currentLevelName: pi.currentLevelName,
    targetLevelName: pi.targetLevelName,
    category: cat,
    content: (hit?.content ?? '').trim(),
    measure: hit?.measure ?? '',
    dueDate: hit?.dueDate,
    owners: (hit?.owners ?? []).map(o => ({ resourceId: o.resourceId, name: o.name })),
  })
  const cacheByItem = new Map<number, IdpMyDraft['items']>()
  for (const c of d.caches ?? []) {
    cacheByItem.set(c.itemId, c.items)
    if (c.updateTime) savedAt.value[c.itemId] = c.updateTime.slice(11, 16)
  }
  for (const pi of d.planItems) {
    const cached = cacheByItem.get(pi.itemId)
    const source = cached ?? d.items
    for (const cat of CATS) {
      const hits = source.filter(it => it.itemId === pi.itemId && it.category === cat)
      if (!hits.length) {
        out.push(toRow(pi, cat))
        continue
      }
      // 旧版一行的多行内容拆回多行：衡量/责任人/时间带第一行，其余行留空
      const first = hits[0]
      const extraLines = (first.content ?? '').split('\n').map(s => s.trim()).filter(Boolean)
      out.push(toRow(pi, cat, { ...first, content: extraLines[0] ?? '' }))
      for (const line of extraLines.slice(1)) {
        out.push({ ...toRow(pi, cat), content: line })
      }
      for (const hit of hits.slice(1)) out.push(toRow(pi, cat, hit))
    }
  }
  for (const it of d.items) {
    if (out.some(r => r.itemId === it.itemId && r.category === it.category)) continue
    let pi = d.planItems.find(p => p.itemId === it.itemId)
    if (!pi) {
      pi = {
        id: -keySeq++, sort: 999, itemId: it.itemId, itemName: it.itemName,
        currentLevelName: undefined, targetLevelName: it.targetLevelName,
      }
      d.planItems.push(pi)
    }
    out.push(toRow(pi, it.category, it))
  }
  rows.value = out
  for (const id of new Set(out.map(r => r.itemId))) lastSavedSig.set(id, sigOf(id))
}

const load = async () => {
  loading.value = true
  try {
    const d = await getIdpMyDraft(planId.value)
    editing.value = false
    hydrate(d)
    draft.value = d
  } finally {
    loading.value = false
  }
}

// ------------------------------------------------ 能力项级自动暂存（与旧页同口径）

/** 一个能力项的行数据 → 暂存接口入参（一行一条存，按项覆盖） */
const groupCacheItems = (itemId: number): IdpDraftCacheItemRequest[] =>
  rows.value.filter(r => r.itemId === itemId).map(r => ({
    category: r.category,
    content: r.content.trim(),
    measure: r.measure.trim(),
    dueDate: r.dueDate || undefined,
    ownerIds: r.owners.map(o => o.resourceId),
  }))

const sigOf = (itemId: number) => JSON.stringify(groupCacheItems(itemId))

const toggleFlag = (setRef: { value: Set<number> }, id: number, on: boolean) => {
  const next = new Set(setRef.value)
  if (on) next.add(id)
  else next.delete(id)
  setRef.value = next
}

const clearSaveTimers = () => {
  for (const t of saveTimers.values()) window.clearTimeout(t)
  saveTimers.clear()
}

const scheduleSave = (itemId: number, delay = 500) => {
  if (autosaveStopped) return
  const old = saveTimers.get(itemId)
  if (old !== undefined) window.clearTimeout(old)
  saveTimers.set(itemId, window.setTimeout(() => {
    saveTimers.delete(itemId)
    void saveItemNow(itemId)
  }, delay))
}

const onFieldChange = (row: EditRow) => scheduleSave(row.itemId)

const saveItemNow = async (itemId: number): Promise<void> => {
  if (autosaveStopped) return
  if (savingItems.value.has(itemId)) {
    scheduleSave(itemId, 300)
    return
  }
  const items = groupCacheItems(itemId)
  const sig = JSON.stringify(items)
  if (lastSavedSig.get(itemId) === sig) return
  toggleFlag(savingItems, itemId, true)
  const task = (async () => {
    try {
      const saved = await cacheIdpDraftItem(planId.value, { itemId, items })
      lastSavedSig.set(itemId, sig)
      savedAt.value = { ...savedAt.value, [itemId]: hmOf(saved) }
      toggleFlag(saveFailed, itemId, false)
    } catch {
      toggleFlag(saveFailed, itemId, true)
    } finally {
      toggleFlag(savingItems, itemId, false)
      inflight.delete(itemId)
    }
  })()
  inflight.set(itemId, task)
  await task
}

const saveFailedCount = computed(() => saveFailed.value.size)
const saveStateText = computed(() => {
  if (!rows.value.length) return ''
  if (savingItems.value.size) return '保存中…'
  if (saveFailed.value.size) return `有 ${saveFailed.value.size} 项未保存，改动后会自动重试`
  const times = Object.values(savedAt.value).filter(Boolean)
  if (!times.length) return ''
  return `已自动暂存 ${times[times.length - 1]}`
})

onBeforeUnmount(() => {
  autosaveStopped = true
  clearSaveTimers()
})

onMounted(load)

const withdraw = async () => {
  acting.value = true
  try {
    await withdrawIdpDraft(planId.value)
    ElMessage.success('已撤回，可重新编辑')
    editing.value = true
    autosaveStopped = false
    for (const id of new Set(rows.value.map(r => r.itemId))) lastSavedSig.set(id, sigOf(id))
  } finally {
    acting.value = false
  }
}

const submit = async () => {
  if (!rows.value.length) {
    ElMessage.warning('尚未选择能力项，无法提交发展计划')
    return
  }
  const missingLabels = { content: '具体行动/学习内容', measure: '衡量标准', dueDate: '计划完成时间', owners: '责任人' }
  const missing: string[] = []
  for (const r of rows.value) {
    const lacks: string[] = []
    if (!r.content.trim()) lacks.push(missingLabels.content)
    if (!r.measure.trim()) lacks.push(missingLabels.measure)
    if (!r.dueDate) lacks.push(missingLabels.dueDate)
    if (!r.owners.length) lacks.push(missingLabels.owners)
    if (lacks.length) {
      missingFields.value.add(r.key)
      missing.push(`${r.itemName}（${CAT_NAMES[r.category]}）缺：${lacks.join('、')}`)
    }
  }
  if (missing.length) {
    rows.value.find(r => missingFields.value.has(r.key))
    ElMessage.warning(`还有 ${missing.length} 条明细未填全：${missing[0]}`)
    return
  }
  missingFields.value.clear()
  autosaveStopped = true
  clearSaveTimers()
  await Promise.all([...inflight.values()].map(p => p.catch(() => undefined)))
  submitting.value = true
  try {
    await submitIdpDraft(planId.value, {
      items: rows.value.map(r => ({
        itemId: r.itemId,
        itemName: r.itemName,
        targetLevelName: r.targetLevelName,
        category: r.category,
        content: r.content.trim(),
        measure: r.measure.trim(),
        dueDate: r.dueDate!,
        ownerIds: r.owners.map(o => o.resourceId),
      })),
    })
    ElMessage.success('发展计划已提交')
    // 提交后回待办首页（IDP 独立菜单 /idp/todo），用户定 2026-12-23
    router.replace('/idp/todo')
  } catch (e) {
    autosaveStopped = false
    throw e
  } finally {
    submitting.value = false
  }
}

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')
const hmOf = (s?: string) => {
  if (s && s.length >= 16) return s.replace('T', ' ').slice(11, 16)
  const d = new Date()
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}
</script>

<style scoped>
.idp-fill-table-page {
  width: 100%;
  padding: 0 0 40px;
  box-sizing: border-box;
}
.idp-ft-head {
  margin-bottom: 14px;
}
.idp-ft-title {
  font-size: 20px;
  font-weight: 600;
  margin: 8px 0 4px;
}
.idp-ft-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0;
}
.idp-ft-meta {
  font-size: 12px;
  color: var(--color-text-tertiary, #86909c);
  margin: 2px 0 0;
}
.idp-ft-role {
  color: var(--color-primary, #2563eb);
}
.idp-ft-hint {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-ft-tip {
  background: var(--color-primary-light, #eff4ff);
  border-radius: 8px;
  padding: 10px 14px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  line-height: 1.7;
  margin: 0 0 14px;
}
.idp-ft-table {
  width: 100%;
}
.idp-ft-table :deep(.el-table__cell) {
  vertical-align: top;
}
/* 指定列：上下居中、左右居左（2026-12-19 用户定）— 能力项 / 721类型 / 当前等级 / 目标等级 / 责任人 / 计划完成时间 */
.idp-ft-table :deep(td.col-mid),
.idp-ft-table :deep(td.col-mid .cell) {
  vertical-align: middle;
  text-align: left;
}
.idp-ft-table :deep(.el-table__cell) .cell {
  word-break: break-word;
}
/* 相邻行底色区分（2026-12-19 用户定）：按「能力项 + 721 类型」这一行交替（浅蓝 #e8f1fc）；
   前四列（col-plain）不参与隔行底色，固定白底（2026-12-21 用户定）；
   鼠标悬浮不变色（2026-12-21 用户定）：把 Element 的 hover 底色变量置为透明，
   隔行行的浅蓝由下方规则保住 */
.idp-ft-table {
  --el-table-row-hover-bg-color: transparent;
}
.idp-ft-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell:not(.col-plain)) {
  background: #e8f1fc;
}
.idp-ft-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell.col-plain) {
  background: #ffffff;
}
.idp-ft-item-name {
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-ft-cat {
  display: inline-block;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 4px;
  white-space: nowrap;
}
.idp-ft-cat.is-cat-1 {
  color: #1d4ed8;
  background: #e8f1ff;
}
.idp-ft-cat.is-cat-2 {
  color: #008c1e;
  background: #e8ffea;
}
.idp-ft-cat.is-cat-3 {
  color: #d25f00;
  background: #fff7e8;
}
/* 721类型格内的加行图标（2026-12-25 用户定）：文字后跟 +（加一条行动） */
.idp-ft-cat-ops {
  display: inline-flex;
  align-items: center;
  margin-left: 6px;
  vertical-align: middle;
}
.idp-ft-cat-add {
  cursor: pointer;
  font-size: 14px;
  color: var(--color-primary, #2563eb);
}
.idp-ft-cat-add:hover {
  opacity: 0.75;
}
/* 类别块与块之间的稍深分隔线（2026-12-25 用户定）：块首行在 721类型列到操作列画深色上边框，
   块内行间仍是默认浅线；第一行不是块边界（上面有表头线），排除掉 */
.idp-fill-table-page .idp-ft-table
  :deep(tr.el-table__row.is-cat-block-start:not(:first-child) td.el-table__cell:not(.col-plain)) {
  border-top: 2px solid #8a93a6;
}
.idp-ft-level {
  font-size: 12px;
  color: #4e5969;
}
.idp-ft-level.is-target {
  color: var(--color-primary, #2563eb);
}
.idp-ft-content-line {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-bottom: 6px;
}
.idp-ft-content-line :deep(.el-textarea) {
  flex: 1;
  min-width: 0;
}
.idp-ft-content-idx {
  flex-shrink: 0;
  min-width: 16px;
  padding-top: 5px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  text-align: right;
  white-space: nowrap;
}
/* 缺格高亮与旧页同款：内描边红框，填上即灭 */
.idp-fill-table-page :deep(.el-textarea.is-missing .el-textarea__inner),
.idp-fill-table-page :deep(.el-input.is-missing .el-input__wrapper),
.idp-fill-table-page :deep(.el-date-editor.is-missing) {
  box-shadow: 0 0 0 1px #f56c6c inset;
}
.idp-fill-table-page :deep(.idp-owner-search.is-missing .el-input__wrapper) {
  box-shadow: 0 0 0 1px #f56c6c inset;
}
.idp-fill-table-page .idp-ft-table :deep(tr.el-table__row.is-missing-row td.el-table__cell) {
  background: #fff8f8;
}
.idp-ft-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 14px;
  flex-wrap: wrap;
}
.idp-ft-save-state {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-ft-save-state.is-failed {
  color: var(--color-danger, #f53f3f);
}
.idp-ft-note {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
</style>