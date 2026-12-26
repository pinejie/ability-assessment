<template>
  <div class="idp-hr-plans-page">
    <!-- 顶部：标题（与「我的计划/我的复盘」页同款） -->
    <div class="idp-hr-plans-head">
      <h2 class="idp-hr-plans-title">人才发展</h2>
    </div>

    <!-- 非 HR：无权限提示（菜单仅 HR 可见；直接敲地址进来给空态，与「计划发起」同口径） -->
    <el-empty v-if="hrResolved && !isHr" description="只有 HR/管理员可以查看人才发展计划" />
    <div v-else-if="!hrResolved" class="idp-hr-plans-loading">加载中…</div>
    <!-- HR：人才发展列表本体（与 /idp/plans 同一份 IdpHrPanel） -->
    <IdpHrPanel v-else />
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 独立菜单「人才发展」页（2026-12-23 用户定）：
 * 内容 = /idp/plans 的人才发展管理列表（同一份 IdpHrPanel：全部计划/回收站、维度切换、
 * 发起计划、筛选、表格与全部 HR 操作）。菜单仅 HR 可见，直接访问非 HR 给无权限空态。
 * 等 HR 判定就绪（授权名单回来）再挂面板，避免非 HR 先发一轮 403 请求。
 */
import IdpHrPanel from '@/views/idp/IdpHrPanel.vue'
import { useHrRole } from '@/composables/useHrRole'

const { isHr, hrResolved } = useHrRole()
</script>

<style scoped>
/* 内容铺满内容区（不留居中限宽）：外层 IdpLayout 已有统一页边距 */
.idp-hr-plans-page {
  width: 100%;
}
/* 独立菜单页内铺满内容区（与「计划发起」等页同宽口径），不沿用 IdpHrPanel 自带的 1280 限宽 */
.idp-hr-plans-page :deep(.idp-page) {
  max-width: none;
}
.idp-hr-plans-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}
.idp-hr-plans-title {
  font-size: 20px;
  font-weight: 600;
  color: #1d2129;
  margin: 0;
}
.idp-hr-plans-loading {
  text-align: center;
  color: #86909c;
  padding: 48px 0;
  font-size: 14px;
}
</style>