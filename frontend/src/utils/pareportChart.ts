import type { BarSeriesOption, EChartsOption, HeatmapSeriesOption, PieSeriesOption } from 'echarts'
import type { PaBandCount, PaDeptRow } from '@/types/paReportStats'

/**
 * 看板的图型配置（2026-12-02，原名「测评报表」）。
 *
 * 为什么不直接复用 {@code hr-report} 那份 {@code chartOptions.ts}：那份的输入是「指标 × 月份
 * × 单元趋势」，带发布段/回灌段的双口径、历史浅色描边等一整套人资报表特有的语义，
 * 47KB 里真正能用的只有配色和坐标轴默认值。照抄过来会让这个页面背上它一辈子不需要的分支。
 *
 * 两种视图各有一套图型（用户 2026-12-02 拍板「分开」），因为数据形状根本不同：
 * - 等级总览是一维数据（每个等级一个数）→ 柱/条/饼/环；
 * - 部门明细是二维数据（部门 × 等级）→ 堆叠/分组/热力。
 *
 * 2026-12-02 又按「数据适合什么」裁过一轮：雷达把 5 个有序等级当成 5 个独立维度（语义就错了），
 * 矩形树图 / 旭日图在十几个人的样本上就是两块色块，统统撤掉了。
 * 撤下的图型在 {@code echartsCore.ts} 里的注册**故意保留**，加回来不用再动注册表。
 *
 * 配色：等级是有序类目（新手 → 专家），所以走单一蓝相的顺序色阶而不是分类色 ——
 * 分类色会让「能手」和「新手」看起来是同级的两个东西，而它们是有高低之分的。
 * 部门是无序类目，只有需要区分部门时才用分类色。
 */

export type BandChartType = 'column' | 'bar' | 'donut' | 'pie'
export type DeptChartType = 'stackedColumn' | 'groupedColumn' | 'stackedBar' | 'heatmap'

export const BAND_CHART_OPTIONS: readonly { value: BandChartType; label: string }[] = [
  { value: 'column', label: '柱状图' },
  { value: 'bar', label: '条形图' },
  { value: 'donut', label: '环形图' },
  { value: 'pie', label: '饼图' },
]

export const DEPT_CHART_OPTIONS: readonly { value: DeptChartType; label: string }[] = [
  { value: 'stackedBar', label: '堆叠条形图' },
  { value: 'stackedColumn', label: '堆叠柱状图' },
  { value: 'groupedColumn', label: '分组柱状图' },
  { value: 'heatmap', label: '热力图' },
]

const NAVY = '#23507A'
const INK2 = '#5a6472'
const GRID = '#dbe1e8'
const MUTED = '#8a93a0'

/**
 * 顺序色阶（浅 → 深）：等级越高颜色越深，与「新手 → 专家」的方向一致。
 * 最浅端刻意不取到接近白：白底上看不出段与段的边界，第一档会像「没画」。
 */
const BAND_RAMP = ['#b7d4f7', '#8cbdf2', '#63a4ea', '#3987e5', '#256abf', '#184f95', '#0d366b']

/** 堆叠段之间的白缝：相邻两个浅色档贴在一起时，没有缝就分不清是两段还是一段 */
const STACK_SEAM = { borderColor: '#ffffff', borderWidth: 1 }

const AXIS_LABEL = { color: INK2, fontSize: 11 }
const AXIS_LINE = { lineStyle: { color: GRID } }
const SPLIT_LINE = { lineStyle: { color: GRID } }
const LEGEND = {
  top: 4,
  right: 8,
  itemWidth: 14,
  itemHeight: 8,
  textStyle: { fontSize: 11, color: INK2 },
}

const clamp01 = (t: number): number => Math.min(1, Math.max(0, t))

const mixHex = (a: string, b: string, t: number): string => {
  const pa = parseInt(a.slice(1), 16)
  const pb = parseInt(b.slice(1), 16)
  const channel = (shift: number): string => {
    const va = (pa >> shift) & 255
    const vb = (pb >> shift) & 255
    return Math.round(va + (vb - va) * clamp01(t))
      .toString(16)
      .padStart(2, '0')
  }
  return `#${channel(16)}${channel(8)}${channel(0)}`
}

