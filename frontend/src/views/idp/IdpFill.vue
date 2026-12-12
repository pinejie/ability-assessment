<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-fill" v-if="draft">
      <div class="idp-fill-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-fill-title">发展计划填写</h1>
        <p class="idp-fill-sub">
          {{ planName }} —
          <span class="idp-fill-role">{{ roleLabel }}</span>
        </p>
        <!-- 互不可见规则的交互表达（04 文档 §五） -->
        <p class="idp-fill-hint">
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
        :sub-title="`提交于 ${fmt(draft.submitTime)}；${draft.withdrawUsed ? '撤回已用过，不可再撤回' : '在进入合并前可撤回一次重新编辑'}`"
      >
        <template #extra>
          <el-button v-if="!draft.withdrawUsed" :loading="acting" @click="withdraw">
            撤回重新编辑
          </el-button>
          <el-button @click="router.replace(`/idp/plans/${planId}`)">返回详情</el-button>
        </template>
      </el-result>

      <!-- 编辑态：A/B/C 大类 → 能力项 → 学习内容 三层组织 -->
      <template v-else>
        <div v-for="cat in ([1, 2, 3] as const)" :key="cat" class="idp-fill-cat-block">
          <h2 class="idp-fill-cat-title">{{ CAT_NAMES[cat] }}</h2>
          <div v-for="pi in draft.planItems" :key="pi.id" class="idp-fill-group">
            <h3 class="idp-fill-group-title">
              {{ pi.itemName }}
              <span v-if="pi.categoryName" class="idp-fill-group-cat">{{ pi.categoryName }}</span>
            </h3>
            <div class="idp-fill-cat-head">
              <b class="idp-fill-cat-subtitle">学习内容</b>
              <el-button link type="primary" size="small" @click="addRow(pi, cat)">
                + 添加明细
              </el-button>
            </div>
            <div
              v-for="row in rowsFor(pi.itemId, cat)"
              :key="row.key"
              class="idp-fill-row"
            >
              <el-input v-model="row.content" type="textarea" :rows="2" maxlength="500"
                        :class="{ 'is-missing': isMissing(row, 'content') }"
                        placeholder="该能力项要做的学习任务，一条填一件事" />
              <el-input v-model="row.measure" type="textarea" :rows="2" maxlength="200"
                        :class="{ 'is-missing': isMissing(row, 'measure') }"
                        placeholder="衡量标准（必填）" />
              <div class="idp-fill-row-grid">
                <IdpOwnerSearch v-model="row.owners" placeholder="责任人（必填，姓名/拼音搜索）"
                                :class="{ 'is-missing': isMissing(row, 'owners') }" />
                <el-date-picker v-model="row.dueDate" type="date" value-format="YYYY-MM-DD"
                                :class="{ 'is-missing': isMissing(row, 'dueDate') }"
                                placeholder="完成时间" style="width: 150px" />
              </div>
              <!-- 推行注释：grid 内搜索框固定宽靠左，tag 自然排在中间，完成时间靠最右 -->
              <div class="idp-fill-row-foot">
                <el-button link type="danger" @click="removeRow(row)">删除本条</el-button>
              </div>
            </div>
          </div>
        </div>

        <div class="idp-fill-actions">
          <el-button type="primary" :loading="submitting" @click="submit">提交发展计划</el-button>
          <span class="idp-fill-note">
            每份计划明细须覆盖 A/B/C 三类至少各 1 条；双方提交后自动进入合并。
          </span>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * P4 发展计划填写（F3，接口 5/6 + R8 撤回）：本人/上级同页按身份渲染。
 * 明细按能力项 × A/B/C 三线组织；行结构对齐后端 DraftItem（接口 6）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import IdpOwnerSearch, { type IdpOwnerPicked } from '@/components/idp/IdpOwnerSearch.vue'
import { getIdpMyDraft, submitIdpDraft, withdrawIdpDraft } from '@/api/idp'
import type { IdpMyDraft } from '@/types/idp'

const CAT_NAMES: Record<number, string> = { 1: '在岗历练 (A)', 2: '他人辅导 (B)', 3: '课堂学习 (C)' }

interface EditRow {
  key: number
  itemId: number
  itemName: string
  targetLevelName?: string
  category: 1 | 2 | 3
  content: string
  measure: string
  dueDate?: string
  owners: IdpOwnerPicked[]
  barriers?: string
  supportNeeded?: string
  achieveWay?: string
  reviewNode?: string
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
let keySeq = 1

const roleLabel = computed(() => (draft.value?.authorRole === 1 ? '本人视角' : '上级视角'))
const planName = computed(() => `计划 #${planId.value}`)

const rowsFor = (itemId: number, cat: number) =>
  rows.value.filter(r => r.itemId === itemId && r.category === cat)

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
  rows.value.push({
    key: keySeq++,
    itemId: pi.itemId,
    itemName: pi.itemName,
    targetLevelName: pi.targetLevelName,
    category: cat,
    content: '',
    measure: '',
    owners: [],
  })
}

