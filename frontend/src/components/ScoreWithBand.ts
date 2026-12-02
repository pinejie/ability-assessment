import { h } from 'vue'
import type { VNode } from 'vue'

/**
 * 「分数 · 档位」单元格（2026-11-24，2026-12-01 从报告抽屉里抽出来共用）。
 *
 * 档位名一律由后端给（{@code uf_pa_band} 区间在服务端算），前端<b>不做</b>分值到档位的映射：
 * 同一张区间表在报告、列表、导出三处各算一遍，迟早出现同一分数两种档位。
 * 所以这里只负责排版，不传 band 就只显示分数。
 *
 * 样式在同名的 {@code styles/score-band.css} 里，<b>不能</b>写进使用方的 scoped 块 ——
 * 函数式组件的节点由 h() 现造、不带 data-v 哈希，scoped 规则匹配不到它们，
 * 表现为「·」分隔符消失、档位名和数字糊成一串。
 */
export const ScoreWithBand = (props: { score: number | null; band?: string | null }): VNode => {
  if (props.score == null) {
    return h('span', { class: 'sc-wrap' }, [h('span', { class: 'muted' }, '—')])
  }
  const children: VNode[] = [h('span', { class: 'num sc-value' }, props.score.toFixed(2))]
  if (props.band) {
    children.push(h('span', { class: 'sc-band' }, props.band))
  }
  return h('span', { class: 'sc-wrap' }, children)
}

export default ScoreWithBand
