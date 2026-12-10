<template>
  <div class="idp-page" v-loading="loading">
    <div class="idp-part1">
      <div class="idp-p1-head">
        <PaBackLink size="pc" @click="router.back()" />
        <h1 class="idp-p1-title">第一部分 · 绩效目标与优先发展能力项</h1>
        <p class="idp-p1-sub">
          {{ detail?.planName }} — 培养对象 {{ detail?.resourceName }}
        </p>
      </div>

      <template v-if="detail && detail.status === 0">
        <!-- 绩效目标：2-3 条纯文本 -->
        <div class="idp-card">
          <h3 class="idp-card-title">绩效目标 <span class="idp-req">2-3 条</span></h3>
          <div v-for="(_, i) in goals" :key="i" class="idp-goal-row">
            <el-input v-model="goals[i]" :placeholder="`目标 ${i + 1}`" maxlength="200"
                      show-word-limit>
              <template #append v-if="goals.length > 1">
                <el-button @click="goals.splice(i, 1)">删除</el-button>
              </template>
            </el-input>
          </div>
          <el-button v-if="goals.length < 3" link type="primary" @click="goals.push('')">
            + 添加目标
          </el-button>
        </div>

        <!-- 优先发展能力项：从测评带出（未配模型手填），带当前等级，填目标等级 -->
        <div class="idp-card">
          <h3 class="idp-card-title">
            优先发展能力项
            <span class="idp-req">不限数量，默认 3 行引导</span>
          </h3>
          <div v-for="(item, i) in items" :key="i" class="idp-item-row">
            <div class="idp-item-line1">
              <template v-if="item.mode === 'select'">
                <el-select v-model="item.itemId" filterable placeholder="选择能力项"
                           style="width: 240px" @change="onItemPicked(i)">
                  <el-option v-for="c in paItems" :key="c.itemId"
                             :label="c.itemName" :value="c.itemId" />
                </el-select>
                <el-button link @click="switchToManual(i)">手填</el-button>
              </template>
              <template v-else>
                <el-input v-model="item.manualName" placeholder="手填能力项名"
                          style="width: 240px" />
                <el-button v-if="paItems.length" link @click="switchToSelect(i)">改选</el-button>
              </template>
              <span class="idp-item-current">
                当前：{{ item.currentLevelName || '暂无' }}
              </span>
              <el-button link type="danger" @click="items.splice(i, 1)">删除</el-button>
            </div>
            <div class="idp-item-line2">
              目标等级：
              <el-select v-model="item.targetLevelName" placeholder="选择目标等级"
                         style="width: 180px" :disabled="!item.itemId">
                <el-option v-for="l in levelsOf(item)" :key="l.levelId"
                           :label="l.levelName" :value="l.levelName" />
              </el-select>
            </div>
          </div>
          <el-button link type="primary" @click="addRow">+ 添加能力项</el-button>
        </div>

        <div class="idp-p1-actions">
          <el-button type="primary" :loading="submitting" @click="submit">确认提交</el-button>
          <span class="idp-p1-note">提交后状态变为「双方填写中」，本人将收到填写通知。</span>
        </div>
      </template>

      <!-- 非 0 状态只读回看 -->
      <el-result v-else-if="detail" icon="info" title="第一部分已确认"
                 sub-title="本页仅在待上级填写状态可用，可在详情页查看已提交内容。" />
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * P3 上级第一部分填写（F2，接口 4）：绩效目标 2-3 条 + 优先发展能力项。
 * 能力项候选走接口 15（按人带模型匹配），未配模型退手填（itemId=0）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
import {
  getIdpPaItems,
  getIdpPlan,
  submitIdpPart1,
} from '@/api/idp'
import type { IdpPaItemRow, IdpPlanDetail } from '@/types/idp'

interface Row {
  mode: 'select' | 'manual'
  itemId: number | null
  manualName: string
  currentLevelName?: string
  targetLevelName?: string
}

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.id))

const loading = ref(false)
const detail = ref<IdpPlanDetail | null>(null)
const paItems = ref<IdpPaItemRow[]>([])
const paPostId = ref<number | null>(null)

const goals = ref<string[]>(['', '', ''])
const items = ref<Row[]>([])
const submitting = ref(false)

