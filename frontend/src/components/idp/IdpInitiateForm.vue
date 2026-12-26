<template>
  <!--
    发起计划表单（原 IdpInitiateDialog 的表体，2026-12-18 抽出共用）：
    PC 端由恢复的 IdpInitiateDialog 弹窗壳包裹，移动端由独立页 /m/idp/initiate 承载。
    壳/页面自己放「取消 / 发起」按钮，通过 ref 调 submit()、读 submitting() 显示加载态。
  -->
  <!-- 重新发起：原配置带不出来的部分明示，不静默丢 -->
  <el-alert v-if="prefillWarnings.length" type="warning" :closable="false" class="idp-prefill-warn">
    <template #title>按已作废计划 #{{ prefill?.planId }} 重新发起，以下内容请确认：</template>
    <div v-for="(w, i) in prefillWarnings" :key="i">· {{ w }}</div>
  </el-alert>
  <!-- 第一步：选人 + 周期 -->
  <el-form label-width="90px">
    <el-form-item label="部门">
      <el-tree-select
        v-model="form.departmentId"
        :data="deptTree"
        :props="deptTreeProps"
        node-key="id"
        check-strictly
        filterable
        clearable
        :disabled="hasPreset"
        placeholder="不选则不限部门，选了只列该部门（含下级部门）的人"
        style="width: 100%"
        @change="onDepartmentChange"
      />
    </el-form-item>
    <el-form-item label="培养对象" required>
      <!-- 未选部门：保持原搜索框（维度授权范围内全量搜索） -->
      <ResourceAutocomplete
        v-if="!form.departmentId"
        v-model="form.resourceId"
        style="width: 100%"
        placeholder="搜索姓名选择培养对象"
        dimension-scoped
        :disabled="hasPreset"
        @change="onTargetChange"
      />
      <!-- 选了部门（2026-12-23）：改下拉选，点开即列该部门（含下级部门）全部人员，输入姓名/拼音在这批人里搜 -->
      <el-select
        v-else
        v-model="form.resourceId"
        filterable
        remote
        remote-show-suffix
        clearable
        :remote-method="searchDeptPeople"
        :loading="deptPeopleLoading"
        :disabled="hasPreset"
        placeholder="选择培养对象（仅本部门及下级部门人员）"
        no-data-text="该部门下没有匹配的人员"
        style="width: 100%"
        @change="onTargetChange"
      >
        <el-option
          v-for="r in deptPeopleOptions"
          :key="r.id"
          :label="formatPerson(r)"
          :value="r.id"
        />
        <!-- 已选的人不在当前候选里时（重开/重新发起回填）标签文字自己出，避免退化成裸 ID -->
        <template #label="{ label, value }">{{ personLabel(value, label) }}</template>
        <template #empty>
          <div class="idp-person-empty">{{ deptPeopleLoading ? '加载中…' : '该部门下没有匹配的人员' }}</div>
        </template>
      </el-select>
    </el-form-item>
    <el-form-item label="周期类型" required>
      <el-radio-group v-model="form.periodType" @change="onPeriodTypeChange">
        <el-radio :value="1">年度</el-radio>
        <el-radio :value="2">季度</el-radio>
        <el-radio :value="3">自定义</el-radio>
      </el-radio-group>
    </el-form-item>
    <el-form-item v-if="form.periodType === 1" label="年度" required>
      <el-input-number v-model="form.periodYear" :min="2026" :max="2035" controls-position="right" />
    </el-form-item>
    <el-form-item v-if="form.periodType === 2" label="季度" required>
      <el-select v-model="form.periodNo" style="width: 140px">
        <el-option v-for="q in 4" :key="q" :label="`Q${q}`" :value="q" />
      </el-select>
      <el-input-number v-model="form.periodYear" :min="2026" :max="2035"
                       controls-position="right" style="margin-left: 12px" />
    </el-form-item>
    <el-form-item v-if="form.periodType === 3" label="起止日期" required>
      <el-date-picker v-model="customPeriod" type="daterange" value-format="YYYY-MM-DD"
                      start-placeholder="开始" end-placeholder="截止" style="width: 100%" />
    </el-form-item>

    <!-- 第二步：复盘策略（选项由周期过滤派生，§3.5） -->
    <el-form-item label="复盘策略" required>
      <el-radio-group v-model="form.reviewStrategy" @change="onStrategyChange">
        <el-radio :value="1">按月</el-radio>
        <el-radio :value="2">按周</el-radio>
        <el-radio :value="3">自定义区间</el-radio>
      </el-radio-group>
    </el-form-item>

    <!-- 按月：只列周期覆盖的月份，全选默认全勾（允许跳选留空窗） -->
    <el-form-item v-if="form.reviewStrategy === 1 && monthChoices.length" label="复盘月份">
      <div class="idp-check-grid">
        <el-checkbox
          :model-value="allMonthsChecked"
          @update:model-value="toggleAllMonths"
        >全选</el-checkbox>
        <el-checkbox
          v-for="m in monthChoices"
          :key="m.key"
          :label="m.key"
          :value="m.value"
          v-model="monthChecked[m.key]"
        >{{ m.label }}</el-checkbox>
      </div>
    </el-form-item>

    <!-- 按周：第 1 周 = 起始日起 7 天，依次编号；末周不足 7 天截到截止日 -->
    <el-form-item v-if="form.reviewStrategy === 2 && weekChoices.length" label="复盘周次">
      <div class="idp-check-grid">
        <el-checkbox
          :model-value="allWeeksChecked"
          @update:model-value="toggleAllWeeks"
        >全选</el-checkbox>
        <el-checkbox
          v-for="w in weekChoices"
          :key="w.key"
          :value="w.value"
          v-model="weekChecked[w.key]"
          :title="`${w.start} ~ ${w.end}`"
        >{{ w.label }}</el-checkbox>
      </div>
    </el-form-item>

    <!-- 自定义区间：逐区间起止，锁定在周期内，相邻衔接 -->
    <el-form-item v-if="form.reviewStrategy === 3" label="复盘区间">
      <div class="idp-intervals">
        <div v-for="(it, i) in customIntervals" :key="i" class="idp-interval-row">
          <el-date-picker v-model="it.start" type="date" value-format="YYYY-MM-DD"
                          :min="periodBounds.start" :max="periodBounds.end"
                          placeholder="起始" style="width: 140px" @change="clampInterval(i)" />
          <span class="idp-interval-sep">~</span>
          <el-date-picker v-model="it.end" type="date" value-format="YYYY-MM-DD"
                          :min="periodBounds.start" :max="periodBounds.end"
                          placeholder="截止" style="width: 140px" @change="clampInterval(i)" />
          <span v-if="intervalError(i)" class="idp-interval-err">{{ intervalError(i) }}</span>
          <el-button link type="danger" @click="removeInterval(i)">删除</el-button>
        </div>
        <el-button link type="primary" @click="addInterval">+ 添加区间</el-button>
      </div>
    </el-form-item>

    <!-- 区间预览条：实时反映共 N 个区间 -->
    <el-form-item label="区间预览">
      <span class="idp-preview">
        共 {{ periodCount }} 个区间（每区间验收完成 → 总进度 +{{ periodProgressStep }}%）
      </span>
    </el-form-item>

    <el-form-item label="复盘确认方式">
      <el-radio-group v-model="form.evalMode">
        <el-radio :value="1">每次复盘后确认</el-radio>
        <el-radio :value="2">复盘结束后确认</el-radio>
      </el-radio-group>
      <div class="idp-leader-hint">
        {{ form.evalMode === 2 ? '全部区间复盘完成（或手动强制结束）后，责任人对全部任务一次性确认' : '每个区间按时复盘后，责任人即收到一轮复盘确认（逾期补填不触发）' }}
      </div>
    </el-form-item>

    <el-form-item label="直接上级">
      <ResourceAutocomplete
        v-model="form.leaderResourceId"
        style="width: 100%"
        placeholder="选择培养对象后自动带出，可修改"
      />
      <div v-if="leaderHint" class="idp-leader-hint">{{ leaderHint }}</div>
    </el-form-item>
    <el-form-item label="发起说明">
      <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="200"
                placeholder="可选，随通知展示给上级/本人" />
    </el-form-item>
  </el-form>
