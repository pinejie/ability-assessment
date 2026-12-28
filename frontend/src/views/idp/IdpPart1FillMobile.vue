<template>
  <div class="m-idp">
    <header class="m-idp-header">
      <button class="m-back" aria-label="返回" @click="router.back()">‹</button>
      <div class="m-idp-head-main">
        <h1>填写第一部分</h1>
        <p v-if="detail" class="m-idp-sub">
          {{ detail.planName }} · 培养对象 {{ detail.resourceName }}
        </p>
      </div>
    </header>

    <div v-if="loading" class="m-idp-loading">加载中…</div>

    <template v-else-if="detail && detail.status === 0">
      <p class="m-idp-tip">提交后状态变为「双方填写中」，本人将收到填写通知。</p>

      <!-- 绩效目标：不设上限，默认 1 条必填 -->
      <div class="m-idp-card">
        <p class="m-idp-field-label">绩效目标（至少 1 条）</p>
        <div v-for="(_, i) in goals" :key="i" class="m-idp-goal-row">
          <span class="m-idp-goal-idx">{{ i + 1 }}.</span>
          <input v-model="goals[i]" class="m-idp-native-input" maxlength="200"
                 placeholder="请填写绩效目标" :aria-label="`绩效目标 ${i + 1}`">
          <button v-if="goals.length > 1" class="m-idp-row-del"
                  :aria-label="`删除目标 ${i + 1}`" @click="goals.splice(i, 1)">删</button>
        </div>
        <button class="m-idp-link-btn" @click="goals.push('')">
          + 添加目标
        </button>
      </div>

      <!-- 优先发展能力项：只能下拉选；岗位未自动匹配时先选测评岗位 -->
      <div class="m-idp-card">
        <p class="m-idp-field-label">优先发展能力项（至少 1 条）</p>
        <template v-if="needPostPick">
          <p class="m-idp-tip">该人员未自动匹配到测评岗位，请先选择（必填）：</p>
          <select v-model="pickedPostId" class="m-idp-native-select m-idp-post-select"
                  :aria-label="'测评岗位'" @change="onPostPicked">
            <option :value="null" disabled>选择测评岗位</option>
            <option v-for="p in postOptions" :key="p.id" :value="p.id">
              {{ postLabel(p) }}
            </option>
            <!-- 手填通道二（v0.3.6）：不关联测评模型，整页手填 -->
            <option :value="0">不选岗位，直接手工填写</option>
          </select>
        </template>
        <template v-else>
          <p v-if="manualPost" class="m-idp-tip">
            未关联测评模型：能力项手工填写，目标等级为固定五档。
          </p>
          <p v-else-if="paPostId" class="m-idp-tip">测评岗位：{{ paPostName }}（能力项来自该岗位的能力模型）</p>
          <div v-for="(item, i) in items" :key="i" class="m-idp-item-row">
            <template v-if="paItems.length">
              <select v-model="item.itemId" class="m-idp-native-select"
                      :aria-label="`能力项 ${i + 1}`" @change="onItemPicked(i)">
                <option :value="null" disabled>选择能力项</option>
                <option v-for="c in paItems" :key="c.itemId" :value="c.itemId">
                  {{ c.itemName }}
                </option>
                <option :value="0">其他（手工填写）</option>
              </select>
            </template>
            <template v-else>
              <span class="m-idp-manual-badge">手填</span>
            </template>
            <!-- 手填通道：名称文本输入；无模型（Q-1）时直接就是输入框 -->
            <input v-if="item.itemId === 0" v-model="item.itemName" class="m-idp-native-input"
                   maxlength="200" :placeholder="paItems.length ? '填写能力项名称（≤200字）' : '填写能力项名称'"
                   :aria-label="`能力项 ${i + 1} 名称`">
            <p class="m-idp-item-current">当前：{{ item.itemId === 0 ? '暂无' : (item.currentLevelName || '暂无') }}</p>
            <!-- 手填行（itemId===0）/无模型：固定五档下拉（v0.3.6，显示/落库均汉字）；
                 测评行：该岗位模型档位 -->
            <template v-if="item.itemId === 0 || !paItems.length">
              <div class="m-idp-item-line2">
                目标等级：
                <select v-model="item.targetLevelName" class="m-idp-native-select"
                        :aria-label="`能力项 ${i + 1} 目标等级`">
                  <option :value="''" disabled>选择目标等级（必填）</option>
                  <option v-for="lv in FIXED_LEVELS" :key="lv" :value="lv">
                    {{ lv }}
                  </option>
                </select>
              </div>
            </template>
            <template v-else-if="levelsOf(item).length">
              <div class="m-idp-item-line2">
                目标等级：
                <select v-model="item.targetLevelName" class="m-idp-native-select"
                        :aria-label="`能力项 ${i + 1} 目标等级`">
                  <option :value="''" disabled>选择目标等级（必填）</option>
                  <option v-for="l in levelsOf(item)" :key="l.levelId" :value="l.levelName">
                    {{ l.levelName }}
                  </option>
                </select>
              </div>
            </template>
            <p v-if="dupHint(i) || candidateHint(i)" class="m-idp-row-err">
              {{ dupHint(i) || candidateHint(i) }}
            </p>
            <button class="m-idp-row-del" :aria-label="`删除能力项 ${i + 1}`"
                    @click="items.splice(i, 1)">删</button>
          </div>
          <button class="m-idp-link-btn" @click="addRow">+ 添加能力项</button>
        </template>
      </div>

      <button class="m-idp-action is-primary" :disabled="submitting" @click="submit">
        {{ submitting ? '提交中…' : '确认提交' }}
      </button>
    </template>

    <div v-else-if="detail" class="m-idp-empty">第一部分已确认，可在详情页查看已提交内容。</div>
    <div v-else class="m-idp-empty">计划不存在或无权查看。</div>
  </div>
