<template>
  <div class="idp-progress">
    <!-- 图形进度条：发起 → 双方填写 → 合并生效 → 执行跟踪 → 计划结束 -->
    <ol class="idp-progress-track">
      <li
        v-for="(node, i) in nodes"
        :key="node.key"
        class="idp-pg-node"
        :class="[`is-${node.state}`, { 'is-current': node.state === 'current', 'is-first': i === 0 }]"
      >
        <div class="idp-pg-head">
          <span class="idp-pg-dot" aria-hidden="true">
            <svg v-if="node.state === 'done'" viewBox="0 0 16 16" width="9" height="9" aria-hidden="true">
              <path
                d="M3 8.5 6.5 12 13 4.5"
                fill="none"
                stroke="currentColor"
                stroke-width="2.2"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </span>
          <span
            v-if="i < nodes.length - 1"
            class="idp-pg-line"
            :class="{ 'is-done': node.state === 'done' }"
            aria-hidden="true"
          />
        </div>
        <div class="idp-pg-label">{{ node.label }}</div>
        <div class="idp-pg-time">{{ node.time || (node.state === 'current' ? '进行中' : '') }}</div>
      </li>
    </ol>
    <p v-if="cancelled" class="idp-pg-cancel">该计划已作废，进度停在「{{ currentNodeLabel }}」。</p>

    <!-- 完整流水记录（原时间线内容保留） -->
    <h4 class="idp-progress-sub">全部动态</h4>
    <ol class="idp-timeline">
      <li v-for="log in logs" :key="log.id" class="idp-tl-item">
        <span class="idp-tl-dot" aria-hidden="true" />
        <div class="idp-tl-body">
          <div class="idp-tl-head">
            <b class="idp-tl-action">{{ log.action }}</b>
            <span class="idp-tl-actor">{{ log.actorName || '系统' }}</span>
            <time class="idp-tl-time">{{ fmtTime(log.createTime) }}</time>
          </div>
          <p v-if="log.detail" class="idp-tl-detail">{{ log.detail }}</p>
        </div>
      </li>
      <li v-if="!logs?.length" class="idp-tl-empty">暂无记录</li>
    </ol>
  </div>
</template>

<script setup lang="ts">
/**
 * 进度监控（F7 改版）：图形进度条 + 完整动态流水。
 * 进度条 5 节点按计划状态推算当前位置；各节点时间取 uf_idp_log 中该阶段首次发生记录。
 * 作废计划：进度条仍完整展示（走到哪一步停在哪），红点置尾。
 */
import { computed } from 'vue'
import type { IdpLogRow } from '@/types/idp'

const props = defineProps<{
  logs: IdpLogRow[] | null | undefined
  status: number
}>()

type NodeState = 'done' | 'current' | 'todo' | 'cancelled'
interface Node {
  key: string
  label: string
  state: NodeState
  time: string
}

/** 日志动作 → 节点归属（取该动作首次出现时间） */
const ACTION_AT: Record<string, string[]> = {
  start: ['发起'],
  fill: ['提交第一部分', '提交草稿', '待合并', '撤回草稿'],
  merge: ['合并', '驳回'],
  track: ['催办', '区间复盘', '责任人评价'],
  end: ['计划结束', '手动提前结束'],
}

/** 状态（IdpPlanServiceImpl）：0 草稿 1 双方填写 2 待合并 3 执行中 4 已结束 5 已作废 */
const CURRENT_IDX: Record<number, number> = {
  0: 1,
  1: 1,
  2: 2,
  3: 3,
  4: 4,
}

const cancelled = computed(() => props.status === 5)

const fmtTime = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')

/** 某节点首次发生时间（logs 按写入顺序，倒着找最早的） */
const firstAt = (keys: string[]) => {
  if (!props.logs?.length) return ''
  for (const log of props.logs) {
    if (keys.includes(log.action)) return fmtTime(log.createTime)
  }
  return ''
}