</template>

<script setup lang="ts">
/**
 * D1 发起表单（F1）：选人 + 周期 + 复盘策略（§3.5 周期驱动）+ 发起说明。
 *
 * 关键口径（04 §3.5）：可选项全部由所填周期过滤派生——改周期即重算，
 * 界面上不出现超出周期的选项（不是先选后报错）；自定义改周期后超界已填日期直接清空。
 */
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import ResourceAutocomplete from '@/components/ResourceAutocomplete.vue'
import { deptTreeProps, useDepartmentTree } from '@/composables/useDepartmentTree'
import { createIdpPlan, getIdpPaItems } from '@/api/idp'
import { searchResources } from '@/api/ecology'
import type { IdpRelaunchDraft } from '@/types/idp'

const emit = defineEmits<{ created: [planId: number] }>()

/** 重新发起预填：父页面从接口 11 取已作废计划的 RelaunchDraft 传进来 */
const props = defineProps<{
  prefill?: IdpRelaunchDraft | null
  /** 指定培养对象（「计划发起」列表行内发起用）：只预填人员并带出上级，其余走默认 */
  presetResource?: { resourceId: number; name?: string } | null
}>()
const prefill = computed(() => props.prefill ?? null)
const prefillWarnings = computed(() => prefill.value?.warnings ?? [])
const hasPreset = computed(() => !!props.presetResource && !props.prefill)

