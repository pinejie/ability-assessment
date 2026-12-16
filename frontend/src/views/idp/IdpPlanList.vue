<template>
  <IdpHrPanel v-if="isHr" />
  <div v-else class="idp-list-redirect" />
</template>

<script setup lang="ts">
/**
 * /idp/plans（2026-12-19 改为壳）：人才发展列表本体抽到 IdpHrPanel——
 * 「我的发展」页顶横向面板与路由页共用一套（/idp/plans 保留为推送通知、
 * 历史链接与详情页「重新发起/删除」回跳的落点）。
 * 非 HR 直接访问 /idp/plans 的人才发展管理面板会被后端接口拦（requireHr），
 * 这条入口 2026-12-18 起已由「我的发展」承接，这里直接送回那里。
 */
import { watch } from 'vue'
import { useRouter } from 'vue-router'
import IdpHrPanel from '@/views/idp/IdpHrPanel.vue'
import { useHrRole } from '@/composables/useHrRole'

const router = useRouter()
const { isHr, hrResolved } = useHrRole()

// isHr 判定要等授权名单回来（维度管理员不是 admin 标记）：名单没回来前 isHr=false
// 不算数（否则维度管理员进页 ~500ms 内就被误踢回「我的发展」），到手后原地等，
// 非 HR 到手后送回「我的发展」（?relaunch= 等参数一并丢弃——那是 HR 流程参数）
watch([isHr, hrResolved], ([hr, resolved]) => {
  if (resolved && !hr) router.replace('/idp/my')
}, { immediate: true })
</script>
