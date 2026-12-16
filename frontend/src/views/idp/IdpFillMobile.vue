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
            {{ draft.withdrawUsed ? '撤回已用过，不可再撤回' : '在进入合并前可撤回一次重新编辑' }}
          </p>
          <button v-if="!draft.withdrawUsed" class="m-idp-action is-plain" :disabled="acting"
                  @click="withdraw">撤回重新编辑</button>
          <button class="m-idp-action is-plain"
                  @click="router.replace(`/m/idp/plan/${planId}${maskSelf ? '?maskSelf=1' : ''}`)">
            返回详情
          </button>
        </div>
      </template>

      <!-- 编辑态：能力项为主轴 → 明细小条（培养类别按需选用，70-20-10 仅作搭配参考） -->
      <template v-else>
        <p class="m-idp-note m-7020-tip">
          按 70-20-10 培养法则：<b>在岗历练是主体</b>，他人辅导、课堂学习按需搭配，不要求三类都填。
          完成时间须在计划周期内。
        </p>
        <div v-for="pi in draft.planItems" :key="pi.id" class="m-idp-card">
          <div class="m-item-head">
            <b class="m-item-name">{{ pi.itemName }}</b>
            <span v-if="pi.targetLevelName" class="m-item-target">{{ pi.targetLevelName }}</span>
          </div>
          <div class="m-item-cat-head">
            <span>培养明细（{{ rowsFor(pi.itemId).length }}）</span>
            <button class="m-idp-link-btn" @click="showCatPick(pi)">+ 添加（选类别）</button>
          </div>

          <div v-for="row in rowsFor(pi.itemId)" :key="row.key" class="m-fill-row">
            <span class="m-row-cat" :class="`is-cat-${row.category}`">{{ CAT_NAMES[row.category] }}</span>
            <textarea v-model="row.content" class="m-idp-native-textarea"
                      :class="{ 'is-missing': isMissing(row, 'content') }"
                      maxlength="500" rows="2"
                      placeholder="该类别下要做的培养动作，一条填一件事"></textarea>
            <input v-model="row.measure" class="m-idp-native-input"
                   :class="{ 'is-missing': isMissing(row, 'measure') }"
                   maxlength="200" placeholder="衡量标准（必填）">
            <input v-model="row.dueDate" class="m-idp-native-input m-due"
                   :class="{ 'is-missing': isMissing(row, 'dueDate') }"
                   type="date" aria-label="完成时间"
                   :min="draft?.periodStart" :max="draft?.periodEnd">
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
            <button class="m-row-del" @click="removeRow(row)">删除本条</button>
          </div>
          <p v-if="!rowsFor(pi.itemId).length" class="m-item-empty">还没有明细，点上方「添加」开始</p>
        </div>

        <button class="m-idp-action is-primary" :disabled="submitting" @click="submit">
          {{ submitting ? '提交中…' : '提交发展计划' }}
        </button>
        <p class="m-idp-note">培养类别按需选用；双方提交后自动进入合并。</p>
      </template>
    </template>

    <!-- 培养类别选择（+ 添加时弹出；点击遮罩关闭） -->
    <div v-if="catPickFor" class="m-cat-sheet-mask" @click.self="catPickFor = null">
      <div class="m-cat-sheet">
        <p class="m-cat-sheet-title">选培养类别 · {{ catPickFor.itemName }}</p>
        <button v-for="(name, c) in CAT_NAMES" :key="c" class="m-cat-sheet-item"
                @click="addRow(catPickFor, Number(c) as 1 | 2 | 3)">
          {{ name }}
          <small>{{ CAT_TIPS[Number(c)] }}</small>
        </button>
        <button class="m-cat-sheet-cancel" @click="catPickFor = null">取消</button>
      </div>
    </div>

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
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import { getIdpMyDraft, submitIdpDraft, withdrawIdpDraft } from '@/api/idp'
import type { IdpMyDraft } from '@/types/idp'

const CAT_NAMES: Record<number, string> = { 1: '在岗历练 (A)', 2: '他人辅导 (B)', 3: '课堂学习 (C)' }
/** 类别选择弹层里的一句话说明（70-20-10 用法） */
const CAT_TIPS: Record<number, string> = {
  1: '在实际工作里练（主体，约 70%）',
  2: '导师带、上级辅导、同行交流（约 20%）',
  3: '上课、考证、看课（约 10%）',
}

