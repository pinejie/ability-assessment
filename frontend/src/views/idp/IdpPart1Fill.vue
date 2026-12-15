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
        <!-- 绩效目标：不设上限，默认 1 条必填 -->
        <div class="idp-card">
          <h3 class="idp-card-title">绩效目标 <span class="idp-req">至少 1 条</span></h3>
          <div v-for="(_, i) in goals" :key="i" class="idp-goal-row">
            <el-input v-model="goals[i]" :placeholder="`目标 ${i + 1}`" maxlength="200"
                      show-word-limit>
              <template #append v-if="goals.length > 1">
                <el-button @click="goals.splice(i, 1)">删除</el-button>
              </template>
            </el-input>
          </div>
          <el-button link type="primary" @click="goals.push('')">
            + 添加目标
          </el-button>
        </div>

        <!-- 优先发展能力项：只能下拉选；岗位未自动匹配时先选测评岗位 -->
        <div class="idp-card">
          <h3 class="idp-card-title">
            优先发展能力项
            <span class="idp-req">至少 1 条，不限数量</span>
          </h3>
          <div v-if="needPostPick" class="idp-post-pick">
            <span class="idp-post-hint">该人员未自动匹配到测评岗位，请先选择（必填）：</span>
            <el-select v-model="pickedPostId" filterable placeholder="选择测评岗位"
                       style="width: 280px" @change="onPostPicked">
              <el-option v-for="p in postOptions" :key="p.id"
                         :label="postLabel(p)" :value="p.id" />
            </el-select>
          </div>
          <template v-else>
            <p v-if="paPostId" class="idp-post-hint">
              测评岗位：{{ paPostName }}（能力项来自该岗位的能力模型）
            </p>
            <div v-for="(item, i) in items" :key="i" class="idp-item-row">
              <div class="idp-item-line">
                <el-select v-model="item.itemId" filterable placeholder="选择能力项"
                           style="width: 220px" @change="onItemPicked(i)">
                  <el-option v-for="c in paItems" :key="c.itemId"
                             :label="c.itemName" :value="c.itemId" />
                </el-select>
                <span class="idp-item-current">
                  当前：{{ item.currentLevelName || '暂无' }}
                </span>
                <el-select v-model="item.targetLevelName" placeholder="目标等级（必填）"
                           style="width: 150px" :disabled="!item.itemId">
                  <el-option v-for="l in levelsOf(item)" :key="l.levelId"
                             :label="l.levelName" :value="l.levelName" />
                </el-select>
                <el-button link type="danger" @click="items.splice(i, 1)">删除</el-button>
              </div>
              <!-- 能力项级扩展（选填）：障碍/支持/达成方式/回顾节点，第二步只拆学习内容 -->
              <div class="idp-item-ext">
                <el-select v-model="item.barriers" placeholder="障碍/挑战（选填）" clearable
                           filterable allow-create style="width: 200px">
                  <el-option label="时间不足" value="时间不足" />
                  <el-option label="缺乏经验" value="缺乏经验" />
                  <el-option label="资源受限" value="资源受限" />
                  <el-option label="跨部门协调" value="跨部门协调" />
                </el-select>
                <el-input v-model="item.supportNeeded" maxlength="200"
                          placeholder="需要的支持/资源（选填）" />
                <el-input v-model="item.achieveWay" maxlength="200"
                          placeholder="衡量达成方式（选填）" />
                <el-input v-model="item.reviewNode" maxlength="100"
                          placeholder="回顾节点（选填）" />
              </div>
            </div>
            <el-button link type="primary" @click="addRow">+ 添加能力项</el-button>
          </template>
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
 * P3 上级第一部分填写（F2，接口 4）：绩效目标（不限条数）+ 优先发展能力项。
 * 能力项只能下拉选（2026-12-11 需求，手填撤除）：初始化按人自动匹配测评岗位，
 * 匹配不到时上级必选测评岗位（该部门 + 全公司通用岗位），选中后加载该岗位模型的能力项。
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
import { listPaPosts } from '@/api/paPost'
import { getPaModel } from '@/api/paModel'
import type { PaPostVO } from '@/types/paPost'
import type { IdpLevelRow, IdpPaItemRow, IdpPlanDetail } from '@/types/idp'

interface Row {
  itemId: number | null
  currentLevelName?: string
  targetLevelName?: string
  barriers?: string
  supportNeeded?: string
  achieveWay?: string
  reviewNode?: string
}

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.id))

const loading = ref(false)
const detail = ref<IdpPlanDetail | null>(null)
const paItems = ref<IdpPaItemRow[]>([])
const paPostId = ref<number | null>(null)
const paPostName = ref('')

/** 自动匹配失败时的岗位下拉：该部门 + 全公司通用岗位（与自动匹配同口径） */
const postOptions = ref<PaPostVO[]>([])
const pickedPostId = ref<number | null>(null)

const goals = ref<string[]>([''])
const items = ref<Row[]>([])
const submitting = ref(false)

/** 能力项候选是否就绪（自动匹配成功 或 上级已选岗位） */
const needPostPick = computed(() => !paPostId.value && !paItems.value.length)

const postLabel = (p: PaPostVO) =>
  p.departmentName ? `${p.departmentName} · ${p.postName}` : `${p.postName}（通用）`

const addRow = () => {
  items.value.push({ itemId: null })
}