const form = reactive<{
  departmentId?: number
  resourceId?: number
  periodType: 1 | 2 | 3
  periodYear: number
  periodNo?: number
  reviewStrategy: 1 | 2 | 3
  evalMode: 1 | 2
  leaderResourceId?: number
  remark?: string
}>({
  periodType: 1,
  periodYear: new Date().getFullYear() + 1,
  reviewStrategy: 1,
  evalMode: 1,
})

const customPeriod = ref<[string, string] | null>(null)
const submitting = ref(false)

// 部门树（2026-12-22）：培养对象联动用——选部门后资源搜索只在该部门下查
const { treeData: deptTree, load: loadDeptTree } = useDepartmentTree()
onMounted(() => { void loadDeptTree() })

// ------------------------------------------------ 选了部门后的培养对象下拉（2026-12-23）

/** 下拉候选里的一行（/search/resources 返回，只取展示姓名需要的字段） */
interface DeptPerson {
  id: number
  lastname: string
  departmentName?: string
  companyName?: string
}

/** remote 下拉只渲染当次搜索结果，已选标签文字靠这份缓存出（否则会退化成裸 ID） */
const knownPeople = ref(new Map<number, DeptPerson>())
const rememberPerson = (person: DeptPerson) => {
  knownPeople.value.set(person.id, person)
}

/** 下拉里的人员展示：姓名（公司·部门）｜同名不同人可区分，缺什么省什么 */
const formatPerson = (r: DeptPerson) => {
  const org = [r.companyName, r.departmentName].filter(Boolean).join('·')
  return org ? `${r.lastname}（${org}）` : r.lastname
}

/** el-select #label 的接管：缓存里有就用缓存，没有再用 el-select 给的 label */
const personLabel = (id: number, fallback?: string) => {
  const person = knownPeople.value.get(id)
  if (person) return formatPerson(person)
  return fallback && fallback !== String(id) ? fallback : String(id)
}

const deptPeopleOptions = ref<DeptPerson[]>([])
const deptPeopleLoading = ref(false)
/** 搜索请求序号：连续输入/换部门只认最后一次响应，旧响应直接丢弃 */
let deptPeopleSeq = 0

/**
 * 部门下拉的远程搜索（el-select remote-method）：
 * - keyword 为空（点开下拉）→ 拉该部门（含全部下级部门）全部在岗人员，单页上限 1000 人
 * - 输入姓名/拼音 → 在这批范围内按关键字过滤；同时仍叠加维度授权裁剪（dimensionScoped），
 *   选了部门也不能越过本维度授权范围
 */
