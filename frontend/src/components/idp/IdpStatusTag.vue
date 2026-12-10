<template>
  <span class="idp-status-tag" :class="cls">{{ label }}</span>
</template>

<script setup lang="ts">
/**
 * IDP 计划状态 Tag（04 文档 §四）：状态↔色映射全局唯一出处。
 *
 * 文字+色双通道（无障碍：不单靠色）；已结束/已作废在列表里另有整行降透明度，
 * 这里只管 Tag 自身。
 */
import { computed } from 'vue'
import type { IdpPlanStatus } from '@/types/idp'

const props = defineProps<{ status: IdpPlanStatus | null | undefined }>()

const STATUS_META: Record<number, { label: string; cls: string }> = {
  0: { label: '待上级填写', cls: 'is-gray' },
  1: { label: '双方填写中', cls: 'is-blue' },
  2: { label: '待合并', cls: 'is-orange' },
  3: { label: '执行中', cls: 'is-green' },
  4: { label: '已结束', cls: 'is-ink' },
  5: { label: '已作废', cls: 'is-red' },
}

const meta = computed(() => (props.status == null ? null : STATUS_META[props.status]))
const label = computed(() => meta.value?.label ?? '—')
const cls = computed(() => meta.value?.cls ?? 'is-gray')
</script>

<style scoped>
.idp-status-tag {
  display: inline-block;
  padding: 1px 10px;
  border-radius: 999px;
  font-size: 12px;
  line-height: 20px;
  white-space: nowrap;
}
.is-gray {
  color: #4e5969;
  background: #f2f3f5;
}
.is-blue {
  color: #1d4ed8;
  background: #eff4ff;
}
.is-orange {
  color: #d25f00;
  background: #fff7e8;
}
.is-green {
  color: #008c1e;
  background: #e8ffea;
}
.is-ink {
  color: #1d2129;
  background: #e5e6eb;
}
.is-red {
  color: #c9252c;
  background: #ffece8;
}
</style>