interface EditRow {
  key: number
  itemId: number
  itemName: string
  targetLevelName?: string
  category: 1 | 2 | 3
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

/** 培养类别选择弹层的目标能力项（null = 关闭） */
const catPickFor = ref<IdpMyDraft['planItems'][number] | null>(null)
const showCatPick = (pi: IdpMyDraft['planItems'][number]) => {
  catPickFor.value = pi
}

const rowsFor = (itemId: number) =>
  rows.value.filter(r => r.itemId === itemId)

/** 校验高亮：该行在缺格名单里且对应字段当前仍为空（填上即灭） */
const isMissing = (row: EditRow, field: 'content' | 'measure' | 'dueDate' | 'owners') => {
  if (!missingFields.value.has(row.key)) return false
  return field === 'owners'
    ? row.owners.length === 0
    : field === 'dueDate'
      ? !row.dueDate
      : !row[field].trim()
}

const addRow = (pi: IdpMyDraft['planItems'][number], cat: 1 | 2 | 3) => {
  catPickFor.value = null
  rows.value.push({
    key: keySeq++,
    itemId: pi.itemId,
    itemName: pi.itemName,
    targetLevelName: pi.targetLevelName,
    category: cat,
    content: '',
    measure: '',
    owners: [],
    ownerKeyword: '',
    ownerOptions: [],
  })
}

const removeRow = (row: EditRow) => {
  rows.value = rows.value.filter(r => r !== row)
  missingFields.value.delete(row.key)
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
}

const removeOwner = (row: EditRow, id: number) => {
  row.owners = row.owners.filter(o => o.resourceId !== id)
}

/** 已有草稿（首次提交/撤回后）回填编辑态 */
const hydrate = (d: IdpMyDraft) => {
  missingFields.value.clear()
  rows.value = d.items.map(it => ({
    key: keySeq++,
    itemId: it.itemId,
    itemName: it.itemName,
    targetLevelName: it.targetLevelName,
    category: it.category,
    content: it.content,
    measure: it.measure,
    dueDate: it.dueDate,
    owners: (it.owners ?? []).map(o => ({ resourceId: o.resourceId, name: o.name })),
    ownerKeyword: '',
    ownerOptions: [],
  }))
}

const load = async () => {
  loading.value = true
  try {
    const d = await getIdpMyDraft(planId.value)
    draft.value = d
    editing.value = false
    hydrate(d)
  } finally {
    loading.value = false
  }
}

onMounted(load)

const withdraw = async () => {
  acting.value = true
  try {
    await withdrawIdpDraft(planId.value)
    ElMessage.success('已撤回，可重新编辑')
    editing.value = true
  } finally {
    acting.value = false
  }
}

const submit = async () => {
  if (!rows.value.length) {
    ElMessage.warning('请至少添加一条明细')
    return
  }
  // 校验：内容/衡量/完成时间/责任人四项全必填；缺格字段逐个点名，行内标红
  // （2026-12-13 起培养类别按需选用，与 PC 同款——不再要求能力项×三类全覆盖）
  const missingLabels = { content: '学习内容', measure: '衡量标准', dueDate: '完成时间', owners: '责任人' }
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
    ElMessage.warning(`还有 ${missing.length} 条明细未填全：${missing[0]}`)
    return
  }
  missingFields.value.clear()
  // 软提示：全部明细集中在单一类别时提醒搭配（不拦提交，与 PC 同款）
  const cats = new Set(rows.value.map(r => r.category))
  if (cats.size === 1) {
    const only = CAT_NAMES[[...cats][0]]
    try {
      await ElMessageBox.confirm(
        `当前明细全部是「${only}」类。按 70-20-10 法则，在岗历练是主体，建议搭配他人辅导或课堂学习。`,
        '培养方式单一',
        { confirmButtonText: '继续提交', cancelButtonText: '返回调整', type: 'warning' },
      )
    } catch {
      return
    }
  }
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
    // 提交后统一回「我的发展」（待办所在地），用户定稿 2026-12-18
    router.replace('/m/idp/my')
  } finally {
    submitting.value = false
  }
}

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')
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
  margin-bottom: 6px;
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
.m-fill-row {
  border: 1px dashed #e5888c;
  background: #fdf7f7;
  border-radius: 8px;
  padding: 10px;
  margin-bottom: 8px;
  display: flex;
  flex-direction: column;
  gap: 8px;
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
