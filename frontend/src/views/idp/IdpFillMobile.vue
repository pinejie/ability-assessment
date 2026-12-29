<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <button class="m-back" aria-label="返回" @click="router.back()">‹</button>
      <div class="m-idp-head-main">
        <h1>填写发展计划</h1>
        <p v-if="draft" class="m-idp-sub">
          {{ planTitle }} · {{ draft.authorRole === 1 ? '本人视角' : '上级视角' }}
        </p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else-if="draft">
      <!-- 互不可见规则的交互表达（与 PC 版同一句） -->
      <p class="m-idp-tip">
        {{ draft.authorRole === 1
          ? '您正在填写自己的版本，上级版本将在合并时对比。'
          : '您正在填写上级版本，本人版本将在合并时对比。' }}
      </p>

      <!-- 已提交（未撤回）：锁定回执 -->
      <template v-if="draft.submitTime && !editing">
        <div class="m-idp-card m-idp-lock">
          <p class="m-lock-title">发展计划已提交</p>
          <p class="m-lock-sub">提交于 {{ fmt(draft.submitTime) }}</p>
          <p class="m-lock-sub">
            {{ draft.canWithdraw === false ? '终稿已生效，不可再修改' : '合并生效前可撤回重新编辑' }}
          </p>
          <button v-if="draft.canWithdraw !== false" class="m-idp-action is-plain" :disabled="acting"
                  @click="withdraw">撤回重新编辑</button>
          <button class="m-idp-action is-plain"
                  @click="router.replace(`/m/idp/plan/${planId}${maskSelf ? '?maskSelf=1' : ''}`)">
            返回详情
          </button>
        </div>
      </template>

      <!-- 编辑态（2026-12-19 用户定，能力项分组版）：按能力项分组，组标题带当前等级 → 目标等级；
           每个能力项下固定三条数据（在岗历练/他人辅导/课堂学习）；每条数据字段带 label；
           具体行动/学习内容一对多（至少 1 条，可增删）。 -->
      <template v-else>
        <p class="m-idp-note m-7020-tip">
          能力项已在第一部分选好；每个能力项按 70-20-10 分三类（在岗历练、他人辅导、课堂学习）。
          一行 = 一条具体行动/学习内容，<b>衡量标准、责任人、计划完成时间按行各填各的</b>（全部必填）。
          填到一半会自动暂存（离开输入框或选完日期/责任人即保存本能力项），下次进入自动带回。
        </p>
        <div v-if="groups.length" class="m-fill-groups">
          <div
            v-for="(group, gi) in groups"
            :id="`m-fill-group-${group.itemId}`"
            :key="group.itemId"
            class="m-fill-group"
            :class="[gi % 2 === 1 ? 'is-alt' : '', isCollapsed(group.itemId) ? 'is-collapsed' : '']"
          >
            <div class="m-fill-group-head-row">
              <button
                type="button"
                class="m-fill-group-head"
                :aria-expanded="!isCollapsed(group.itemId)"
                @click="toggleGroup(group.itemId)"
              >
                <span class="m-fill-group-caret" :class="{ 'is-open': !isCollapsed(group.itemId) }">▸</span>
                <span class="m-fill-group-idx" :class="gi % 2 === 1 ? 'is-alt' : ''">能力项 {{ gi + 1 }}</span>
                <b class="m-fill-group-name">{{ group.itemName }}</b>
                <span class="m-fill-level is-current">当前：{{ group.currentLevelName || '暂无' }}</span>
                <span class="m-fill-level-arrow">→</span>
                <span class="m-fill-level is-target">目标：{{ group.targetLevelName || '—' }}</span>
              </button>
              <span
                class="m-fill-group-progress"
                :class="{
                  'is-done': groupDone(group) === group.rows.length,
                  'is-missing': groupHasMissing(group),
                }"
              >
                已填 {{ groupDone(group) }}/{{ group.rows.length }}
              </span>
              <span
                v-if="savingItems.has(group.itemId) || saveFailed.has(group.itemId) || savedAt[group.itemId]"
                class="m-fill-group-saved"
                :class="{ 'is-failed': saveFailed.has(group.itemId) }"
              >
                {{ savingItems.has(group.itemId) ? '保存中…'
                  : saveFailed.has(group.itemId) ? '未保存'
                  : `已保存 ${savedAt[group.itemId]}` }}
              </span>
            </div>
            <div v-show="!isCollapsed(group.itemId)" class="m-fill-group-body">
              <div
                v-for="row in group.rows"
                :key="row.key"
                class="m-fill-row"
                :class="`is-cat-${row.category}`"
              >
                <div class="m-fill-row-head">
                  <span class="m-row-cat" :class="`is-cat-${row.category}`">{{ CAT_NAMES[row.category] }}</span>
                  <!-- 删行（2026-12-25 用户定）：非首行在类别标签旁显示 ×；加行按钮在组尾 -->
                  <span v-if="siblingCount(row) > 1" class="m-row-cat-del"
                        @click="removeRow(row)">×</span>
                </div>

                <div class="m-fill-field">
                  <label class="m-fill-label">具体行动/学习内容</label>
                  <!-- 一行一条行动（2026-12-25 一对一版）：衡量/责任人/时间按行各填 -->
                  <textarea v-model="row.content" class="m-idp-native-textarea"
                            :class="{ 'is-missing': isMissing(row, 'content') }"
                            v-autosize="4"
                            maxlength="500" rows="1" placeholder="一条填一件事"
                            @change="onFieldChange(row)"></textarea>
                </div>

                <div class="m-fill-field">
                  <label class="m-fill-label">衡量标准</label>
                  <textarea v-model="row.measure" class="m-idp-native-textarea"
                            :class="{ 'is-missing': isMissing(row, 'measure') }"
                            v-autosize="4"
                            maxlength="200" rows="1" placeholder="衡量标准（必填）"
                            @change="onFieldChange(row)"></textarea>
                </div>

                <div class="m-fill-field">
                  <label class="m-fill-label">责任人</label>
                  <!-- 责任人：搜索选人 + 已选标签 -->
                  <div class="m-owner-box" :class="{ 'is-missing': isMissing(row, 'owners') }">
                    <div class="m-owner-tags" v-if="row.owners.length">
                      <span v-for="o in row.owners" :key="o.resourceId" class="m-owner-tag"
                            @click="removeOwner(row, o.resourceId)">
                        {{ o.name }} ×
                      </span>
                    </div>
                    <input v-model="row.ownerKeyword" class="m-owner-input"
                           :placeholder="row.owners.length ? '继续添加' : '责任人（搜索姓名）'"
                           @input="onOwnerInput(row)" @focus="onOwnerInput(row)">
                    <ul v-if="row.ownerOptions.length" class="m-owner-list">
                      <li v-for="p in row.ownerOptions" :key="p.id"
                          @mousedown.prevent="pickOwner(row, p)">
                        {{ p.lastname }}
                        <small v-if="p.departmentName"> {{ p.departmentName }}</small>
                      </li>
                    </ul>
                  </div>
                </div>

                <div class="m-fill-field">
                  <label class="m-fill-label">计划完成时间</label>
                  <input v-model="row.dueDate" class="m-idp-native-input m-due"
                         :class="{ 'is-missing': isMissing(row, 'dueDate') }"
                         type="date" aria-label="计划完成时间"
                         :min="draft?.periodStart" :max="draft?.periodEnd"
                         @change="onFieldChange(row)">
                </div>
              </div>
              <div class="m-fill-addrow">
                <button class="m-fill-add-line" @click="addRowAfter(group.rows[group.rows.length - 1])">
                  + 加一条行动（同上一条类别）
                </button>
              </div>
            </div>
          </div>
        </div>

        <button class="m-idp-action is-primary" :disabled="submitting || !rows.length" @click="submit">
          {{ submitting ? '提交中…' : '提交发展计划' }}
        </button>
        <p class="m-idp-note">一行一条行动，衡量标准/责任人/计划完成时间按条各填；双方提交后自动进入合并。</p>
      </template>
    </template>

    <div v-else class="m-idp-empty">计划不存在或无权查看。</div>
  </div>
