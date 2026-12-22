<template>
  <div class="idp-page">
    <IdpPlanDetailBody
      v-if="planId"
      :plan-id="planId"
      :mask-self="maskSelf"
      :bare="bare"
      show-back
      :initial-tab="initialTab"
      @back="router.back()"
      @tab-change="onTabChange"
    />
  </div>
</template>

<script setup lang="ts">
/**
 * P2 计划详情（F7）路由页（2026-12-19 改壳）：内容本体抽到 IdpPlanDetailBody——
 * 独立详情页（本页，带返回、tab 同步 ?tab=）与「我的计划」菜单页共用一份。
 */
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import IdpPlanDetailBody from '@/components/idp/IdpPlanDetailBody.vue'

// 2026-12-19 用户定：默认 tab = 发展计划，顺序 发展计划 → 进度监控 → 复盘记录
const DETAIL_TABS = ['plan', 'logs', 'reviews']
const DEFAULT_TAB = 'plan'

const route = useRoute()
const router = useRouter()

const planId = computed(() => Number(route.params.id))
// 脱敏口径（2026-12-15）：「我的发展」链路进来 → 本人视角责任人脱敏；
// 菜单「人才发展」直接进 → 本人看真名。入口信号 2026-12-18 起用显式 ?maskSelf=1
const maskSelf = computed(() => route.query.maskSelf === '1' || route.query.bare === '1')
// 免菜单信号（2026-12-19）：「我的发展」个人链路带 ?bare=1 进来，页内一切跳转原样带回
const bare = computed(() => route.query.bare === '1')
// tab 记忆：初始读 ?tab=，切换时 replace 回写——返回时落在离开前的 tab
const initialTab = computed(() =>
  DETAIL_TABS.includes(String(route.query.tab)) ? String(route.query.tab) : DEFAULT_TAB,
)

const onTabChange = (tab: string) => {
  if (String(route.query.tab) !== tab) {
    router.replace({ query: { ...route.query, tab } })
  }
}
</script>

<style scoped>
/* 2026-12-19 左右缩进与「待办」首页一致：铺满内容区，不再居中限宽 */
.idp-page {
  width: 100%;
}
</style>