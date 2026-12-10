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

      <!-- 编辑态：按能力项 × A/B/C 三线组织 -->
      <template v-else>
        <div v-for="pi in draft.planItems" :key="pi.id" class="idp-fill-group">
          <h3 class="idp-fill-group-title">{{ pi.itemName }}</h3>
          <div v-for="cat in ([1, 2, 3] as const)" :key="cat" class="idp-fill-cat">
            <div class="idp-fill-cat-head">
              <b>{{ CAT_NAMES[cat] }}</b>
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
                        placeholder="具体行动/学习内容（多行，①②③写法原样保留）" />
              <div class="idp-fill-row-grid">
                <el-input v-model="row.measure" maxlength="200" placeholder="衡量标准（必填）" />
                <el-date-picker v-model="row.dueDate" type="date" value-format="YYYY-MM-DD"
                                placeholder="完成时间" style="width: 150px" />
                <el-select v-model="row.barriers" placeholder="障碍/挑战（选填）" clearable
                           filterable allow-create style="width: 200px">
                  <el-option label="时间不足" value="时间不足" />
                  <el-option label="缺乏经验" value="缺乏经验" />
                  <el-option label="资源受限" value="资源受限" />
                  <el-option label="跨部门协调" value="跨部门协调" />
                </el-select>
              </div>
              <div class="idp-fill-row-owner">
                <span class="idp-fill-owner-label">责任人：</span>
                <IdpOwnerSelect v-model="row.owners" />
              </div>
              <div class="idp-fill-row-ext">
                <el-input v-model="row.supportNeeded" maxlength="200" placeholder="需要的支持/资源（选填）" />
                <el-input v-model="row.achieveWay" maxlength="200" placeholder="衡量达成方式（选填）" />
                <el-input v-model="row.reviewNode" maxlength="100" placeholder="回顾节点（选填）" />
              </div>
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
import IdpOwnerSelect, { type IdpOwnerPicked } from '@/components/idp/IdpOwnerSelect.vue'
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
let keySeq = 1

const roleLabel = computed(() => (draft.value?.authorRole === 1 ? '本人视角' : '上级视角'))
const planName = computed(() => `计划 #${planId.value}`)

const rowsFor = (itemId: number, cat: number) =>
  rows.value.filter(r => r.itemId === itemId && r.category === cat)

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
}

/** 已有草稿（首次提交/撤回后）回填编辑态 */
const hydrate = (d: IdpMyDraft) => {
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
    barriers: it.barriers,
    supportNeeded: it.supportNeeded,
    achieveWay: it.achieveWay,
    reviewNode: it.reviewNode,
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
  // 校验：内容/衡量/完成时间/责任人必填；覆盖 A/B/C 三类至少各 1 条
  for (const [i, r] of rows.value.entries()) {
    if (!r.content.trim() || !r.measure.trim() || !r.dueDate || !r.owners.length) {
      ElMessage.warning(`第 ${i + 1} 条明细请填全：内容、衡量标准、完成时间、责任人`)
      return
    }
  }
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
        barriers: r.barriers || undefined,
        supportNeeded: r.supportNeeded || undefined,
        achieveWay: r.achieveWay || undefined,
        reviewNode: r.reviewNode || undefined,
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
  border: 1px dashed var(--color-border, #e5e6eb);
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
  flex-wrap: wrap;
}
.idp-fill-row-grid :deep(.el-input) {
  flex: 1;
  min-width: 180px;
}
.idp-fill-row-owner {
  margin-bottom: 8px;
}
.idp-fill-owner-label {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-fill-row-ext {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}
.idp-fill-row-ext :deep(.el-input) {
  flex: 1;
  min-width: 160px;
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