/**
 * 第 i 个等级的颜色：在整条色阶上按位置取，而不是「第 0 个取第 0 档」。
 * 等级个数是配置出来的（现在是 5 个，以后可能是 4 个或 6 个），
 * 写死下标会让 6 档里最后两档同色 —— 那时没人看得出它们不是同一级。
 */
const bandColor = (i: number, n: number): string => {
  if (n <= 1) return BAND_RAMP[3] ?? NAVY
  const x = (i / (n - 1)) * (BAND_RAMP.length - 1)
  const lo = BAND_RAMP[Math.floor(x)] ?? NAVY
  const hi = BAND_RAMP[Math.min(BAND_RAMP.length - 1, Math.ceil(x))] ?? NAVY
  return mixHex(lo, hi, x - Math.floor(x))
}

/** 深底给白字、浅底给墨字：热力图 / 树图的标签不能糊在同色块里 */
const readableOn = (hex: string): string => {
  const n = parseInt(hex.slice(1), 16)
  const channel = (shift: number): number => ((n >> shift) & 255) / 255
  const linear = (c: number): number => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)
  const lum =
    0.2126 * linear(channel(16)) + 0.7152 * linear(channel(8)) + 0.0722 * linear(channel(0))
  return 1.05 / (lum + 0.05) >= (lum + 0.05) / 0.063 ? '#ffffff' : '#1d2229'
}

const emptyOption = (msg = '暂无已封存的测评报告'): EChartsOption => ({
  title: {
    text: msg,
    left: 'center',
    top: 'middle',
    textStyle: { color: MUTED, fontSize: 12, fontWeight: 'normal' },
  },
})

/**
 * 文字的显示宽度（按「一个汉字 = 两个西文字」折算）。
 * 不能直接用 length：11px 下「集团人力资源部」是 7 个字 ≈ 77px，
 * 而同样 length 的英文只有它一半宽，按字符数判断会该转不转、该留白不换算。
 */
const displayWidth = (s: string): number => {
  let w = 0
  for (const ch of s) w += /[⺀-鿿＀-￯]/.test(ch) ? 2 : 1
  return w
}

/** 类别轴标签太长时旋转：部门名动辄七八个字，横排会挤成一团黑 */
const rotateFor = (names: string[]): number => {
  const longest = names.reduce((m, n) => Math.max(m, displayWidth(n)), 0)
  return longest > 8 ? 30 : 0
}

/** 底部留白要跟着旋转角度走，否则旋转后的标签会被裁掉半截 */
const bottomFor = (names: string[], base = 26): number => (rotateFor(names) > 0 ? 62 : base)

/** 左侧留白按最长标签的实际宽度算，而不是写死一个数：写死不是留出死白就是贴边 */
const leftFor = (names: string[], min = 40, max = 140): number => {
  const longest = names.reduce((m, n) => Math.max(m, displayWidth(n)), 0)
  // 11px 下 1 个宽度单位 ≈ 5.6px，再给 12px 的留白，避免标签贴到轴线上
  return Math.min(max, Math.max(min, Math.round(longest * 5.6) + 12))
}

// ================================================================ 等级总览（一维）