/** 按岗位 id 加载能力模型 → 能力项候选（顺带换岗位时清掉已选行，防跨岗位串数据） */
const loadModelItems = async (postId: number, postName: string) => {
  try {
    const model = await getPaModel(postId)
    paItems.value = (model.items || [])
      .filter(it => it.status === 1 && it.levels.length >= 2)
      .map(it => ({
        itemId: it.id,
        itemName: it.itemName,
        definition: it.definition,
        categoryId: it.categoryId,
        categoryName: it.categoryName,
        levels: it.levels.map(l => ({
          levelId: l.id,
          levelName: l.levelName,
          score: l.score,
          sort: l.sort,
        })),
      }))
    paPostId.value = postId
    paPostName.value = postName
    items.value = []
    addRow()
  } catch {
    paItems.value = []
  }
}

const onPostPicked = async (postId: number) => {
  const post = postOptions.value.find(p => p.id === postId)
  if (!post) return
  await loadModelItems(postId, post.postName)
}

const load = async () => {
  loading.value = true
  try {
    detail.value = await getIdpPlan(planId.value)
    if (detail.value.status === 0) {
      // 能力项候选：按培养对象自动匹配测评岗位（未配模型 → 上级必选岗位）
      try {
        const res = await getIdpPaItems(detail.value.resourceId)
        if (res.paPostId && res.items.length) {
          paPostId.value = res.paPostId
          paPostName.value = res.postName ?? ''
          paItems.value = res.items
        }
      } catch { /* 匹配失败 → 走岗位选择 */ }
      if (needPostPick.value) {
        try {
          // 该部门 + 通用岗位两个接口都拉，前端合并（同自动匹配口径）
          const [deptPosts, genericPosts] = await Promise.all([
            detail.value.departmentId
              ? listPaPosts(detail.value.departmentId).catch(() => [])
              : Promise.resolve([]),
            listPaPosts().then(all =>
              all.filter(p => p.departmentId == null)).catch(() => []),
          ])
          postOptions.value = [...deptPosts, ...genericPosts.filter(
            g => !deptPosts.some(d => d.id === g.id))]
        } catch {
          postOptions.value = []
        }
      }
      if (!items.value.length) addRow()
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
  // 等级候选已随接口 15 / 模型接口带出（levelsOf 读取），无需再调接口 16
}

const levelsOf = (row: Row): IdpLevelRow[] =>
  paItems.value.find(c => c.itemId === row.itemId)?.levels ?? []

const submit = async () => {
  const gs = goals.value.map(g => g.trim()).filter(Boolean)
  if (!gs.length) {
    ElMessage.warning('请至少填写一条绩效目标')
    return
  }
  // 岗位未定（自动匹配失败且上级没选）→ 能力项区域整体隐藏，先拦在岗位
  if (needPostPick.value || !paItems.value.length) {
    ElMessage.warning('请先选择测评岗位，再选择能力项')
    return
  }
  const rows = items.value
    .filter(r => r.itemId)
    .map(r => ({
      itemId: r.itemId!,
      currentLevelName: r.currentLevelName || undefined,
      targetLevelName: r.targetLevelName || undefined,
      barriers: r.barriers || undefined,
      supportNeeded: r.supportNeeded || undefined,
      achieveWay: r.achieveWay || undefined,
      reviewNode: r.reviewNode || undefined,
    }))
  // 目标等级必填（2026-12-16）：后端 NOT NULL，空值会 400
  const missingTarget = rows.find(r => !r.targetLevelName)
  if (missingTarget) {
    const n = paItems.value.find(c => c.itemId === missingTarget.itemId)?.itemName ?? ''
    ElMessage.warning(`能力项「${n}」未选择目标等级`)
    return
  }
  // 同一能力项只能选一次：后端有 (plan_id, item_id) 唯一索引，
  // 重复提交会 500「服务暂不可用」，这里先拦给友好提示（2026-12-10 实测踩中）
  const nameOf = (id: number) =>
    paItems.value.find(c => c.itemId === id)?.itemName ?? String(id)
  const pickedIds = new Set<number>()
  for (const r of rows) {
    if (pickedIds.has(r.itemId)) {
      ElMessage.warning(`能力项「${nameOf(r.itemId)}」重复选择，请删除重复行`)
      return
    }
    pickedIds.add(r.itemId)
  }
  if (!rows.length) {
    ElMessage.warning('请至少选择一个优先发展能力项')
    return
  }
  submitting.value = true
  try {
    await submitIdpPart1(planId.value, { goals: gs, items: rows })
    ElMessage.success('第一部分已提交，请继续填写发展计划')
    // 0→1 后上级自己的发展计划也要填（与本人同时各填一份）：提交完直接接到下一页，
    // 像表单翻页一样自然；填完回详情页
    router.replace(`/idp/plans/${planId.value}/fill?bare=1`)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.idp-part1 {
  max-width: 860px;
  margin: 0 auto;
  padding: 20px 24px 40px;
  box-sizing: border-box;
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
.idp-post-pick {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 8px 10px;
  border: 1px dashed #d25f00;
  border-radius: 6px;
  margin-bottom: 12px;
}
.idp-post-hint {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0 0 12px;
}
/* 提示文字在 .idp-post-pick 弹性行里与下拉框垂直居中，不吃自身下边距 */
.idp-post-pick .idp-post-hint {
  margin: 0;
}
.idp-item-row {
  padding: 10px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 6px;
  margin-bottom: 10px;
}
.idp-item-line {
  display: flex;
  align-items: center;
  gap: 10px;
}
.idp-item-ext {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  align-items: center;
  margin-top: 8px;
}
.idp-item-ext :deep(.el-input) {
  flex: 1;
  min-width: 170px;
}
.idp-item-current {
  flex: 1;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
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