</template>

<script setup lang="ts">
/**
 * M2.1 填写第一部分（移动，2026-12-11 补）：PC 版 IdpPart1Fill 的 H5 等价页。
 * 原生 input/select（04 §五：手机系统自带控件好用），校验与提交口径与 PC 完全一致。
 * 能力项双通道（2026-12-26 需求 v0.3.4，UI 规范 §3.6）：下拉末尾固定「其他（手工填写）」
 * → 名称文本输入行；行内即时防重提示不锁提交。无模型时（Q-1）直接手填。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  getIdpPaItemsForPlan,
  getIdpPlan,
  getIdpPostModelForPlan,
  listIdpPostsForPlan,
  submitIdpPart1,
} from '@/api/idp'
import type { PaPostVO } from '@/types/paPost'
import type { IdpLevelRow, IdpPaItemRow, IdpPlanDetail } from '@/types/idp'

/** itemId=0 表示手填通道；null 表示未选择（测评/手填二选一后确定） */
interface Row {
  itemId: number | null
  itemName?: string
  currentLevelName?: string
  targetLevelName?: string
}

const route = useRoute()
const router = useRouter()
const planId = computed(() => Number(route.params.id))
/** 我的发展链路进来的脱敏口径（2026-12-15）：回详情时原样带回；菜单/推送进来则无 */
const maskSelf = computed(() => route.query.maskSelf === '1')

const loading = ref(true)
const detail = ref<IdpPlanDetail | null>(null)
const paItems = ref<IdpPaItemRow[]>([])
const paPostId = ref<number | null>(null)
const paPostName = ref('')

/** 手填岗位通道（v0.3.6）：岗位下拉选了「不选岗位，直接手工填写」，整页与模型脱钩 */
const manualPost = ref(false)

/**
 * 手填行目标等级固定五档（v0.3.6）：全公司统一主档位（按 uf_pa_item_level 占比与
 * sort 序核实 2026-12-26），显示/落库均汉字，与测评项 target_level_name 口径一致。
 */
const FIXED_LEVELS = ['入门/新手', '胜任/熟手', '精进/能手', '引领/高手', '开创/专家']

/** 自动匹配失败时的岗位下拉：该部门 + 全公司通用岗位（与自动匹配同口径） */
const postOptions = ref<PaPostVO[]>([])
const pickedPostId = ref<number | null>(null)

const goals = ref<string[]>([''])
const items = ref<Row[]>([])
const submitting = ref(false)

/** 能力项候选是否就绪（自动匹配成功 或 上级已选岗位） */
/** 岗位是否待定：自动匹配、上级选了真实岗位、或选了手填通道后都不再拦 */
const needPostPick = computed(() => !paPostId.value && !manualPost.value && !paItems.value.length)

const postLabel = (p: PaPostVO) =>
  p.departmentName ? `${p.departmentName} · ${p.postName}` : `${p.postName}（通用）`

const addRow = () => {
  // Q-1 无模型：候选为空 → 新行直接是手填行（没有下拉可选）
  items.value.push({ itemId: paItems.value.length ? null : 0, itemName: '' })
}

/** 测评行的目标等级档位（该岗位模型）；手填行已改固定五档（FIXED_LEVELS），不再借模型档位 */
const levelsOf = (row: Row): IdpLevelRow[] =>
  paItems.value.find(c => c.itemId === row.itemId)?.levels ?? []