const nodes = computed<Node[]>(() => {
  const labels = ['发起', '双方填写', '合并生效', '执行跟踪', '计划结束']
  const currentIdx = CURRENT_IDX[props.status] ?? 1
  return labels.map((label, i) => {
    const keys = ACTION_AT[['start', 'fill', 'merge', 'track', 'end'][i]] ?? []
    let state: NodeState
    if (cancelled.value) {
      // 作废：已发生时间的节点标 done，之后全部 cancelled（红）
      state = keys.length && firstAt(keys) ? 'done' : 'cancelled'
      if (i > 0 && state === 'done' && !firstAt(keys)) state = 'cancelled'
    } else {
      state = i < currentIdx ? 'done' : i === currentIdx ? 'current' : 'todo'
    }
    return { key: label, label, state, time: firstAt(keys) }
  })
})

/** 作废时给说明文案用的「停在哪一步」 */
const currentNodeLabel = computed(() => {
  const last = [...nodes.value].reverse().find((n) => n.state === 'done')
  return last?.label ?? '发起'
})
</script>

<style scoped>
.idp-progress {
  padding: 4px 0 0;
}
/* —— 图形进度条 —— */
.idp-progress-track {
  list-style: none;
  display: flex;
  margin: 0 0 4px;
  padding: 8px 0 18px;
}
.idp-pg-node {
  flex: 1;
  min-width: 0;
  position: relative;
  text-align: center;
}
.idp-pg-head {
  position: relative;
  height: 22px;
}
.idp-pg-dot {
  position: relative;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #fff;
  border: 2px solid var(--color-border, #e5e6eb);
  color: #fff;
  box-sizing: border-box;
}
.is-done .idp-pg-dot {
  background: var(--color-success, #00b42a);
  border-color: var(--color-success, #00b42a);
}
.is-current .idp-pg-dot {
  border-color: var(--color-primary, #2563eb);
  box-shadow: 0 0 0 4px var(--color-primary-light, #eff4ff);
}
.is-current .idp-pg-dot::after {
  content: '';
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--color-primary, #2563eb);
}
.is-cancelled .idp-pg-dot {
  border-color: var(--color-danger-light, #f7ced6);
  background: var(--color-danger-light, #f7ced6);
}
/* 连接线：节点间贯穿 */
.idp-pg-line {
  position: absolute;
  left: calc(50% + 14px);
  right: calc(-50% + 14px);
  top: 50%;
  height: 2px;
  transform: translateY(-50%);
  background: var(--color-border, #e5e6eb);
}
.idp-pg-line.is-done {
  background: var(--color-success, #00b42a);
}
.idp-pg-label {
  margin-top: 8px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.is-done .idp-pg-label,
.is-current .idp-pg-label {
  color: var(--color-text, #1d2129);
  font-weight: 500;
}
.is-current .idp-pg-label {
  color: var(--color-primary, #2563eb);
}
.is-cancelled .idp-pg-label {
  color: var(--color-text-muted, #86909c);
}
.idp-pg-time {
  margin-top: 3px;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  font-variant-numeric: tabular-nums;
  min-height: 16px;
}
.is-current .idp-pg-time {
  color: var(--color-primary, #2563eb);
}
.idp-pg-cancel {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--color-danger, #f53f3f);
}
/* —— 流水记录（沿用原时间线样式） —— */
.idp-progress-sub {
  font-size: 14px;
  font-weight: 500;
  margin: 10px 0 10px;
  color: var(--color-text, #1d2129);
}
.idp-timeline {
  list-style: none;
  margin: 0;
  padding: 0;
}
.idp-tl-item {
  position: relative;
  padding: 0 0 16px 22px;
}
.idp-tl-item::before {
  content: '';
  position: absolute;
  left: 5px;
  top: 12px;
  bottom: 0;
  width: 1px;
  background: var(--color-border, #e5e6eb);
}
.idp-tl-item:last-child::before {
  display: none;
}
.idp-tl-dot {
  position: absolute;
  left: 0;
  top: 6px;
  width: 11px;
  height: 11px;
  border-radius: 50%;
  background: var(--color-primary, #2563eb);
  box-shadow: 0 0 0 3px var(--color-primary-light, #eff4ff);
}
.idp-tl-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}
.idp-tl-action {
  font-size: 14px;
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-tl-actor {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-tl-time {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  font-variant-numeric: tabular-nums;
}
.idp-tl-detail {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: pre-wrap;
  word-break: break-word;
}
.idp-tl-empty {
  font-size: 13px;
  color: var(--color-text-muted, #86909c);
  padding: 8px 0;
}
</style>
