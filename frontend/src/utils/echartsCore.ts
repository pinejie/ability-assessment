import * as echarts from 'echarts/core'
import { BarChart, HeatmapChart, PieChart, RadarChart, SunburstChart, TreemapChart } from 'echarts/charts'
import {
  GraphicComponent,
  GridComponent,
  LegendComponent,
  RadarComponent,
  TitleComponent,
  TooltipComponent,
  VisualMapComponent,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { ECharts } from 'echarts/core'

/**
 * 按需引入 echarts（2026-12-02）。
 *
 * <p>为什么不用 {@code import * as echarts from 'echarts'}：全量引入让这一页的 chunk
 * 变成 1.1MB（gzip 380KB），而它只画六种图。按需注册后同样这六种图只要三分之一左右，
 * 报表页是给管理层偶尔点开看的，不值得为它拖一个全量图表库首屏。</p>
 *
 * <p><b>加新图型时必须来这里补注册</b>：漏了不会报错，只会画出一片空白 ——
 * 因为 option 里写了 {@code type: 'xxx'} 却没有对应的 chart 实现。</p>
 */
echarts.use([
  BarChart,
  PieChart,
  RadarChart,
  TreemapChart,
  SunburstChart,
  HeatmapChart,
  GridComponent,
  TooltipComponent,
  LegendComponent,
  TitleComponent,
  GraphicComponent,
  VisualMapComponent,
  RadarComponent,
  CanvasRenderer,
])

export type { ECharts }
export default echarts