const addRow = () => {
  items.value.push({ mode: paItems.value.length ? 'select' : 'manual', itemId: null, manualName: '' })
}

const load = async () => {
  loading.value = true
  try {
    detail.value = await getIdpPlan(planId.value)
    if (detail.value.status === 0) {
      // 能力项候选：按培养对象带出（未配模型=空 → 全手填）
      try {
        const res = await getIdpPaItems(detail.value.resourceId)
        paItems.value = res.items
        paPostId.value = res.paPostId ?? null
      } catch {
        paItems.value = []
      }
      if (!items.value.length) {
        for (let i = 0; i < 3; i++) addRow()
      }
    }
  } finally {
    loading.value = false
  }
}

onMounted(load)

const onItemPicked = async (i: number) => {
  const row = items.value[i]
  const picked = paItems.value.find(c => c.itemId === row.itemId)
  if (!picked) return
  row.currentLevelName = picked.currentLevelName
  if (picked.levels?.length && !row.targetLevelName) {
    // 等级候选已随接口 15 带出，无需再调接口 16
  }
}

const levelsOf = (row: Row) =>
  paItems.value.find(c => c.itemId === row.itemId)?.levels ?? []

const switchToManual = (i: number) => {
  items.value[i] = { mode: 'manual', itemId: 0, manualName: '', currentLevelName: undefined }
}
const switchToSelect = (i: number) => {
  items.value[i] = { mode: 'select', itemId: null, manualName: '' }
}

const submit = async () => {
  const gs = goals.value.map(g => g.trim()).filter(Boolean)
  if (gs.length < 2 || gs.length > 3) {
    ElMessage.warning('请填写 2-3 条绩效目标')
    return
  }
  const rows = items.value
    .filter(r => (r.mode === 'select' ? r.itemId : r.manualName.trim()))
    .map(r => ({
      itemId: r.mode === 'select' ? r.itemId! : 0,
      itemName: r.mode === 'manual' ? r.manualName.trim() : undefined,
      currentLevelName: r.currentLevelName || undefined,
      targetLevelName: r.targetLevelName || undefined,
    }))
  // 同一能力项/同名手填只能选一次：后端有 (plan_id, item_id) 唯一索引，
  // 重复提交会 500「服务暂不可用」，这里先拦给友好提示（2026-12-10 实测踩中）
  const nameOf = (id: number) =>
    paItems.value.find(c => c.itemId === id)?.itemName ?? String(id)
  const pickedIds = new Set<number>()
  const pickedNames = new Set<string>()
  for (const r of rows) {
    if (r.itemId > 0) {
      if (pickedIds.has(r.itemId)) {
        ElMessage.warning(`能力项「${nameOf(r.itemId)}」重复选择，请删除重复行`)
        return
      }
      pickedIds.add(r.itemId)
    } else if (r.itemName) {
      if (pickedNames.has(r.itemName)) {
        ElMessage.warning(`手填能力项「${r.itemName}」名称重复，请删除重复行`)
        return
      }
      pickedNames.add(r.itemName)
    }
  }
  if (!rows.length) {
    ElMessage.warning('请至少选择或手填一个优先发展能力项')
    return
  }
  submitting.value = true
  try {
    await submitIdpPart1(planId.value, { goals: gs, items: rows })
    ElMessage.success('第一部分已提交')
    router.replace(`/idp/plans/${planId.value}`)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.idp-part1 {
  max-width: 860px;
}
.idp-p1-head {
  margin-bottom: 16px;
}
.idp-p1-title {
  font-size: 20px;
  font-weight: 600;
  margin: 8px 0 4px;
}
.idp-p1-sub {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0;
}
.idp-card {
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 16px;
  margin-bottom: 16px;
}
.idp-card-title {
  font-size: 15px;
  font-weight: 500;
  margin: 0 0 12px;
}
.idp-req {
  font-size: 12px;
  font-weight: 400;
  color: var(--color-text-muted, #86909c);
  margin-left: 8px;
}
.idp-goal-row {
  margin-bottom: 10px;
}
.idp-item-row {
  padding: 10px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 6px;
  margin-bottom: 10px;
}
.idp-item-line1 {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.idp-item-current {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-item-line2 {
  margin-top: 8px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  display: flex;
  align-items: center;
  gap: 8px;
}
.idp-p1-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}
.idp-p1-note {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
</style>