export const buildBandOption = (
  type: BandChartType,
  bands: PaBandCount[],
  total: number,
): EChartsOption => {
  const items = bands.filter(b => b.count > 0)
  if (items.length === 0) return emptyOption()

  const names = bands.map(b => b.name)
  const colors = bands.map((_, i) => bandColor(i, bands.length))

  switch (type) {
    case 'column': {
      const series: BarSeriesOption = {
        type: 'bar',
        barMaxWidth: 40,
        data: bands.map((b, i) => ({
          value: b.count,
          itemStyle: { color: colors[i] },
        })) as BarSeriesOption['data'],
        label: { show: true, position: 'top', color: INK2, fontSize: 11 },
      }
      return {
        grid: { left: 48, right: 18, top: 24, bottom: bottomFor(names, 34) },
        tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
        xAxis: {
          type: 'category',
          data: names,
          axisLabel: { ...AXIS_LABEL, rotate: rotateFor(names), interval: 0 },
          axisLine: AXIS_LINE,
          axisTick: { show: false },
        },
        yAxis: { type: 'value', minInterval: 1, splitLine: SPLIT_LINE, axisLabel: AXIS_LABEL },
        series: [series],
      }
    }
    case 'bar': {
      // 条形图从下往上读：反转一次让第一个等级落在最上面，与表格顺序一致
      const rows = [...bands].reverse()
      const rowColors = [...colors].reverse()
      const series: BarSeriesOption = {
        type: 'bar',
        barMaxWidth: 18,
        data: rows.map((b, i) => ({
          value: b.count,
          itemStyle: { color: rowColors[i] },
        })) as BarSeriesOption['data'],
        label: { show: true, position: 'right', color: INK2, fontSize: 11 },
      }
      return {
        grid: { left: leftFor(rows.map(b => b.name), 40, 120), right: 48, top: 12, bottom: 26 },
        tooltip: { trigger: 'item' },
        xAxis: { type: 'value', minInterval: 1, splitLine: SPLIT_LINE, axisLabel: AXIS_LABEL },
        yAxis: {
          type: 'category',
          data: rows.map(b => b.name),
          axisLabel: AXIS_LABEL,
          axisLine: AXIS_LINE,
          axisTick: { show: false },
        },
        series: [series],
      }
    }
    case 'pie':
    case 'donut': {
      const series: PieSeriesOption = {
        type: 'pie',
        radius: type === 'donut' ? ['42%', '68%'] : '70%',
        center: ['50%', '52%'],
        minShowLabelAngle: 4,
        avoidLabelOverlap: true,
        itemStyle: { borderColor: '#fff', borderWidth: 1 },
        data: items.map(b => ({
          name: b.name,
          value: b.count,
          itemStyle: { color: colors[bands.indexOf(b)] },
        })),
        label: { color: INK2, fontSize: 11, formatter: '{b} {c} 人' },
      }
      return {
        tooltip: { trigger: 'item', formatter: '{b}<br/>{c} 人（{d}%）' },
        legend: { ...LEGEND, orient: 'vertical', left: 8, top: 'middle' },
        // 总量写在环心：环形图中间空出来的地方正好放「一共多少人」
        graphic:
          type === 'donut'
            ? [
                {
                  type: 'text',
                  left: 'center',
                  top: '46%',
                  style: {
                    text: `共 ${total} 人`,
                    fill: NAVY,
                    fontSize: 15,
                    fontWeight: 600,
                    align: 'center',
                  },
                },
              ]
            : undefined,
        series: [series],
      }
    }
  }
}

// ================================================================ 部门明细（二维）