const searchDeptPeople = async (keyword: string) => {
  const deptId = form.departmentId
  if (!deptId) return
  const seq = ++deptPeopleSeq
  deptPeopleLoading.value = true
  try {
    const page = await searchResources({
      keyword: (keyword ?? '').trim(),
      pageSize: 1000,
      departmentIds: deptId,
      dimensionScoped: true,
      includeSubDepartments: true,
    })
    if (seq !== deptPeopleSeq) return
    const rows = page.list ?? []
    rows.forEach(rememberPerson)
    deptPeopleOptions.value = rows
  } catch {
    if (seq !== deptPeopleSeq) return
    deptPeopleOptions.value = []
  } finally {
    if (seq === deptPeopleSeq) deptPeopleLoading.value = false
  }
}

// ------------------------------------------------ 预填（重新发起）

const resetForm = () => {
  form.departmentId = undefined
  form.resourceId = undefined
  deptPeopleSeq++
  deptPeopleOptions.value = []
  form.leaderResourceId = undefined
  leaderHint.value = ''
  form.remark = undefined
  customPeriod.value = null
  customIntervals.value = []
  form.periodType = 1
  form.periodYear = new Date().getFullYear() + 1
  form.periodNo = undefined
  form.reviewStrategy = 1
  form.evalMode = 1
}

// ------------------------------------------------ 周期边界（派生选项的数据源）

const periodBounds = computed(() => {
  const y = form.periodYear
  if (form.periodType === 1) {
    return { start: `${y}-01-01`, end: `${y}-12-31`, days: 365 }
  }
  if (form.periodType === 2) {
    const qs = [0, 3, 6, 9][form.periodNo ?? 1]
    const start = new Date(Date.UTC(y, qs, 1))
    const end = new Date(Date.UTC(y, qs + 3, 0))
    return { start: fmt(start), end: fmt(end), days: 0 }
  }
  if (customPeriod.value && customPeriod.value[0] && customPeriod.value[1]) {
    return { start: customPeriod.value[0], end: customPeriod.value[1], days: 0 }
  }
  return { start: '', end: '', days: 0 }
})

const fmt = (d: Date) => d.toISOString().slice(0, 10)

/** 周期覆盖的自然日序列（按月/按周派生用） */
const parse = (s: string) => {
  const [y, m, d] = s.split('-').map(Number)
  return new Date(Date.UTC(y, m - 1, d))
}

// ------------------------------------------------ 按月

interface MonthChoice { key: string; value: number; label: string }
const monthChoices = computed<MonthChoice[]>(() => {
  const { start, end } = periodBounds.value
  if (!start || !end) return []
  const out: MonthChoice[] = []
  let cur = parse(start)
  const last = parse(end)
  while (cur <= last) {
    const y = cur.getUTCFullYear()
    const m = cur.getUTCMonth() + 1
    out.push({ key: `${y}-${m}`, value: m, label: `${y}年${m}月` })
    cur = new Date(Date.UTC(y, m, 1))
  }
  return out
})

const monthChecked = reactive<Record<string, boolean>>({})

watch(monthChoices, choices => {
  // 改周期即重算：按新周期重建勾选表，默认全勾。
  // immediate：进页时年度默认 2027、monthChoices 一次成型且不再变，
  // 不加 immediate 这条 watch 永不触发，勾选表是空 → 提交被「至少勾一个月份」拦死
  // （2026-12-10 浏览器实测踩中：截图里 12 个复选框全部未勾）。
  for (const k of Object.keys(monthChecked)) delete monthChecked[k]
  for (const c of choices) monthChecked[c.key] = true
}, { immediate: true })

const allMonthsChecked = computed(() =>
  monthChoices.value.length > 0 && monthChoices.value.every(c => monthChecked[c.key]),
)

const toggleAllMonths = (v: boolean) => {
  for (const c of monthChoices.value) monthChecked[c.key] = !!v
}

// ------------------------------------------------ 按周

interface WeekChoice { key: string; value: number; label: string; start: string; end: string }
const weekChoices = computed<WeekChoice[]>(() => {
  const { start, end } = periodBounds.value
  if (!start || !end) return []
  const s = parse(start)
  const e = parse(end)
  const out: WeekChoice[] = []
  let no = 1
  let cur = s
  while (cur <= e) {
    const wkEnd = new Date(Math.min(cur.getTime() + 6 * 86400_000, e.getTime()))
    out.push({
      key: `w${no}`,
      value: no,
      label: `第 ${no} 周`,
      start: fmt(cur),
      end: fmt(wkEnd),
    })
    cur = new Date(cur.getTime() + 7 * 86400_000)
    no++
  }
  return out
})