</template>

<script setup lang="ts">
/**
 * M2.2 发展计划填写（移动，2026-12-17 补齐）：PC 版 IdpFill 的 H5 等价页。
 * 结构对齐 PC（能力项为主轴，培养类别按需选用，2026-12-13 起 70-20-10 仅作搭配参考），
 * 行 = 内容/衡量/完成时间/责任人四必填；校验口径与 PC 完全一致（缺格红框、单一类别软提示、
 * 提交后锁定 + 一次性撤回）。
 * 原生控件 + 手机排版；责任人搜索直接调 /search/resources，适配手机宽度。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'
import { cacheIdpDraftItem, getIdpMyDraft, submitIdpDraft, withdrawIdpDraft } from '@/api/idp'
import { vAutosize } from '@/utils/autosizeTextarea'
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
  owners: { resourceId: number; name: string }[]
  ownerKeyword: string
  ownerOptions: { id: number; lastname: string; departmentName?: string }[]
}

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.id))
/** 我的发展链路进来的脱敏口径（2026-12-15）：回详情时原样带回；菜单/推送进来则无 */
const maskSelf = computed(() => route.query.maskSelf === '1')

const loading = ref(true)
const draft = ref<IdpMyDraft | null>(null)
const rows = ref<EditRow[]>([])
const editing = ref(false)
const submitting = ref(false)
const acting = ref(false)
/** 校验未过的明细行（key 集合）：行内缺格输入框标红 */
const missingFields = ref<Set<number>>(new Set())
/** 折叠起来的能力项（itemId 集合）：手风琴——同一时间最多展开一个，默认展开第一个未填完的 */
const collapsedIds = ref<Set<number>>(new Set())
/** 能力项级暂存：最近保存时间（itemId → HH:mm），从 myDraft.caches 回显 */
const savedAt = ref<Record<number, string>>({})
/** 正在自动保存的能力项（组头显示「保存中…」） */
const savingItems = ref<Set<number>>(new Set())
/** 最近一次自动保存失败的能力项（组头显示「未保存」，下次改动重试） */
const saveFailed = ref<Set<number>>(new Set())
/** 自动保存合并计时器（itemId → timer）与上次已保存内容签名（用于跳过无变化/重复保存） */
const saveTimers = new Map<number, number>()
const lastSavedSig = new Map<number, string>()
/** 进行中的保存任务（提交前等待，避免自动保存与正式提交撞车报「已提交」） */
const inflight = new Map<number, Promise<void>>()
/** 提交中/已离开页面：停止自动保存（提交成功后暂存由后端清掉） */
let autosaveStopped = false
let keySeq = 1

