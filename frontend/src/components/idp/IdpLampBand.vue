<template>
  <span
    class="idp-lamp"
    :class="[`is-${size}`]"
    role="img"
    :aria-label="ariaLabel"
  >
    <i
      v-for="(lamp, i) in lamps"
      :key="i"
      class="idp-lamp-dot"
      :class="[lamp.state, { 'is-current': i === current && pulsing }]"
      :title="lamp.title"
    />
    <span v-if="endBadge" class="idp-lamp-badge">{{ endBadge }}</span>
  </span>
</template>

<script setup lang="ts">
/**
 * IDP 状态机灯带（04 文档 §四 IdpLampBand）：5 灯位 = 状态机 5 态。
 *
 * 大/中/迷你三尺寸；当前灯呼吸（prefers-reduced-motion 下常亮不闪）；
 * 已结束带 end_type 徽标（周期到/提前完成/手动/离职）。
 */
import { computed } from 'vue'
import type { IdpEndType, IdpPlanStatus } from '@/types/idp'

const props = withDefaults(
  defineProps<{
    status: IdpPlanStatus | null | undefined
    /** 大=详情头 中=卡片 迷你=表格内 */
    size?: 'lg' | 'md' | 'mini'
    endType?: IdpEndType | null
  }>(),
  { size: 'md', endType: null },
)

const STAGES: { title: string }[] = [
  { title: '待上级填写' },
  { title: '双方填写中' },
  { title: '待合并' },
  { title: '执行中' },
  { title: '已结束' },
]

/** 状态→点亮几个灯（作废态=全灭红边） */
const litCount = computed(() => {
  if (props.status == null) return 0
  // 0待填/1填写/2待合并/3执行 → 点 1~4；4结束 → 5；5作废 → 0
  return Math.min(5, Math.max(0, props.status + 1))
})

const current = computed(() => (props.status == null ? -1 : Math.min(4, props.status)))

const lamps = computed(() =>
  STAGES.map((s, i) => ({
    title: s.title,
    state: props.status === 5 ? 'is-void' : i < litCount.value ? 'is-lit' : 'is-off',
  })),
)

const pulsing = computed(() => props.status != null && props.status >= 0 && props.status <= 3)

const endBadge = computed(() => {
  if (props.status !== 4 || !props.endType) return ''
  return ({ 1: '周期到', 2: '提前完成', 3: '手动', 4: '离职终止' })[props.endType] ?? ''
})

const ariaLabel = computed(() => {
  if (props.status === 5) return '当前状态：已作废'
  const stage = current.value >= 0 ? STAGES[current.value].title : '未知'
  return `当前阶段：${stage}（第 ${current.value + 1} 阶段，共 5 阶段）`
})
</script>

<style scoped>
.idp-lamp {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.idp-lamp-dot {
  display: inline-block;
  border-radius: 50%;
  border: 1px solid var(--color-border, #e5e6eb);
  background: transparent;
}
.is-lg .idp-lamp-dot {
  width: 14px;
  height: 14px;
}
.is-md .idp-lamp-dot {
  width: 10px;
  height: 10px;
}
.is-mini .idp-lamp-dot {
  width: 7px;
  height: 7px;
}
.is-lit {
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
}
.is-off {
  background: transparent;
}
.is-void {
  background: var(--color-danger, #f53f3f);
  border-color: var(--color-danger, #f53f3f);
  opacity: 0.55;
}
.is-current.is-lit {
  animation: idp-lamp-breathe 2s ease-in-out infinite;
}
.idp-lamp-badge {
  margin-left: 6px;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
@keyframes idp-lamp-breathe {
  0%,
  100% {
    box-shadow: 0 0 0 0 rgba(37, 99, 235, 0.35);
  }
  50% {
    box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.18);
  }
}
@media (prefers-reduced-motion: reduce) {
  .is-current.is-lit {
    animation: none;
  }
}
</style>
