<template>
  <div class="idp-placeholder">
    <h2 class="idp-placeholder-title">{{ title }}</h2>
    <p class="idp-placeholder-hint">内容待接入</p>
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 菜单占位页（2026-12-19）：先挂菜单，页面内容后续再做，四页共用。
 * 标题取路由 meta.title（菜单名）。
 */
import { computed } from 'vue'
import { useRoute } from 'vue-router'

const route = useRoute()
const title = computed(() => (route.meta.title as string | undefined) || 'IDP')
</script>

<style scoped>
.idp-placeholder {
  min-height: 60vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
}
.idp-placeholder-title {
  font-size: 20px;
  font-weight: 600;
  color: #1d2129;
  margin: 0;
}
.idp-placeholder-hint {
  font-size: 13px;
  color: #86909c;
  margin: 0;
}
</style>