<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-merge" v-if="view">
      <div class="idp-merge-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-merge-title">对比合并</h1>
        <p class="idp-merge-sub">
          {{ `计划 #${planId}` }} — 本人提交于 {{ fmt(view.selfSubmitTime) }} ·
          上级提交于 {{ fmt(view.leaderSubmitTime) }}
        </p>
      </div>

      <!-- 三列裁决表（04 §3.1）：本人稿 | 上级稿 | 终稿 -->
      <div
        v-for="(group, gIdx) in rowGroups"
        :key="gIdx"
        class="idp-merge-group"
      >
        <h3 class="idp-merge-group-title">{{ group.itemName }}</h3>
        <table class="idp-merge-table">
          <thead>
            <tr>
              <th class="col-src">来源</th>
              <th class="col-cell">本人稿</th>
              <th class="col-cell">上级稿</th>
              <th class="col-cell is-final">终稿（唯一可编辑区）</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in group.rows" :key="row.key">
              <td class="col-src">
                <span class="idp-merge-cat">{{ CAT_NAMES[row.category] }}</span>
                <span v-if="row.mode === 'self'" class="idp-merge-flag">仅本人</span>
                <span v-else-if="row.mode === 'leader'" class="idp-merge-flag">仅上级</span>
                <span v-else class="idp-merge-flag is-decide">需裁决</span>
              </td>
              <td class="col-cell">
                <template v-if="row.self">
                  <div class="idp-merge-snippet">{{ row.self.content }}</div>
                  <div class="idp-merge-meta">衡量：{{ row.self.measure }}</div>
                  <el-button link type="primary" size="small"
                             @click="adoptSelf(row)">采用本人</el-button>
                </template>
                <span v-else class="idp-merge-none">（未填）</span>
              </td>
              <td class="col-cell">
                <template v-if="row.leader">
                  <div class="idp-merge-snippet">{{ row.leader.content }}</div>
                  <div class="idp-merge-meta">衡量：{{ row.leader.measure }}</div>
                  <el-button link type="primary" size="small"
                             @click="adoptLeader(row)">采用上级</el-button>
                </template>
                <span v-else class="idp-merge-none">（未填）</span>
              </td>
              <td class="col-cell is-final">
                <el-input v-model="row.finalContent" type="textarea" :rows="3" maxlength="500"
                          placeholder="终稿内容" :class="{ 'is-missing': !row.finalContent?.trim() }" />
                <el-input v-model="row.finalMeasure" maxlength="200" placeholder="衡量标准"
                          class="idp-merge-final-input"
                          :class="{ 'is-missing': !row.finalMeasure?.trim() }" />
                <div class="idp-merge-final-grid">
                  <el-date-picker v-model="row.finalDueDate" type="date" value-format="YYYY-MM-DD"
                                  placeholder="完成时间" style="width: 140px" />
                  <IdpOwnerSelect v-model="row.finalOwners" />
                </div>
                <el-button v-if="group.rows.length > 1" link type="danger" size="small"
                           @click="dropRow(group, row)">不采用（移除）</el-button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <!-- 差异摘要（§3.1） -->
      <div class="idp-merge-summary">
        共 {{ rowGroups.reduce((n, g) => n + g.rows.length, 0) }} 行明细 ·
        <span v-if="diffStats.selfOnly"> {{ diffStats.selfOnly }} 行仅本人填写 · </span>
        <span v-if="diffStats.leaderOnly"> {{ diffStats.leaderOnly }} 行仅上级填写 · </span>
        {{ diffStats.both }} 行双方都写了（需裁决）
        <p class="idp-merge-promise">两份原始填写将永久留痕，可在详情页回看。</p>
      </div>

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
 * P5 对比合并（F4，接口 7/8 + R9 驳回）——全站设计重心页。
 *
 * 版式是三列裁决表不是左右两栏编辑器（04 §3.1）：本人稿 | 上级稿 | 终稿并排，
 * 行级三态徽标（仅本人/仅上级/需裁决），仅一方填的行终稿自动带入该方内容，
 * [合并生效] 前逐项校验终稿无空缺。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import IdpOwnerSelect, { type IdpOwnerPicked } from '@/components/idp/IdpOwnerSelect.vue'
