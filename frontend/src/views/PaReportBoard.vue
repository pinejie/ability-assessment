<template>
  <div class="pa-report-board">
    <div class="page-header">
      <h1 class="page-title">
        看板
        <span v-if="stats?.dimensionName" class="dimension-tag">{{ stats.dimensionName }}</span>
        <span v-if="stats?.year" class="year-tag">{{ stats.year }} 年度</span>
        <el-button size="small" :loading="loading" class="header-refresh" @click="load">
          刷新
        </el-button>
      </h1>
      <p class="page-description">
        统计当前维度下<b>当前进行中年度</b>的等级分布，只含已确认封存的报告 ——
        未封存的是还没核对完的草稿，会随重算变动，不进报表。
        等级顺序来自岗位的「岗位分值区间」配置，没人的等级也保留在轴上（0 人本身是信息）。
      </p>
    </div>

    <!-- 没有激活年度：这是配置缺失，不是「暂无数据」，要给能照着做的下一步 -->
    <el-alert
      v-if="!loading && stats && stats.year === null"
      type="warning"
      show-icon
      :closable="false"
      title="该维度还没有「进行中」的年度"
      description="报表按当前激活年度取数。请先到「基础数据维护 → 年度设置」新增或重新开启一个年度。"
      class="hint"
    />

    <div v-else-if="!loading && stats && stats.total === 0 && dataReady" class="hint">
      <el-empty description="本年度还没有已封存的测评报告，封存后才会进入报表" />
    </div>

    <template v-else>
      <div class="kpis">
        <div class="kpi">
          <div class="k-label">已封存报告</div>
          <div class="k-val">{{ stats?.total ?? 0 }}</div>
        </div>
        <div class="kpi">
          <div class="k-label">覆盖部门</div>
          <div class="k-val">{{ stats?.rows.length ?? 0 }}</div>
        </div>
        <div v-for="b in topBands" :key="b.name" class="kpi">
          <div class="k-label">{{ b.name }}</div>
          <div class="k-val">{{ b.count }}</div>
        </div>
      </div>

      <div class="board-grid">
        <el-card class="board-card">
          <template #header>
            <div class="toolbar">
              <span class="card-title">公司级统计</span>
              <el-select
                v-model="bandType"
                size="small"
                class="type-select"
                aria-label="公司级统计图型"
              >
                <el-option
                  v-for="o in BAND_CHART_OPTIONS"
                  :key="o.value"
                  :value="o.value"
                  :label="o.label"
                />
              </el-select>
            </div>
          </template>
          <div ref="bandChartEl" v-loading="loading" class="chart" :style="{ height: chartHeight }" />

          <!-- 图看趋势，表看准确数字。图与表之间拉一条分隔线：两块内容性质不同，
               不分开看的人会以为表格是图例 -->
          <div class="chart-divider" />

          <!-- 表区固定高度（两张表共用一个值，见 tableHeight）：卡片高度不随部门数变化，
               行多出来的在表体内部滚动，表头与合计行固定不动 -->
          <el-table
            :data="bandRows"
            border
            size="small"
            class="detail-table"
            :height="tableHeight"
            show-summary
            :summary-method="bandSummary"
          >
            <el-table-column prop="name" label="等级" min-width="100" />
            <el-table-column prop="count" label="人数" width="90" align="right" />
            <el-table-column prop="pct" label="占比" width="90" align="right" />
          </el-table>
        </el-card>

        <el-card class="board-card">
          <template #header>
            <div class="toolbar">
              <span class="card-title">部门级统计</span>
              <el-select
                v-model="deptType"
                size="small"
                class="type-select"
                aria-label="部门级统计图型"
              >
                <el-option
                  v-for="o in DEPT_CHART_OPTIONS"
                  :key="o.value"
                  :value="o.value"
                  :label="o.label"
                />
              </el-select>
            </div>
          </template>
          <div ref="deptChartEl" v-loading="loading" class="chart" :style="{ height: chartHeight }" />

          <div class="chart-divider" />

          <el-table
            :data="tableRows"
            border
            size="small"
            class="detail-table"
            :height="tableHeight"
            show-summary
            :summary-method="summaryRow"
          >
            <el-table-column prop="deptName" label="部门" min-width="140" />
            <el-table-column
              v-for="(b, bi) in stats?.bands ?? []"
              :key="b.name"
              :label="b.name"
              width="78"
              align="right"
            >
              <template #default="{ row }">{{ row.cells[bi] ?? 0 }}</template>
            </el-table-column>
            <el-table-column prop="total" label="合计" width="82" align="right" />
          </el-table>
        </el-card>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import echarts from '@/utils/echartsCore'
import type { ECharts } from '@/utils/echartsCore'
import { getPaReportStats } from '@/api/paReport'
import {
  BAND_CHART_OPTIONS,
  DEPT_CHART_OPTIONS,
  bandTableRows,
  buildBandOption,
  buildDeptOption,
  deptChartHeight,
  deptTableRows,
} from '@/utils/pareportChart'
import type { BandChartType, DeptChartType } from '@/utils/pareportChart'
import type { PaReportStats } from '@/types/paReportStats'