export const buildDeptOption = (
  type: DeptChartType,
  bands: PaBandCount[],
  rows: PaDeptRow[],
): EChartsOption => {
  if (rows.length === 0 || bands.length === 0) return emptyOption()

  const bandNames = bands.map(b => b.name)
  const colors = bandNames.map((_, i) => bandColor(i, bandNames.length))
  const deptNames = rows.map(r => r.deptName)

  // 一个人都没有的等级不列进图例：图例里留个点不亮的项，看着像这块数据丢了，
  // 其实是这个维度里根本没人落在这一级。
  const activeBandNames = bandNames.filter((_, bi) => rows.some(r => (r.counts[bi] ?? 0) > 0))

  // 每个部门里最外侧的那个非空等级。堆叠图的「合计」标签要挂在这一段上 ——
  // 竖向柱是最上面一段、横向条是最右面一段，挂到空的那档上会贴在柱腰/条中间，
  // 看着像段内一个小计，而不是这根柱/条的总数。
  const edgeBandOfRow = rows.map(r => {
    for (let bi = bandNames.length - 1; bi >= 0; bi -= 1) if ((r.counts[bi] ?? 0) > 0) return bi
    return -1
  })

  switch (type) {
    case 'stackedColumn':
    case 'groupedColumn': {
      const stacked = type === 'stackedColumn'
      const series: BarSeriesOption[] = bandNames.map((name, bi) => ({
        name,
        type: 'bar',
        stack: stacked ? 'band' : undefined,
        // 堆叠柱不设上限的话，部门只有两三个时一根柱子能粗到占掉半张图
        barMaxWidth: stacked ? 56 : Math.max(10, Math.floor(48 / bandNames.length)),
        itemStyle: stacked ? { color: colors[bi], ...STACK_SEAM } : { color: colors[bi] },
        emphasis: { focus: 'series' },
        // 分组柱里 0 人不必标出来：一排 0 会把有数的柱子挤得看不清
        label: stacked
          ? { show: false }
          : {
              show: true,
              position: 'top',
              color: INK2,
              fontSize: 10,
              formatter: (p: { value: unknown }) => (Number(p.value) > 0 ? String(p.value) : ''),
            },
        data: stacked
          ? rows.map((r, ri) => ({
              value: r.counts[bi] ?? 0,
              // 堆叠柱只在最外侧的非空段标个部门合计：每段都标会把柱子塞满，
              // 而只标外侧那段，读起来就是「这根柱一共多少人」。
              label:
                edgeBandOfRow[ri] === bi
                  ? {
                      show: true,
                      position: 'top' as const,
                      color: INK2,
                      fontSize: 11,
                      fontWeight: 600 as const,
                      formatter: () => String(r.total),
                    }
                  : { show: false },
            }))
          : rows.map(r => r.counts[bi] ?? 0),
      }))
      return {
        grid: { left: 48, right: 18, top: 34, bottom: bottomFor(deptNames, 34) },
        tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
        legend: { ...LEGEND, data: activeBandNames },
        xAxis: {
          type: 'category',
          data: deptNames,
          axisLabel: { ...AXIS_LABEL, rotate: rotateFor(deptNames), interval: 0 },
          axisLine: AXIS_LINE,
          axisTick: { show: false },
        },
        yAxis: { type: 'value', minInterval: 1, splitLine: SPLIT_LINE, axisLabel: AXIS_LABEL },
        series,
      }
    }
    case 'stackedBar': {
      // 横向条形：部门名在纵轴上横排，部门一多也不会像柱状图那样挤成黑边
      const series: BarSeriesOption[] = bandNames.map((name, bi) => ({
        name,
        type: 'bar',
        stack: 'band',
        // 不设上限时 ECharts 会把条撑满整行高度，两三个部门时看着像两块砖
        barMaxWidth: 26,
        itemStyle: { color: colors[bi], ...STACK_SEAM },
        emphasis: { focus: 'series' },
        // 与堆叠柱同一口径：只在每个部门最外侧那段标一个部门合计。
        // 不加这批标签的话，这张图在静态截图里一个数字都没有，只能靠悬停才知道几口人。
        data: rows.map((r, ri) => ({
          value: r.counts[bi] ?? 0,
          label:
            edgeBandOfRow[ri] === bi
              ? {
                  show: true,
                  position: 'right' as const,
                  distance: 6,
                  color: INK2,
                  fontSize: 11,
                  fontWeight: 600 as const,
                  formatter: () => String(r.total),
                }
              : { show: false },
        })),
      }))
      return {
        // 左侧按最长部门名算，右侧留出合计标签的位置
        grid: { left: leftFor(deptNames, 56), right: 44, top: 30, bottom: 26 },
        tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
        legend: { ...LEGEND, data: activeBandNames },
        xAxis: { type: 'value', minInterval: 1, splitLine: SPLIT_LINE, axisLabel: AXIS_LABEL },
        yAxis: {
          type: 'category',
          // 反转：人数最多的部门排在最上面（rows 已按人数倒序）
          data: [...deptNames].reverse(),
          axisLabel: AXIS_LABEL,
          axisLine: AXIS_LINE,
          axisTick: { show: false },
        },
        series: series.map(s => ({ ...s, data: [...(s.data as object[])].reverse() })),
      }
    }
    case 'heatmap': {
      const max = Math.max(1, ...rows.flatMap(r => r.counts))
      const series: HeatmapSeriesOption = {
        type: 'heatmap',
        data: rows.flatMap((row, y) =>
          row.counts.map((count, x) => ({
            value: [x, y, count],
            label: { color: readableOn(mixHex('#ffffff', NAVY, count / max)) },
          })),
        ) as HeatmapSeriesOption['data'],
        label: { show: true, fontSize: 11 },
        emphasis: { itemStyle: { borderColor: NAVY, borderWidth: 1 } },
      }
      return {
        tooltip: {
          trigger: 'item',
          formatter: (params) => {
            const value = (params as { value?: unknown }).value
            const cell = Array.isArray(value) ? value : []
            const dept = deptNames[Number(cell[1])]
            const band = bandNames[Number(cell[0])]
            return dept && band ? `${dept} · ${band}<br/>${Number(cell[2])} 人` : ''
          },
        },
        // 左侧按最长部门名算；底部 76 是给下面的 visualMap 色条让位
        grid: { left: leftFor(deptNames, 56), right: 24, top: 18, bottom: 76 },
        xAxis: {
          type: 'category',
          data: bandNames,
          axisLabel: AXIS_LABEL,
          axisLine: AXIS_LINE,
          splitArea: { show: false },
        },
        yAxis: {
          type: 'category',
          data: deptNames,
          inverse: true,
          axisLabel: AXIS_LABEL,
          axisLine: AXIS_LINE,
          splitArea: { show: false },
        },
        visualMap: {
          min: 0,
          max,
          orient: 'horizontal',
          left: 'center',
          bottom: 4,
          itemWidth: 120,
          itemHeight: 10,
          text: ['多', '少'],
          calculable: false,
          textStyle: { fontSize: 10, color: INK2 },
          inRange: { color: ['#f2f7fd', ...BAND_RAMP] },
        },
        series: [series],
      }
    }
  }
}