import { getIdpMergeView, mergeIdpPlan, rejectIdpPlan } from '@/api/idp'
import type { IdpDraftItemRow, IdpMergeView } from '@/types/idp'

const CAT_NAMES: Record<number, string> = { 1: '在岗历练 A', 2: '他人辅导 B', 3: '课堂学习 C' }

interface FinalRow {
  key: number
  itemName: string
  category: 1 | 2 | 3
  mode: 'self' | 'leader' | 'both'
  self: IdpDraftItemRow | null
  leader: IdpDraftItemRow | null
  finalContent: string
  finalMeasure: string
  finalDueDate?: string
  finalOwners: IdpOwnerPicked[]
}

interface RowGroup {
  itemName: string
  rows: FinalRow[]
}

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.id))

const loading = ref(false)
const view = ref<IdpMergeView | null>(null)
const rowGroups = ref<RowGroup[]>([])
const rejectVisible = ref(false)
const rejectReason = ref('')
const submitting = ref(false)
const acting = ref(false)
let keySeq = 1

const toOwners = (it?: IdpDraftItemRow): IdpOwnerPicked[] =>
  (it?.owners ?? []).map(o => ({ resourceId: o.resourceId, name: o.name }))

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

  const groups: RowGroup[] = []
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
      rows.push({
        key: keySeq++,
        itemName: itemName!,
        category,
        mode,
        self,
        leader,
        finalContent: base?.content ?? '',
        finalMeasure: base?.measure ?? '',
        finalDueDate: base?.dueDate,
        finalOwners: toOwners(base ?? undefined),
      })
    }
    groups.push({ itemName: itemName!, rows })
  }
  rowGroups.value = groups
}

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

const dropRow = (group: RowGroup, row: FinalRow) => {
  group.rows = group.rows.filter(r => r !== row)
}

const diffStats = computed(() => {
  let selfOnly = 0
  let leaderOnly = 0
  let both = 0
  for (const g of rowGroups.value) {
    for (const r of g.rows) {
      if (r.mode === 'self') selfOnly++
      else if (r.mode === 'leader') leaderOnly++
      else both++
    }
  }
  return { selfOnly, leaderOnly, both }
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
    router.replace(`/idp/plans/${planId.value}`)
  } finally {
    acting.value = false
  }
}

const submitMerge = async () => {
  const flat = rowGroups.value.flatMap(g => g.rows)
  if (!flat.length) {
    ElMessage.warning('终稿明细不能为空')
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
    await mergeIdpPlan(planId.value, {
      items: flat.map(r => ({
        itemId: (r.self ?? r.leader)!.itemId,
        itemName: r.itemName,
        category: r.category,
        content: r.finalContent.trim(),
        measure: r.finalMeasure.trim(),
        dueDate: r.finalDueDate!,
        ownerIds: r.finalOwners.map(o => o.resourceId),
      })),
    })
    ElMessage.success('合并完成，计划已生效')
    router.replace(`/idp/plans/${planId.value}`)
  } finally {
    submitting.value = false
  }
}

const fmt = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '—')
</script>

<style scoped>
.idp-merge {
  max-width: 1200px;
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
.idp-merge-group {
  margin-bottom: 16px;
}
.idp-merge-group-title {
  font-size: 15px;
  font-weight: 500;
  margin: 0 0 8px;
}
.idp-merge-table {
  width: 100%;
  border-collapse: collapse;
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  overflow: hidden;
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
}
.col-src {
  width: 110px;
}
.col-cell.is-final {
  width: 320px;
  background: var(--color-primary-light, #eff4ff);
}
.idp-merge-cat {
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
.idp-merge-snippet {
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--color-text, #1d2129);
}
.idp-merge-meta {
  margin-top: 4px;
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
}
.idp-merge-none {
  color: var(--color-text-muted, #86909c);
}
.idp-merge-final-input {
  margin-top: 6px;
}
.idp-merge-final-grid {
  display: flex;
  gap: 8px;
  align-items: flex-start;
  margin-top: 6px;
}
.idp-merge-final-grid :deep(.idp-owner-select) {
  flex: 1;
}
.is-missing {
  border-color: var(--color-danger, #f53f3f) !important;
}
.idp-merge-summary {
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