/**
 * 看板页（2026-12-02，原名「测评报表」）。
 *
 * 等级总览和部门明细同时展示，各自选图型。两块读的是**同一次请求**的结果 ——
 * 接口 mode=dept 的返回里本来就同时带 bands 和 rows，所以不存在
 * 「总览 12 人、明细加起来 11 人」这种两个视图对不上的情况，也省一次往返。
 *
 * 图型不记忆：每次进页面都回默认（总览=柱状图，明细=堆叠条形图）。
 * 图型是「这次想看什么」的临时选择，记住上次的选择只会让人下次打开时莫名其妙。
 *
 * 明细默认用条形而不是柱状：真到十几二十个部门时，柱状图的横轴标签会重叠成一团，
 * 条形图把部门名竖排在纵轴，部门再多也只是往后加行。
 */
const bandType = ref<BandChartType>('column')
const deptType = ref<DeptChartType>('stackedBar')

const stats = ref<PaReportStats | null>(null)
const loading = ref(false)
const dataReady = ref(false)
const bandChartEl = ref<HTMLDivElement | null>(null)
const deptChartEl = ref<HTMLDivElement | null>(null)
let bandChart: ECharts | null = null
let deptChart: ECharts | null = null

/** 只取前三名做 KPI 卡：五个等级全铺开就变成一排数字，反而看不出重点 */
const topBands = computed(() =>
  [...(stats.value?.bands ?? [])]
    .sort((a, b) => b.count - a.count)
    .slice(0, 3),
)

const tableRows = computed(() => {
  const s = stats.value
  if (!s) return []
  return deptTableRows(s.bands, s.rows)
})

/** 等级明细表的行：与左图读同一份 bands，占比按 total 算，合计行不会和 KPI 对不上 */
const bandRows = computed(() => {
  const s = stats.value
  if (!s) return []
  return bandTableRows(s.bands, s.total)
})

/*
 * 表区高度（2026-12-02）
 *
 * 两张表共用一个高度，左右下边缘才能对齐；卡片高度也不再随部门数变来变去 ——
 * 看板是固定格子，页面高度跳会让正看着的人丢掉位置。
 *
 * 高度按「两边行数较多的那个」算，不是写死一个数：等级只有 5 个、部门只有 2 个时，
 * 写死 10 行会留一大片空白。夹在 [MIN_ROWS, MAX_ROWS] 之间 ——
 * 少于此数就留白（稳定优先），多于此数就在表体内部滚动。
 *
 * 行高/表头高是 el-table size="small" 的实测值，改 size 或全局样式后要重新量。
 */
const MIN_ROWS = 5
const MAX_ROWS = 10
const EL_ROW_H = 32
const EL_HEADER_H = 32
const EL_SUMMARY_H = 32
/** 表格上下边框，不加这一行滚动条会在最后一行的边框上切一刀 */
const EL_BORDER_H = 2

const tableHeight = computed(() => {
  const rows = Math.max(bandRows.value.length, tableRows.value.length)
  const clamped = Math.min(Math.max(rows, MIN_ROWS), MAX_ROWS)
  return EL_HEADER_H + clamped * EL_ROW_H + EL_SUMMARY_H + EL_BORDER_H
})

/*
 * 两块图共用一个高度，取部门级图型算出来的值：
 * 横排图的行数才决定需要多高，公司级那块只有 5 个等级，跟着拉高也不会变形。
 * 两边同高，下方两张表的顶边才对得齐 —— 一张高一张矮，看的人会以为表格错位了。
 */
const chartHeight = computed(() => `${deptChartHeight(deptType.value, tableRows.value.length)}px`)

const bandSummary = (param: { columns: { property?: string }[]; data: { count: number }[] }) => {
  const sum = param.data.reduce((acc, row) => acc + row.count, 0)
  return param.columns.map((col, i) => {
    if (i === 0) return '合计'
    if (col.property === 'count') return String(sum)
    if (col.property === 'pct') return sum > 0 ? '100.0%' : '—'
    return ''
  })
}

/** 合计行：各等级列求和 + 总计，用的就是表格里的数，不另外查一遍 */
const summaryRow = (param: { columns: { property?: string }[]; data: { cells: number[]; total: number }[] }) => {
  return param.columns.map((col, i) => {
    if (i === 0) return '合计'
    if (col.property === 'total') {
      return String(param.data.reduce((sum, row) => sum + row.total, 0))
    }
    const bi = i - 1
    return String(param.data.reduce((sum, row) => sum + (row.cells[bi] ?? 0), 0))
  })
}

/**
 * 拿实例，没有就按容器初始化 —— 两块图各管各的容器，互不影响。
 *
 * 还要求实例绑的就是当前这个 DOM：没有激活年度 / 0 人时模板走 alert 或 empty 分支，
 * 图表容器被 v-if 摘掉了。等数据回来再渲染时容器是**新节点**，老实例还挂在已脱离文档的
 * 旧节点上，直接 setOption 会画进一个没人看的 canvas，页面一片空白。
 */