/**
 * 部门级图型该给多高（px）。
 *
 * 横排图（堆叠条 / 热力图）的行是部门，行数决定高度：画布写死 340 时，
 * 2 个部门下面空出半张图、20 个部门每行只剩十几像素，两头都不合适。
 * 竖排图（两种柱状）的横向是部门，高度与行数无关，给个固定的够用值。
 *
 * 夹在 [260, 480]：低于 260 图例和轴标签会打架，高于 480 一张图就占满一屏，
 * 再多的部门宁可行内挤一点也不让页面无限长。
 */
export const deptChartHeight = (type: DeptChartType, rowCount: number): number => {
  const perRow = type === 'stackedBar' ? 34 : type === 'heatmap' ? 30 : 0
  // 100 是图例 + 轴标签 + 底部色条的固定开销
  const natural = perRow > 0 ? rowCount * perRow + 100 : 340
  return Math.min(480, Math.max(260, natural))
}

/**
 * 部门明细的表格数据：给页面下方的 el-table 用（图表看趋势，表格看准确数字）。
 * 放在这里而不是页面里，是因为它必须与图表读同一份 rows / bands —— 分开算会出现
 * 「图上是 3 人、表里是 4 人」这种没人能复现的差异。
 */
export const deptTableRows = (
  bands: PaBandCount[],
  rows: PaDeptRow[],
): { deptName: string; total: number; cells: number[] }[] =>
  rows.map(r => ({
    deptName: r.deptName,
    total: r.total,
    cells: bands.map((_, bi) => r.counts[bi] ?? 0),
  }))

/**
 * 等级总览的表格数据，同样与图表共用一份 bands。
 *
 * 占比写死一位小数：这里只是让人对「这个等级占多少」有个量级感，
 * 精确到 0.01% 在几十人的样本上没有意义，反而让一列数字长得看不过来。
 */
export const bandTableRows = (
  bands: PaBandCount[],
  total: number,
): { name: string; count: number; pct: string }[] =>
  bands.map(b => ({
    name: b.name,
    count: b.count,
    pct: total > 0 ? `${((b.count / total) * 100).toFixed(1)}%` : '—',
  }))