/** 页头（2026-12-16 体验补）：计划名 · 培养对象 · 周期 */
const planTitle = computed(() => {
  const d = draft.value
  if (!d) return `计划 #${planId.value}`
  const parts: string[] = []
  if (d.planName) parts.push(d.planName)
  if (d.resourceName && d.authorRole === 2) parts.push(`培养对象 ${d.resourceName}`)
  const period = d.periodStart && d.periodEnd ? `${d.periodStart}~${d.periodEnd}` : ''
  if (period) parts.push(period)
  return parts.join(' · ')
})

/** 按能力项分组（保持能力项顺序）：一个能力项一块区域 */
const groups = computed(() => {
  const map = new Map<number, {
    itemId: number
    itemName: string
    currentLevelName?: string
    targetLevelName?: string
    rows: EditRow[]
  }>()
  for (const r of rows.value) {
    let g = map.get(r.itemId)
    if (!g) {
      g = {
        itemId: r.itemId,
        itemName: r.itemName,
        currentLevelName: r.currentLevelName,
        targetLevelName: r.targetLevelName,
        rows: [],
      }
      map.set(r.itemId, g)
    }
    g.rows.push(r)
  }
  return [...map.values()]
})

/** 一行四项是否填全（与提交校验同口径） */
const rowComplete = (row: EditRow) =>
  !!row.content.trim() && !!row.measure.trim() && !!row.dueDate && row.owners.length > 0

/** 该能力项已填全的行数（组标题右侧进度「已填 x/3」） */
const groupDone = (group: { rows: EditRow[] }) => group.rows.filter(rowComplete).length

/** 该能力项下是否有校验未过且仍未填全的行（填好即灭，用于折叠块标题标红提示） */
const groupHasMissing = (group: { rows: EditRow[] }) =>
  group.rows.some(r => missingFields.value.has(r.key) && !rowComplete(r))

const isCollapsed = (itemId: number) => collapsedIds.value.has(itemId)

/** 只展开 itemId 这一项，其余全部收起（手风琴：同一时间最多展开一个能力项） */
const expandOnly = (itemId: number) => {
  const ids = new Set(rows.value.map(r => r.itemId))
  ids.delete(itemId)
  collapsedIds.value = ids
}

