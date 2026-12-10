<template>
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
</template>

<script setup lang="ts">
/**
 * IDP 生命周期时间线（04 文档 §四 LifecycleTimeline）：uf_idp_log 竖排。
 * 动作名 + 操作人 + 时间 + 可见摘要；actorId=0 显示「系统」（定时任务占位）。
 */
import type { IdpLogRow } from '@/types/idp'

defineProps<{ logs: IdpLogRow[] | null | undefined }>()

const fmtTime = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')
</script>

<style scoped>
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
