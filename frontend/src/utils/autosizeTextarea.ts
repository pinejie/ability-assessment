/**
 * 原生 textarea 自动长高指令（2026-12-19）：
 * 默认 1 行，随内容自动长高，最多 maxRows 行（超出后框内滚动）。
 * PC 端用 Element Plus 的 :autosize；移动端原生 textarea 用这个指令对齐同一口径。
 *
 * 用法：`<textarea v-autosize="4" rows="1" ...>`（值为最大行数，缺省 4）
 */
import type { Directive } from 'vue'

const DEFAULT_MAX_ROWS = 4

const rowsOf = (binding: { value?: unknown }): number => {
  const v = binding.value
  return typeof v === 'number' && v > 0 ? v : DEFAULT_MAX_ROWS
}

/** 用隐藏克隆量单行高度（空内容 scrollHeight - 上下 padding），不受多行内容/最小高度干扰 */
const singleLineHeight = (el: HTMLTextAreaElement): number => {
  const cs = window.getComputedStyle(el)
  const pad = (parseFloat(cs.paddingTop) || 0) + (parseFloat(cs.paddingBottom) || 0)
  const probe = document.createElement('textarea')
  probe.setAttribute('aria-hidden', 'true')
  probe.tabIndex = -1
  const s = probe.style
  s.position = 'absolute'
  s.left = '-9999px'
  s.top = '0'
  s.visibility = 'hidden'
  s.boxSizing = 'border-box'
  s.width = cs.width
  s.fontFamily = cs.fontFamily
  s.fontSize = cs.fontSize
  s.fontWeight = cs.fontWeight
  s.lineHeight = cs.lineHeight
  s.letterSpacing = cs.letterSpacing
  s.paddingTop = cs.paddingTop
  s.paddingBottom = cs.paddingBottom
  s.paddingLeft = cs.paddingLeft
  s.paddingRight = cs.paddingRight
  s.borderTopWidth = cs.borderTopWidth
  s.borderBottomWidth = cs.borderBottomWidth
  s.borderStyle = 'solid'
  s.wordBreak = cs.wordBreak
  probe.rows = 1
  probe.value = ''
  document.body.appendChild(probe)
  const single = probe.scrollHeight - pad
  probe.remove()
  return single > 0 ? single : (parseFloat(cs.fontSize) || 14) * 1.4
}

const resize = (el: HTMLTextAreaElement, maxRows: number) => {
  const cs = window.getComputedStyle(el)
  const pad = (parseFloat(cs.paddingTop) || 0) + (parseFloat(cs.paddingBottom) || 0)
  const border = (parseFloat(cs.borderTopWidth) || 0) + (parseFloat(cs.borderBottomWidth) || 0)
  const lineH = singleLineHeight(el)
  const maxH = lineH * maxRows + pad + border
  el.style.height = 'auto'
  const fullH = el.scrollHeight + border
  el.style.height = `${Math.min(fullH, maxH)}px`
  el.style.overflowY = fullH > maxH + 0.5 ? 'auto' : 'hidden'
}

const onInput = (e: Event) => {
  const el = e.target as HTMLTextAreaElement
  resize(el, Number(el.dataset.autosizeRows || DEFAULT_MAX_ROWS))
}

export const vAutosize: Directive<HTMLTextAreaElement, number | undefined> = {
  mounted(el, binding) {
    const maxRows = rowsOf(binding)
    el.dataset.autosizeRows = String(maxRows)
    if (!el.rows) el.rows = 1
    el.addEventListener('input', onInput)
    resize(el, maxRows)
  },
  updated(el, binding) {
    const maxRows = rowsOf(binding)
    el.dataset.autosizeRows = String(maxRows)
    resize(el, maxRows)
  },
  beforeUnmount(el) {
    el.removeEventListener('input', onInput)
  },
}