const toggleGroup = (itemId: number) => {
  if (collapsedIds.value.has(itemId)) {
    expandOnly(itemId)
    return
  }
  // 点的是当前展开项 → 收起（全部折叠）
  collapsedIds.value = new Set(rows.value.map(r => r.itemId))
}

/** 折叠默认值：只展开第一个未填完的能力项；全部填完则展开第一个 */
const initCollapsed = () => {
  const seen: number[] = []
  const doneByItem = new Map<number, boolean>()
  for (const r of rows.value) {
    if (!seen.includes(r.itemId)) {
      seen.push(r.itemId)
      doneByItem.set(r.itemId, true)
    }
    if (!rowComplete(r)) doneByItem.set(r.itemId, false)
  }
  const firstOpen = seen.find(id => !doneByItem.get(id)) ?? seen[0]
  collapsedIds.value = new Set(seen.filter(id => id !== firstOpen))
}

/** 校验高亮：该行在缺格名单里且对应字段当前仍为空（填上即灭） */
const isMissing = (row: EditRow, field: 'content' | 'measure' | 'dueDate' | 'owners') => {
  if (!missingFields.value.has(row.key)) return false
  if (field === 'owners') return row.owners.length === 0
  if (field === 'dueDate') return !row.dueDate
  if (field === 'content') return !row.content.trim()
  return !row.measure.trim()
}

/** 行增删（2026-12-25 一对一版）：每能力项每类别至少留 1 行，删到 1 行不给删 */
const siblingCount = (row: EditRow) =>
  rows.value.filter(r => r.itemId === row.itemId && r.category === row.category).length

/** 在指定行下方插同能力项同类别的新行（组尾按钮取组内最后一行，即「同上一条类别」） */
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
    ownerKeyword: '',
    ownerOptions: [],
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

/** 责任人搜索：与 ResourceAutocomplete 同一接口，按行内嵌下拉（手机上比浮层好用） */
const onOwnerInput = async (row: EditRow) => {
  const kw = row.ownerKeyword.trim()
  if (!kw) {
    row.ownerOptions = []
    return
  }
  try {
    const res = await request.get(`/search/resources?keyword=${encodeURIComponent(kw)}&pageSize=8`)
    row.ownerOptions = res.list || []
  } catch {
    row.ownerOptions = []
  }
}

const pickOwner = (row: EditRow, p: { id: number; lastname: string }) => {
  if (row.owners.some(o => o.resourceId === p.id)) return
  row.owners = [...row.owners, { resourceId: p.id, name: p.lastname }]
  row.ownerKeyword = ''
  row.ownerOptions = []
  scheduleSave(row.itemId)
}

const removeOwner = (row: EditRow, id: number) => {
  row.owners = row.owners.filter(o => o.resourceId !== id)
  scheduleSave(row.itemId)
}

/**
 * 固定网格回填（2026-12-25 一对一版）：能力项已在第一部分选好，每个能力项固定展开
 * 在岗历练/他人辅导/课堂学习三行。已有草稿按（能力项, 类别）回填，同类别多条逐条一行；
 * 旧版一行的多行内容拆回多行（衡量/责任人/时间带第一行）；不在能力项清单里的旧行追加为单独一格。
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
    ownerKeyword: '',
    ownerOptions: [],
  })
  // 能力项级暂存优先于正式草稿（2026-12-19「保存本项」）
  const cacheByItem = new Map<number, IdpMyDraft['items']>()
  for (const c of d.caches ?? []) {
    cacheByItem.set(c.itemId, c.items)
    if (c.updateTime) savedAt.value[c.itemId] = c.updateTime.slice(11, 16)
  }
  for (const pi of d.planItems) {
    const source = cacheByItem.get(pi.itemId) ?? d.items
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
  // 初始签名：回填后的状态即「已保存/无变化」基线，未改动时不发保存请求
  for (const id of new Set(out.map(r => r.itemId))) lastSavedSig.set(id, sigOf(id))
  initCollapsed()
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

// ------------------------------------------------ 能力项级自动暂存（2026-12-19）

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

/** 字段改动（change/失焦、选日期、选责任人、增删明细）：同一能力项 500ms 内合并成一次保存 */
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