const ensureChart = (el: HTMLDivElement | null, current: ECharts | null): ECharts | null => {
  if (!el) {
    current?.dispose()
    return null
  }
  if (current && current.getDom() === el) return current
  current?.dispose()
  return echarts.init(el)
}

const renderCharts = () => {
  const s = stats.value
  if (!s) return

  bandChart = ensureChart(bandChartEl.value, bandChart)
  deptChart = ensureChart(deptChartEl.value, deptChart)

  // 没有激活年度 / 一个人都没有：清掉画布，不要把空图画成一片白
  const blank = s.year === null || s.total === 0
  if (blank) {
    bandChart?.clear()
    deptChart?.clear()
    return
  }

  bandChart?.setOption(buildBandOption(bandType.value, s.bands, s.total), true)
  deptChart?.setOption(buildDeptOption(deptType.value, s.bands, s.rows), true)
  bandChart?.resize()
  deptChart?.resize()
}

const load = async () => {
  loading.value = true
  try {
    // 固定 mode=dept：它的返回同时含等级总数和部门行，一次拿齐两块图的数据
    stats.value = await getPaReportStats('dept')
    dataReady.value = true
  } catch {
    ElMessage.error('加载看板数据失败')
  } finally {
    loading.value = false
    // 等 v-loading 的遮罩撤掉再量尺寸：遮罩在时容器高度还没定下来，init 会拿到 0 宽
    await nextTick()
    renderCharts()
  }
}

/** 换图型不重新取数：数据没变，只是换一种画法 */
watch([bandType, deptType], () => nextTick(renderCharts))

const onResize = () => {
  bandChart?.resize()
  deptChart?.resize()
}

onMounted(() => {
  window.addEventListener('resize', onResize)
  load()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  bandChart?.dispose()
  deptChart?.dispose()
  bandChart = null
  deptChart = null
})
</script>

<style scoped>
.page-header {
  margin-bottom: 12px;
}
.page-title {
  margin: 0 0 6px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.header-refresh {
  margin-left: auto;
}
.dimension-tag,
.year-tag {
  font-size: 12px;
  font-weight: 500;
  color: #23507a;
  background: #eaf2fb;
  border: 1px solid #cfe0f5;
  border-radius: 4px;
  padding: 1px 8px;
}
.year-tag {
  color: #5a6472;
  background: #f4f6f9;
  border-color: #e2e7ee;
}
.page-description {
  color: #666;
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
}
/*
 * 两块并排且左右对称：等宽 1fr:1fr，高度拉平。
 * 不按内容给不同权重 —— 一旦一边宽一边窄，「对称」就不成立了，
 * 而部门表真挤不下时可以横向滚动，不需要靠抢另一边的宽度来解决。
 */
.board-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  align-items: stretch;
  gap: 16px;
}
.board-card {
  min-width: 0; /* 不加这行 grid 子项会被内容撑破，图宽度算不出来 */
  display: flex;
  flex-direction: column;
}
/*
 * 卡片内容纵向排布：图区（高度见 chartHeight，随部门数变）、分隔线、表区固定高度（tableHeight）。
 * 两张表的高度由 tableHeight 定死，不再靠内容多少互相拉扯 ——
 * 之前靠 margin-top:auto 把表推到底部，但两张表本身高度不同，下边缘永远是错开的。
 */
.board-card :deep(.el-card__body) {
  display: flex;
  flex-direction: column;
  flex: 1;
}
/* 窗口窄了并列会挤成两条缝，索性折回上下堆叠 */
@media (max-width: 1200px) {
  .board-grid {
    grid-template-columns: 1fr;
  }
}
.board-card :deep(.el-card__header) {
  padding: 10px 16px;
}
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.card-title {
  font-size: 14px;
  font-weight: 600;
  color: #23507a;
}
.type-select {
  width: 112px;
}
.hint {
  margin-top: 12px;
}
.kpis {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  margin: 14px 0 16px;
}
.kpi {
  min-width: 104px;
  padding: 10px 14px;
  border: 1px solid #e2e7ee;
  border-radius: 6px;
  background: #fafbfd;
}
.k-label {
  font-size: 12px;
  color: #5a6472;
}
.k-val {
  font-size: 20px;
  font-weight: 600;
  color: #23507a;
  font-variant-numeric: tabular-nums;
  line-height: 1.4;
}
/*
 * 高度由 chartHeight 绑在行内样式上（部门多时图要跟着长高），
 * 这里的 340 只是图表库初始化前的兜底值，别当真实高度看。
 */
.chart {
  width: 100%;
  height: 340px;
}
/*
 * 图与表的分隔：图是「大概长什么样」，表是「准确多少」，
 * 两块挤在一起会被当成一张图的图例区，拉一条线明确分开。
 */
.chart-divider {
  margin: 12px 0;
  border-top: 1px solid #e2e7ee;
}
.detail-table {
  /* 间距交给 .chart-divider，这里不再补 margin —— 两者叠加会多出一截空隙 */
}
</style>