const weekChecked = reactive<Record<string, boolean>>({})

watch(weekChoices, choices => {
  for (const k of Object.keys(weekChecked)) delete weekChecked[k]
  for (const c of choices) weekChecked[c.key] = true
}, { immediate: true })

const allWeeksChecked = computed(() =>
  weekChoices.value.length > 0 && weekChoices.value.every(c => weekChecked[c.key]),
)

const toggleAllWeeks = (v: boolean) => {
  for (const c of weekChoices.value) weekChecked[c.key] = !!v
}

// ------------------------------------------------ 自定义区间

interface CustomInterval { start?: string; end?: string }
const customIntervals = ref<CustomInterval[]>([])

watch(periodBounds, () => {
  // 改周期：超出新周期的已填日期直接清空（不报错不截断，§3.5）
  const { start, end } = periodBounds.value
  if (!start || !end) return
  for (const it of customIntervals.value) {
    if (it.start && (it.start < start || it.start > end)) it.start = undefined
    if (it.end && (it.end < start || it.end > end)) it.end = undefined
  }
})

watch(form, () => {
  if (form.periodType === 3 && !customIntervals.value.length) {
    customIntervals.value = [{}]
  }
})

const addInterval = () => {
  const last = customIntervals.value[customIntervals.value.length - 1]
  // 预填上一区间截止日 + 1 天；衔接日超出周期截止则留空
  let prefill: string | undefined
  if (last?.end) {
    const next = new Date(parse(last.end).getTime() + 86400_000)
    prefill = fmt(next)
    if (periodBounds.value.end && prefill > periodBounds.value.end) prefill = undefined
  }
  customIntervals.value.push({ start: prefill })
}

const removeInterval = (i: number) => {
  customIntervals.value.splice(i, 1)
}

const clampInterval = (i: number) => {
  // 某行只填一端（半填）→ 行内提示；起止超界由 picker min/max 锁，这里兜底清
  const it = customIntervals.value[i]
  if (!it) return
  const { start, end } = periodBounds.value
  if (it.start && start && (it.start < start || it.start > end)) it.start = undefined
  if (it.end && end && (it.end < start || it.end > end)) it.end = undefined
}

const intervalError = (i: number): string => {
  const it = customIntervals.value[i]
  if (!it) return ''
  const hasStart = !!it.start
  const hasEnd = !!it.end
  if (!hasStart && !hasEnd) return '请填写该区间起止'
  if (hasStart !== hasEnd) return '请补全该区间起止'
  if (it.start! > it.end!) return '起始不能晚于截止'
  // 相邻衔接（上一区间截止日 + 1 = 下一区间起始日）
  if (i > 0) {
    const prev = customIntervals.value[i - 1]
    if (prev?.end && it.start) {
      const expected = fmt(new Date(parse(prev.end).getTime() + 86400_000))
      if (it.start !== expected) return `须衔接上一区间（${expected} 起）`
    }
  }
  return ''
}

// ------------------------------------------------ 预览

const periodCount = computed(() => {
  if (form.reviewStrategy === 1) {
    return monthChoices.value.filter(c => monthChecked[c.key]).length
  }
  if (form.reviewStrategy === 2) {
    return weekChoices.value.filter(c => weekChecked[c.key]).length
  }
  return customIntervals.value.filter((it, i) => it.start && it.end && !intervalError(i)).length
})

const periodProgressStep = computed(() =>
  periodCount.value ? Math.round((100 / periodCount.value) * 10) / 10 : 0,
)

// ------------------------------------------------ 提交

const onPeriodTypeChange = () => {
  // 策略选项随周期重算（watch 已处理勾选表）；自定义周期清空起止
  if (form.periodType !== 3) customPeriod.value = null
}

const onStrategyChange = () => {
  if (form.reviewStrategy === 3 && !customIntervals.value.length) customIntervals.value = [{}]
}