/** 保存一个能力项：内容与上次已保存一致则跳过；失败组头显示「未保存」，下次改动重试 */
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
      // 请求拦截器已弹错误提示；组头显示「未保存」，下次改动再试（不打断填写）
      toggleFlag(saveFailed, itemId, true)
    } finally {
      toggleFlag(savingItems, itemId, false)
      inflight.delete(itemId)
    }
  })()
  inflight.set(itemId, task)
  await task
}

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
  // 2026-12-19 用户定：能力项 × 三类固定网格，每一行四项（内容/衡量标准/责任人/完成时间）
  // 全部必填，缺格逐个点名并标红；不再有「类别单一」软提示（三类固定展开，天然齐全）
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
    // 校验失败（手风琴）：只展开第一个缺格的能力项并滚过去；其余缺格组靠标题红标提示
    const firstMissingItem = rows.value.find(r => missingFields.value.has(r.key))?.itemId ?? null
    if (firstMissingItem !== null) {
      expandOnly(firstMissingItem)
      document.getElementById(`m-fill-group-${firstMissingItem}`)
        ?.scrollIntoView({ behavior: 'smooth', block: 'start' })
    }
    ElMessage.warning(`还有 ${missing.length} 条明细未填全：${missing[0]}`)
    return
  }
  missingFields.value.clear()
  // 提交前停掉自动暂存并等在途的保存收尾，避免保存请求和正式提交打架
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
        // 一行一条行动（2026-12-25 一对一版），不再拼多行
        content: r.content.trim(),
        measure: r.measure.trim(),
        dueDate: r.dueDate!,
        ownerIds: r.owners.map(o => o.resourceId),
      })),
    })
    ElMessage.success('发展计划已提交')
    // 提交后统一回「我的发展」（待办所在地），用户定稿 2026-12-18
    router.replace('/m/idp/todo')
  } catch (e) {
    // 提交失败：页面仍可编辑，恢复自动暂存
    autosaveStopped = false
    throw e
  } finally {
    submitting.value = false
  }
}

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')
/** 保存时间取 HH:mm（后端回 yyyy-MM-dd HH:mm:ss；异常时用本地时间兜底） */
const hmOf = (s?: string) => {
  if (s && s.length >= 16) return s.replace('T', ' ').slice(11, 16)
  const d = new Date()
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}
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
  margin-bottom: 14px;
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
  color: var(--color-text, #1d2129);
  line-height: 1.3;
}
.m-idp-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-loading {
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
.m-cat-block {
  margin-bottom: 6px;
}
.m-cat-title {
  font-size: 15px;
  font-weight: 600;
  margin: 8px 2px;
  padding-left: 8px;
  border-left: 3px solid var(--color-primary, #2563eb);
  color: var(--color-text, #1d2129);
}
.m-item-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.m-item-name {
  font-size: 14px;
  color: var(--color-text, #1d2129);
}
.m-item-target {
  font-size: 12px;
  color: var(--color-primary, #2563eb);
  background: rgba(37, 99, 235, 0.08);
  border-radius: 4px;
  padding: 2px 6px;
}
.m-item-cat-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 10px 0 6px;
}
.m-7020-tip {
  background: var(--color-primary-light, #eff4ff);
  border-radius: 8px;
  padding: 10px 12px;
  color: var(--color-text-secondary, #4e5969);
  line-height: 1.7;
  text-align: left;
}
.m-item-empty {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  margin: 6px 0 0;
}
.m-row-cat {
  display: inline-block;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 4px;
  flex-shrink: 0;
}
.m-row-cat.is-cat-1 {
  color: #1d4ed8;
  background: #e8f1ff;
}
.m-row-cat.is-cat-2 {
  color: #008c1e;
  background: #e8ffea;
}
.m-row-cat.is-cat-3 {
  color: #d25f00;
  background: #fff7e8;
}
.m-cat-sheet-mask {
  position: fixed;
  inset: 0;
  background: rgba(29, 33, 41, 0.45);
  z-index: 20;
}
.m-cat-sheet {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  background: var(--color-card, #fff);
  border-radius: 14px 14px 0 0;
  padding: 16px 16px calc(16px + env(safe-area-inset-bottom));
  z-index: 21;
}
.m-cat-sheet-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
  margin: 0 0 10px;
  text-align: center;
}
.m-cat-sheet-item {
  display: block;
  width: 100%;
  text-align: left;
  border: none;
  background: none;
  font-family: inherit;
  padding: 12px 4px;
  border-bottom: 1px solid var(--color-border, #e5e6eb);
  font-size: 15px;
  color: var(--color-text, #1d2129);
  cursor: pointer;
}
.m-cat-sheet-item small {
  display: block;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  margin-top: 2px;
}
.m-cat-sheet-cancel {
  display: block;
  width: 100%;
  border: none;
  background: none;
  font-family: inherit;
  padding: 14px;
  font-size: 15px;
  color: var(--color-text-secondary, #4e5969);
  cursor: pointer;
}
.m-idp-link-btn {
  border: none;
  background: none;
  color: var(--color-primary, #2563eb);
  font-size: 13px;
  cursor: pointer;
  padding: 4px 2px;
}
/* 能力项分组（2026-12-19 用户定）：一个能力项一块区域；
   相邻分组交替底色 + 序号 + 左侧色条，一眼分清不同能力项 */
.m-fill-groups {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-bottom: 14px;
}
.m-fill-group {
  background: var(--color-card, #fff);
  border-left: 3px solid var(--color-primary, #2563eb);
  border-radius: 10px;
  padding: 12px 14px;
  box-shadow: 0 1px 3px rgba(29, 33, 41, 0.05);
}
.m-fill-group.is-alt {
  background: #f2f6fc;
  border-left-color: #ff7d00;
}
/* 组标题行（2026-12-19 自动暂存）：左=折叠开关，右=进度标+保存状态（保存中…/已保存 HH:mm/未保存） */
.m-fill-group-head-row {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  padding-bottom: 8px;
  margin-bottom: 10px;
  border-bottom: 1px solid var(--color-border, #e5e6eb);
}
.m-fill-group.is-collapsed .m-fill-group-head-row {
  padding-bottom: 0;
  margin-bottom: 0;
  border-bottom-color: transparent;
}
.m-fill-group.is-alt .m-fill-group-head-row {
  border-bottom-color: #d6e4fd;
}
.m-fill-group-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  flex: 1;
  min-width: 0;
  padding: 0;
  border: none;
  background: transparent;
  font: inherit;
  text-align: left;
  cursor: pointer;
  color: inherit;
}
.m-fill-group-caret {
  flex-shrink: 0;
  font-size: 11px;
  color: var(--color-text-muted, #86909c);
  transition: transform 0.15s;
}
.m-fill-group-caret.is-open {
  transform: rotate(90deg);
}
.m-fill-group-progress {
  flex-shrink: 0;
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 10px;
  background: #f2f3f5;
  color: #86909c;
  white-space: nowrap;
}
.m-fill-group-progress.is-done {
  background: #e8ffea;
  color: #008c1e;
}
.m-fill-group-progress.is-missing {
  background: #ffece8;
  color: #f53f3f;
}
.m-fill-group-saved {
  flex-shrink: 0;
  font-size: 11px;
  color: var(--color-text-muted, #86909c);
  white-space: nowrap;
}
.m-fill-group-saved.is-failed {
  color: var(--color-danger, #f53f3f);
}
.m-fill-group-idx {
  flex-shrink: 0;
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
  color: #2563eb;
  background: #eff4ff;
  white-space: nowrap;
}
.m-fill-group-idx.is-alt {
  color: #d25f00;
  background: #fff7e8;
}
.m-fill-group-name {
  font-size: 15px;
  color: var(--color-text, #1d2129);
  margin-right: 2px;
}
.m-fill-level {
  font-size: 11px;
  padding: 2px 6px;
  border-radius: 4px;
  white-space: nowrap;
}
.m-fill-level.is-current {
  color: #4e5969;
  background: #f2f3f5;
}
.m-fill-level.is-target {
  color: var(--color-primary, #2563eb);
  background: rgba(37, 99, 235, 0.08);
}
.m-fill-level-arrow {
  font-size: 11px;
  color: var(--color-text-muted, #86909c);
}
/* 组内每条数据（在岗历练/他人辅导/课堂学习）一张行卡片；
   浅蓝底分组里行卡片用白底，白底分组里行卡片用浅灰底，两层分清 */
.m-fill-row {
  background: var(--color-bg, #f5f7fa);
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 8px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 8px;
}
.m-fill-group.is-alt .m-fill-row {
  background: #ffffff;
  border-color: #d6e4fd;
}
/* 每条记录右侧色条（2026-12-19 用户定）：按记录类别着色，与行顶分类标签同色
   （在岗历练蓝 / 他人辅导绿 / 课堂学习橙），长卡片滚到下面也能辨出当前记录 */
.m-fill-row.is-cat-1,
.m-fill-group.is-alt .m-fill-row.is-cat-1 {
  border-right: 3px solid #1d4ed8;
}
.m-fill-row.is-cat-2,
.m-fill-group.is-alt .m-fill-row.is-cat-2 {
  border-right: 3px solid #008c1e;
}
.m-fill-row.is-cat-3,
.m-fill-group.is-alt .m-fill-row.is-cat-3 {
  border-right: 3px solid #d25f00;
}
.m-fill-row:last-child {
  margin-bottom: 0;
}
.m-fill-row-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
/* 字段 + label */
.m-fill-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.m-fill-label {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.m-fill-req {
  color: var(--color-danger, #f53f3f);
  margin-left: 4px;
}
/* 类别标签旁的删行 ×（2026-12-25 用户定）：非首行才显示 */
.m-row-cat-del {
  margin-left: 8px;
  color: var(--color-danger, #f53f3f);
  font-size: 16px;
  cursor: pointer;
  line-height: 1;
}
.m-fill-add-line {
  border: none;
  background: none;
  color: var(--color-primary, #2563eb);
  font-size: 13px;
  padding: 4px 0;
  cursor: pointer;
}
/* 组内加行按钮（2026-12-25 一对一版）：组体底部一枚，加同上一条类别的行 */
.m-fill-addrow {
  display: flex;
  padding: 4px 2px 2px;
}
.m-idp-native-input,
.m-idp-native-textarea {
  width: 100%;
  box-sizing: border-box;
  min-height: 40px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 6px 10px;
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  background: var(--color-card, #fff);
}
.m-idp-native-textarea {
  resize: vertical;
}
.m-due {
  min-height: 40px;
}
/* 缺格红框：填上即灭 */
.m-idp-native-input.is-missing,
.m-idp-native-textarea.is-missing,
.m-owner-box.is-missing {
  border-color: #f56c6c;
  box-shadow: 0 0 0 1px #f56c6c inset;
}
.m-owner-box {
  position: relative;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 6px 10px;
  background: var(--color-card, #fff);
}
.m-owner-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 4px;
}
.m-owner-tag {
  font-size: 12px;
  color: var(--color-primary, #2563eb);
  background: rgba(37, 99, 235, 0.08);
  border-radius: 4px;
  padding: 2px 8px;
  cursor: pointer;
}
.m-owner-input {
  width: 100%;
  box-sizing: border-box;
  border: none;
  outline: none;
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  background: transparent;
}
.m-owner-list {
  position: absolute;
  left: 0;
  right: 0;
  top: calc(100% + 4px);
  z-index: 10;
  margin: 0;
  padding: 4px 0;
  list-style: none;
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  box-shadow: 0 4px 12px rgba(29, 33, 41, 0.12);
  max-height: 240px;
  overflow-y: auto;
}
.m-owner-list li {
  padding: 10px 12px;
  font-size: 14px;
  color: var(--color-text, #1d2129);
  cursor: pointer;
}
.m-owner-list li small {
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
}
.m-owner-list li:active {
  background: var(--color-bg, #f5f7fa);
}
.m-row-del {
  align-self: flex-end;
  border: none;
  background: none;
  color: #f56c6c;
  font-size: 13px;
  cursor: pointer;
  padding: 4px 2px;
}
.m-idp-action {
  display: block;
  width: 100%;
  min-height: 48px;
  margin: 14px 0;
  border: none;
  border-radius: 10px;
  font-size: 15px;
  cursor: pointer;
}
.m-idp-action.is-primary {
  background: var(--color-primary, #2563eb);
  color: #fff;
}
.m-idp-action.is-plain {
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  color: var(--color-text, #1d2129);
}
.m-idp-action:disabled {
  opacity: 0.6;
}
.m-idp-note {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  margin: 0;
  text-align: center;
}
/* 提交锁定回执 */
.m-idp-lock {
  text-align: center;
  padding: 24px 14px;
}
.m-lock-title {
  font-size: 16px;
  font-weight: 600;
  margin: 0 0 8px;
  color: var(--color-text, #1d2129);
}
.m-lock-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0 0 4px;
}
.m-idp-lock .m-idp-action {
  margin: 10px 0 0;
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
</style>