const removeRow = (row: EditRow) => {
  rows.value = rows.value.filter(r => r !== row)
  missingFields.value.delete(row.key)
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
  }))
}

const load = async () => {
  loading.value = true
  try {
    const d = await getIdpMyDraft(planId.value)
    draft.value = d
    editing.value = false
    if (d.submitTime) {
      // 已提交：默认回执态；点撤回后转编辑
    }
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
    // 撤回后数据不变（快照行保留供重填），本地 rows 已 hydrate
  } finally {
    acting.value = false
  }
}

const submit = async () => {
  if (!rows.value.length) {
    ElMessage.warning('请至少添加一条明细')
    return
  }
  // 校验 1：每个能力项在每个大类下都必须有明细（2026-12-11 业务方要求）——
  // 页面给每个能力项 × A/B/C 都开了「添加明细」入口，哪个组合空着就点名拦下
  for (const c of [1, 2, 3]) {
    const emptyItems = draft.value!.planItems
      .filter(pi => !rows.value.some(r => r.itemId === pi.itemId && r.category === c))
      .map(pi => pi.itemName)
    if (emptyItems.length) {
      ElMessage.warning(`${CAT_NAMES[c]} 还有 ${emptyItems.length} 个能力项未添加学习内容：${emptyItems.join('、')}`)
      return
    }
  }
  // 校验 2：内容/衡量/完成时间/责任人四项全必填；缺格字段逐个点名，行内标红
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
      // 多条缺格时不刷屏，只提示总数；第一条带上字段明细
      missing.push(r.itemName
        ? `${r.itemName}（${CAT_NAMES[r.category]}）缺：${lacks.join('、')}`
        : `有明细缺：${lacks.join('、')}`)
    }
  }
  if (missing.length) {
    ElMessage.warning(`还有 ${missing.length} 条明细未填全：${missing[0]}`)
    return
  }
  missingFields.value.clear()
  // 校验 3（兜底，能力项全覆盖时自然满足）：A/B/C 三类各至少 1 条
  const cats = new Set(rows.value.map(r => r.category))
  for (const c of [1, 2, 3]) {
    if (!cats.has(c as 1 | 2 | 3)) {
      ElMessage.warning('明细须覆盖 A/B/C 三类至少各 1 条（防止计划偏科）')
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
    load()
  } finally {
    submitting.value = false
  }
}

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')
</script>

<style scoped>
.idp-fill {
  max-width: 960px;
  margin: 0 auto;
  padding: 20px 24px 40px;
  box-sizing: border-box;
}
.idp-fill-head {
  margin-bottom: 14px;
}
.idp-fill-title {
  font-size: 20px;
  font-weight: 600;
  margin: 8px 0 4px;
}
.idp-fill-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0;
}
.idp-fill-role {
  color: var(--color-primary, #2563eb);
}
.idp-fill-hint {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-fill-group {
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 14px 16px;
  margin-bottom: 14px;
}
.idp-fill-group-title {
  font-size: 15px;
  font-weight: 500;
  margin: 0 0 10px;
}
.idp-fill-cat-block {
  margin-bottom: 14px;
}
.idp-fill-cat-title {
  font-size: 16px;
  font-weight: 600;
  margin: 0 0 10px;
  padding-left: 8px;
  border-left: 3px solid var(--color-primary, #2563eb);
}
.idp-fill-group-cat {
  font-size: 12px;
  font-weight: 400;
  color: var(--color-text-muted, #86909c);
  margin-left: 8px;
}
.idp-fill-cat-subtitle {
  font-weight: 400;
}
.idp-fill-cat {
  margin-bottom: 12px;
}
.idp-fill-cat-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin-bottom: 6px;
}
.idp-fill-row {
  border: 1px dashed #e5888c;
  background: #fdf7f7;
  border-radius: 6px;
  padding: 10px;
  margin-bottom: 8px;
}
.idp-fill-row :deep(.el-textarea),
.idp-fill-row :deep(.el-input) {
  margin-bottom: 8px;
}
.idp-fill-row-grid {
  display: flex;
  gap: 10px;
  align-items: center;
}
/* 搜索框固定宽靠左；中间 tag 区吃掉剩余空间；完成时间靠最右 */
.idp-fill-row-grid :deep(.idp-owner-search) {
  flex: 1;
  min-width: 0;
}
/* 提交校验缺格高亮：缺的框红框，填上即灭 */
.idp-fill-row :deep(.el-textarea.is-missing .el-textarea__inner),
.idp-fill-row :deep(.el-date-editor.is-missing) {
  box-shadow: 0 0 0 1px #f56c6c inset;
}
.idp-fill-row :deep(.idp-owner-search.is-missing .el-input__wrapper) {
  box-shadow: 0 0 0 1px #f56c6c inset;
}
.idp-fill-row-foot {
  text-align: right;
}
.idp-fill-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 8px;
}
.idp-fill-note {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
</style>