/** 上级提示：带不出组织关系时展示原因；带出时显示「按泛微组织关系带出，可修改」 */
const leaderHint = ref('')
/** 换人联动请求序号：连续换人只认最后一次请求的结果，旧响应回来直接丢弃 */
let leaderReqSeq = 0

const onTargetChange = async (resourceId?: number) => {
  // 选定培养对象后带出部门岗位 + 直接上级（paItems 顺手返回）。
  // 每次换人都重算：先清掉旧上级与提示，再按新对象的组织关系带出；选择器始终可手动改。
  const seq = ++leaderReqSeq
  form.leaderResourceId = undefined
  leaderHint.value = ''
  if (!resourceId) return
  try {
    const info = await getIdpPaItems(resourceId)
    if (seq !== leaderReqSeq) return
    if (info.leaderResourceId) {
      form.leaderResourceId = info.leaderResourceId
      leaderHint.value = info.leaderName
        ? `已按泛微组织关系带出：${info.leaderName}（可修改）`
        : '已按泛微组织关系带出（可修改）'
    } else {
      leaderHint.value = info.leaderMessage || ''
    }
  } catch { /* 选人后暂不阻塞，发起时服务层校验 */ }
}

// 清空培养对象（点输入框 × 清掉）时 ResourceAutocomplete 只发 update:modelValue、
// 不发 change，上面 onTargetChange 收不到——这里补一条：对象被清掉就同步清掉直接上级。
watch(() => form.resourceId, v => {
  if (v) return
  leaderReqSeq++
  form.leaderResourceId = undefined
  leaderHint.value = ''
})

/** 切换部门（2026-12-22 部门联动人员）：已选培养对象可能不在新部门，一律清空，
 *  连同直接上级/提示一起清（走 form.resourceId 的 watch 也行，这里显式清更直观）。
 *  2026-12-23：选了部门 → 培养对象改下拉，切换后清掉旧候选并立即预拉新部门（含下级）人员。 */
const onDepartmentChange = () => {
  leaderReqSeq++
  form.resourceId = undefined
  form.leaderResourceId = undefined
  leaderHint.value = ''
  deptPeopleSeq++
  deptPeopleOptions.value = []
  deptPeopleLoading.value = false
  if (form.departmentId) void searchDeptPeople('')
}

/**
 * 预填流程：先清后填。周期类型/年度/季度赋值会触发 monthChoices/
 * weekChoices 重算并默认全勾，所以要 nextTick 等勾选表重建完再按原配置覆写
 * （否则会被默认全勾盖掉跳选的月份/周次）。
 * 弹窗时代由 open 触发；改页面后由父组件异步取回 draft 触发（无值=按默认表单起）。
 *
 * immediate（2026-12-23 补）：PC 弹窗每次打开都重挂载表单，prefill 在挂载时已经就位；
 * 不加 immediate 这条 watch 永远不触发（实测「重新发起」弹窗只有告警条、人员/部门/周期全是空的）。
 * 放在 leaderHint 定义之后（immediate 在 setup 当下执行，提前声明会撞 TDZ）。
 */
watch(() => props.prefill, async p => {
  resetForm()
  if (!p) return
  await nextTick()
  form.departmentId = p.departmentId ?? undefined
  form.resourceId = p.resourceId ?? undefined
  // 选了部门 → 培养对象走部门下拉：先记下原人员（标签出姓名），再拉该部门候选
  if (form.departmentId) {
    if (p.resourceId) {
      rememberPerson({
        id: p.resourceId,
        lastname: p.resourceName ?? '',
        departmentName: p.departmentName ?? undefined,
      })
    }
    void searchDeptPeople('')
  }
  form.periodType = (p.periodType ?? 1) as 1 | 2 | 3
  if (p.periodYear) form.periodYear = p.periodYear
  if (p.periodNo) form.periodNo = p.periodNo
  form.reviewStrategy = (p.reviewStrategy ?? 1) as 1 | 2 | 3
  form.evalMode = (p.evalMode ?? 1) as 1 | 2
  if (form.periodType === 3) {
    customPeriod.value = p.periodStart && p.periodEnd ? [p.periodStart, p.periodEnd] : null
  }
  form.leaderResourceId = p.leaderResourceId ?? undefined
  leaderHint.value = p.leaderResourceId ? '已按原计划带出上级，可修改' : ''
  form.remark = p.remark ?? undefined
  // 原勾选/区间在勾选表重建后覆写
  await nextTick()
  if (form.reviewStrategy === 1 && p.monthNos) {
    for (const c of monthChoices.value) {
      if (c.value) monthChecked[c.key] = p.monthNos.includes(c.value)
    }
  } else if (form.reviewStrategy === 2 && p.weekNos) {
    for (const c of weekChoices.value) {
      weekChecked[c.key] = p.weekNos.includes(c.value)
    }
  } else if (form.reviewStrategy === 3 && p.intervals?.length) {
    customIntervals.value = p.intervals.map(it => ({ start: it.start, end: it.end }))
  }
}, { immediate: true })