/** 行内防重提示（§3.6）：与其它行手填名重复 → 定位到第几行 */
const dupHint = (i: number): string => {
  const row = items.value[i]
  if (row.itemId !== 0 || !row.itemName?.trim()) return ''
  const name = row.itemName.trim().toLowerCase()
  const other = items.value.findIndex((r, j) =>
    j !== i && r.itemId === 0 && r.itemName?.trim().toLowerCase() === name)
  return other >= 0 ? `能力项名称与第 ${other + 1} 行重复` : ''
}

/** 手填名撞候选列表（§3.6）：红字引导回列表选择，不锁提交，后端复检兜底 */
const candidateHint = (i: number): string => {
  const row = items.value[i]
  if (row.itemId !== 0 || !row.itemName?.trim() || !paItems.value.length) return ''
  const name = row.itemName.trim().toLowerCase()
  return paItems.value.some(c => c.itemName.trim().toLowerCase() === name)
    ? '该能力项已存在于候选列表，请直接从列表选择'
    : ''
}

/** 按岗位 id 加载能力模型 → 能力项候选（换岗位时清掉已选行，防跨岗位串数据） */
const loadModelItems = async (postId: number, postName: string) => {
  try {
    // 按计划取岗位能力模型（后端按计划所属维度查，不依赖浏览器当前维度）
    const model = await getIdpPostModelForPlan(planId.value, postId)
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

const onPostPicked = async () => {
  // 手填岗位通道：不加载模型（paItems 保持为空），行渲染走手填分支
  if (pickedPostId.value === 0) {
    manualPost.value = true
    paPostId.value = null
    paPostName.value = ''
    paItems.value = []
    items.value = []
    addRow()
    return
  }
  manualPost.value = false
  const post = postOptions.value.find(p => p.id === pickedPostId.value)
  if (!post) return
  await loadModelItems(post.id, post.postName)
}

const onItemPicked = (i: number) => {
  const row = items.value[i]
  if (row.itemId === 0) {
    // 切到手填通道：清测评残留，名称重新输入，当前等级固定「暂无」
    row.itemName = ''
    row.currentLevelName = undefined
    return
  }
  const picked = paItems.value.find(c => c.itemId === row.itemId)
  if (!picked) return
  row.currentLevelName = picked.currentLevelName
}

const load = async () => {
  loading.value = true
  try {
    detail.value = await getIdpPlan(planId.value)
    if (detail.value.status === 0) {
      // 能力项候选：按培养对象自动匹配测评岗位（未配模型 → 上级必选岗位）
      try {
        const res = await getIdpPaItemsForPlan(planId.value)
        if (res.paPostId && res.items.length) {
          paPostId.value = res.paPostId
          paPostName.value = res.postName ?? ''
          paItems.value = res.items
        }
      } catch { /* 匹配失败 → 走岗位选择 */ }
      if (needPostPick.value) {
        try {
          // 该部门 + 通用岗位两个接口都拉，前端合并（同自动匹配口径）；均按计划取数
          const [deptPosts, genericPosts] = await Promise.all([
            detail.value.departmentId
              ? listIdpPostsForPlan(planId.value, detail.value.departmentId).catch(() => [])
              : Promise.resolve([]),
            listIdpPostsForPlan(planId.value, undefined, true).catch(() => []),
          ])
          postOptions.value = [...deptPosts, ...genericPosts.filter(
            g => !deptPosts.some(d => d.id === g.id))]
        } catch {
          postOptions.value = []
        }
      }
      if (!items.value.length) addRow()
    }
  } catch {
    detail.value = null
  } finally {
    loading.value = false
  }
}

onMounted(load)

const submit = async () => {
  const gs = goals.value.map(g => g.trim()).filter(Boolean)
  if (!gs.length) {
    ElMessage.warning('请至少填写一条绩效目标')
    return
  }
  // 岗位未定且无候选 → 只能手填通道（Q-1 无模型场景），不再拦在岗位
  if (needPostPick.value) {
    ElMessage.warning('请先选择测评岗位，再选择能力项')
    return
  }
  const noModel = !paItems.value.length
  // 行级校验先行（与 PC 同口径；行内红字提示不锁提交，提交时升级为拦截）
  const pickedIds = new Set<number>()
  for (let i = 0; i < items.value.length; i++) {
    const r = items.value[i]
    if (r.itemId === null) continue
    if (r.itemId === 0 && !(r.itemName ?? '').trim()) {
      ElMessage.warning(`第 ${i + 1} 行手填能力项必须填写名称`)
      return
    }
    const hint = dupHint(i) || candidateHint(i)
    if (hint) {
      ElMessage.warning(hint)
      return
    }
    if (r.itemId! > 0) {
      if (pickedIds.has(r.itemId!)) {
        const n = paItems.value.find(c => c.itemId === r.itemId)?.itemName ?? ''
        ElMessage.warning(`能力项「${n}」重复选择，请删除重复行`)
        return
      }
      pickedIds.add(r.itemId!)
    }
  }
  const rows = items.value
    .filter(r => r.itemId !== null)
    .map(r => r.itemId === 0
      ? {
          itemId: 0,
          itemSource: 2 as const,
          itemName: (r.itemName ?? '').trim(),
          targetLevelName: r.targetLevelName || undefined,
        }
      : {
          itemId: r.itemId!,
          itemSource: 1 as const,
          currentLevelName: r.currentLevelName || undefined,
          targetLevelName: r.targetLevelName || undefined,
        })
  // 目标等级必填（2026-12-16）：后端 NOT NULL，空值会 400
  const missingTarget = rows.find(r => !r.targetLevelName)
  if (missingTarget) {
    const n = missingTarget.itemName
      ?? paItems.value.find(c => c.itemId === missingTarget.itemId)?.itemName ?? ''
    ElMessage.warning(`能力项「${n}」未选择目标等级`)
    return
  }
  if (!rows.length) {
    ElMessage.warning(noModel ? '请至少填写一个优先发展能力项' : '请至少选择一个优先发展能力项')
    return
  }
  submitting.value = true
  try {
    await submitIdpPart1(planId.value, { goals: gs, items: rows })
    // 与 PC 对齐：交完接发展计划填写页，像表单翻页一样自然（H5 版 2026-12-17 已补齐）
    ElMessage.success('第一部分已提交，请继续填写发展计划')
    router.replace(`/m/idp/plan/${planId.value}/fill${maskSelf.value ? '?maskSelf=1' : ''}`)
  } finally {
    submitting.value = false
  }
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
.m-idp-field-label {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin: 0 0 8px;
}
.m-idp-goal-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 8px;
}
/* 目标序号：按当前行位置实时算，增删自动重排（2026-12-19 用户定） */
.m-idp-goal-idx {
  flex: 0 0 auto;
  min-width: 18px;
  line-height: 40px;
  font-size: 14px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-native-input {
  flex: 1;
  min-width: 0;
  min-height: 40px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 6px 10px;
  font-size: 14px;
  font-family: inherit;
  color: var(--color-text, #1d2129);
  box-sizing: border-box;
  background: var(--color-card, #fff);
}
.m-idp-native-select {
  min-height: 40px;
  padding: 6px 10px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  font-size: 14px;
  color: var(--color-text, #1d2129);
  appearance: auto;
}
.m-idp-row-del {
  flex-shrink: 0;
  align-self: flex-end;
  width: 40px;
  min-height: 40px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-card, #fff);
  color: var(--color-text-secondary, #4e5969);
  font-size: 13px;
  cursor: pointer;
}
.m-idp-post-select {
  width: 100%;
  box-sizing: border-box;
}
.m-idp-link-btn {
  border: none;
  background: none;
  color: var(--color-primary, #2563eb);
  font-size: 13px;
  cursor: pointer;
  padding: 4px 2px;
  flex-shrink: 0;
}
.m-idp-item-row {
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  padding: 10px;
  margin-bottom: 10px;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 8px;
}
.m-idp-item-row .m-idp-native-select,
.m-idp-item-row .m-idp-native-input {
  width: 100%;
  box-sizing: border-box;
}
.m-idp-item-current {
  width: 100%;
  margin: 0;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
/* 手填徽标（§3.6）：区分测评/手填来源 */
.m-idp-manual-badge {
  align-self: flex-start;
  font-size: 12px;
  line-height: 20px;
  padding: 0 6px;
  border-radius: 4px;
  color: #d25f00;
  background: rgba(210, 95, 0, 0.08);
  border: 1px solid rgba(210, 95, 0, 0.35);
}
/* 行内即时防重提示：红字不锁提交，提交时才拦（§3.6） */
.m-idp-row-err {
  width: 100%;
  margin: 0;
  font-size: 12px;
  color: #f56c6c;
}
.m-idp-item-line2 {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.m-idp-item-line2 .m-idp-native-select {
  flex: 1;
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
.m-idp-action:disabled {
  opacity: 0.6;
}
.m-idp-empty {
  text-align: center;
  padding: 48px 16px;
  color: var(--color-text-muted, #86909c);
  font-size: 14px;
}
</style>
