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
        <!-- 绩效目标：不设上限，默认 1 条必填；表格化（2026-12-29 用户定）：每列带表头 -->
        <div class="idp-card">
          <h3 class="idp-card-title">绩效目标 <span class="idp-req">至少 1 条</span></h3>
          <el-table :data="goals" border class="idp-p1-table">
            <el-table-column label="序号" width="64" align="center" class-name="col-mid">
              <template #default="{ $index }">{{ $index + 1 }}</template>
            </el-table-column>
            <el-table-column label="绩效目标" min-width="480">
              <template #default="{ $index }">
                <el-input v-model="goals[$index]" placeholder="请填写绩效目标" maxlength="200"
                          show-word-limit />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="80" align="center" class-name="col-mid">
              <template #default="{ $index }">
                <el-button v-if="goals.length > 1" link type="danger"
                           @click="goals.splice($index, 1)">删除</el-button>
                <span v-else class="idp-p1-noop">—</span>
              </template>
            </el-table-column>
          </el-table>
          <el-button link type="primary" class="idp-p1-add" @click="goals.push('')">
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
              <!-- 手填通道二（v0.3.6）：不关联测评模型，整页手填 -->
              <el-option label="不选岗位，直接手工填写" :value="0" />
            </el-select>
          </div>
          <template v-else>
            <p v-if="manualPost" class="idp-post-hint">
              未关联测评模型：能力项手工填写，目标等级为固定五档。
            </p>
            <p v-else-if="paPostId" class="idp-post-hint">
              测评岗位：{{ paPostName }}（能力项来自该岗位的能力模型）
            </p>
            <!-- 表格化（2026-12-29 用户定）：每列带表头；防重红字提示并入能力项列内 -->
            <el-table :data="items" border class="idp-p1-table">
              <el-table-column label="能力项" min-width="300">
                <template #default="{ row, $index }">
                  <div class="idp-item-cell">
                    <div class="idp-item-cell-line">
                      <el-select v-if="paItems.length" v-model="row.itemId" filterable
                                 placeholder="选择能力项" style="width: 220px"
                                 @change="onItemPicked($index)">
                        <el-option v-for="c in paItems" :key="c.itemId"
                                   :label="c.itemName" :value="c.itemId" />
                        <el-option label="其他（手工填写）" :value="0" />
                      </el-select>
                      <span v-else class="idp-manual-badge">手填</span>
                      <template v-if="paItems.length && row.itemId === 0">
                        <span class="idp-manual-badge">手填</span>
                        <el-input v-model="row.itemName" placeholder="填写能力项名称（≤200字）"
                                  maxlength="200" style="width: 220px" />
                      </template>
                      <template v-else-if="!paItems.length">
                        <el-input v-model="row.itemName" placeholder="填写能力项名称（≤200字）"
                                  maxlength="200" style="width: 100%" />
                      </template>
                    </div>
                    <!-- 行内即时防重提示（§3.6）：红字不锁提交，提交时仍会拦 + 后端再拦 -->
                    <p v-if="dupHint($index) || candidateHint($index)" class="idp-row-err">
                      {{ dupHint($index) || candidateHint($index) }}
                    </p>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="当前等级" width="110" align="center" class-name="col-mid">
                <template #default="{ row }">
                  {{ row.itemId === 0 ? '暂无' : (row.currentLevelName || '暂无') }}
                </template>
              </el-table-column>
              <el-table-column label="目标等级" width="170" class-name="col-mid">
                <template #default="{ row }">
                  <!-- 手填行（itemId===0）：固定五档下拉（v0.3.6，显示/落库均汉字，与测评项一致）；
                       测评行：该岗位模型档位 -->
                  <el-select v-if="row.itemId === 0 || !paItems.length" v-model="row.targetLevelName"
                             placeholder="目标等级（必填）" style="width: 150px"
                             :disabled="row.itemId === null">
                    <el-option v-for="lv in FIXED_LEVELS" :key="lv" :label="lv" :value="lv" />
                  </el-select>
                  <el-select v-else v-model="row.targetLevelName"
                             placeholder="目标等级（必填）" style="width: 150px"
                             :disabled="row.itemId === null">
                    <el-option v-for="l in levelsOf(row)" :key="l.levelId"
                               :label="l.levelName" :value="l.levelName" />
                  </el-select>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="80" align="center" class-name="col-mid">
                <template #default="{ $index }">
                  <el-button link type="danger" @click="items.splice($index, 1)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
            <el-button link type="primary" class="idp-p1-add" @click="addRow">+ 添加能力项</el-button>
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
 * 能力项双通道（2026-12-26 需求 v0.3.4，UI 规范 §3.6）：下拉选岗位模型能力项，
 * 末尾固定「其他（手工填写）」→ 文本输入行（当前等级固定「暂无」）；行内即时防重
 * 提示不锁提交，提交时前端再拦 + 后端复检。无模型时（Q-1）直接手填 + 目标等级文本输入。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaBackLink from '@/components/PaBackLink.vue'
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

const loading = ref(false)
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

/** 按岗位 id 加载能力模型 → 能力项候选（顺带换岗位时清掉已选行，防跨岗位串数据） */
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

const onPostPicked = async (postId: number) => {
  // 手填岗位通道：不加载模型（paItems 保持为空），行渲染走手填分支
  if (postId === 0) {
    manualPost.value = true
    paPostId.value = null
    paPostName.value = ''
    paItems.value = []
    items.value = []
    addRow()
    return
  }
  manualPost.value = false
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
  } finally {
    loading.value = false
  }
}

onMounted(load)

const onItemPicked = async (i: number) => {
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
  // 等级候选已随接口 15 / 模型接口带出（levelsOf 读取），无需再调接口 16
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
  // 行级校验先行（行内红字提示不锁提交，提交时升级为拦截；后端会再复检一遍）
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
    ElMessage.success('第一部分已提交，请继续填写发展计划')
    // 0→1 后上级自己的发展计划也要填（与本人同时各填一份）：提交完直接接到下一页，
    // 像表单翻页一样自然；填完回详情页
    router.replace(`/idp/plans/${planId.value}/fill`)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
/* 2026-12-19 挂进 IdpLayout：外层已有 24px 页边距，这里不再补内边距；
   左右缩进与「待办」首页一致（铺满内容区，不再居中限宽） */
.idp-part1 {
  width: 100%;
  padding: 0 0 40px;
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
/* 表格化（2026-12-29 用户定）：第一部分两张卡各一张带表头表格，行内控件塞进单元格 */
.idp-p1-table {
  width: 100%;
}
.idp-p1-add {
  margin-top: 10px;
}
.idp-p1-noop {
  color: var(--color-text-muted, #86909c);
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
.idp-item-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.idp-item-cell-line {
  display: flex;
  align-items: center;
  gap: 8px;
}
/* 手填徽标（§3.6）：区分测评/手填来源 */
.idp-manual-badge {
  flex: 0 0 auto;
  font-size: 12px;
  line-height: 20px;
  padding: 0 6px;
  border-radius: 4px;
  color: #d25f00;
  background: rgba(210, 95, 0, 0.08);
  border: 1px solid rgba(210, 95, 0, 0.35);
}
/* 行内即时防重提示：红字不锁提交，提交时才拦（§3.6） */
.idp-row-err {
  margin: 0;
  font-size: 12px;
  color: #f56c6c;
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