/** 指定培养对象（计划发起页行内「计划发起」）：预填人员并照常从泛微带出直接上级。
 *  必须放在 onTargetChange / leaderHint 定义之后（immediate 在 setup 当下执行） */
watch(() => props.presetResource, async r => {
  if (!r || props.prefill) return
  resetForm()
  await nextTick()
  form.resourceId = r.resourceId
  await onTargetChange(r.resourceId)
}, { immediate: true })

const submit = async () => {
  if (!form.resourceId) {
    ElMessage.warning('请选择培养对象')
    return
  }
  const payload: Record<string, unknown> = {
    resourceId: form.resourceId,
    periodType: form.periodType,
    periodYear: form.periodType === 3 ? undefined : form.periodYear,
    periodNo: form.periodType === 2 ? form.periodNo : undefined,
    periodStart: form.periodType === 3 ? customPeriod.value?.[0] : undefined,
    periodEnd: form.periodType === 3 ? customPeriod.value?.[1] : undefined,
    reviewStrategy: form.reviewStrategy,
    evalMode: form.evalMode,
    leaderResourceId: form.leaderResourceId || undefined,
    remark: form.remark || undefined,
  }
  if (form.periodType === 3 && (!customPeriod.value?.[0] || !customPeriod.value?.[1])) {
    ElMessage.warning('请填写自定义周期起止日期')
    return
  }
  if (form.reviewStrategy === 1) {
    const monthNos = monthChoices.value.filter(c => monthChecked[c.key]).map(c => c.value)
    if (!monthNos.length) {
      ElMessage.warning('请至少勾选一个复盘月份')
      return
    }
    payload.monthNos = monthNos
  } else if (form.reviewStrategy === 2) {
    const weekNos = weekChoices.value.filter(c => weekChecked[c.key]).map(c => c.value)
    if (!weekNos.length) {
      ElMessage.warning('请至少勾选一个复盘周次')
      return
    }
    payload.weekNos = weekNos
  } else {
    const bad = customIntervals.value.findIndex(it => intervalError(customIntervals.value.indexOf(it)))
    if (bad >= 0 || !periodCount.value) {
      ElMessage.warning('请补全自定义区间（起止在周期内且相邻衔接）')
      return
    }
    payload.intervals = customIntervals.value.map(it => ({ start: it.start!, end: it.end! }))
  }

  submitting.value = true
  try {
    const d = await createIdpPlan(payload as never)
    emit('created', d.id)
  } catch {
    // 错误信息由 request 拦截器统一弹出（查重 R5 / 状态非法等）
  } finally {
    submitting.value = false
  }
}

defineExpose({ submit, submitting: () => submitting.value })
</script>

<style scoped>
.idp-prefill-warn {
  margin-bottom: 16px;
}
.idp-leader-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.6;
  margin-top: 2px;
}
.idp-check-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;
}
.idp-check-grid .el-checkbox {
  margin-right: 0;
}
.idp-intervals {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
}
.idp-interval-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.idp-interval-sep {
  color: var(--color-text-muted, #86909c);
}
.idp-interval-err {
  color: var(--color-danger, #f53f3f);
  font-size: 12px;
}
.idp-preview {
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
/* 部门人员下拉空态：与测评发起页 .select-empty-hint 同款 */
.idp-person-empty {
  padding: 10px 0;
  font-size: 14px;
  color: #909399;
  text-align: center;
}
</style>
