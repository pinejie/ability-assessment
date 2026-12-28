<template>
  <!-- 底部导航壳（2027-01 入口重规划，§2.2 M0）：自绘 fixed 底 tab，对齐 PC 独立菜单。
       挂壳页面自留底部 padding（calc(58px + safe-area)）；流程页/详情页不挂壳（保持返回按钮）。 -->
  <nav class="m-tabbar">
    <button
      v-for="t in visibleTabs"
      :key="t.key"
      class="m-tabbar-btn"
      :class="{ 'is-on': current === t.key }"
      :aria-current="current === t.key ? 'page' : undefined"
      @click="go(t.path)"
    >
      <span class="m-tabbar-ico" v-html="t.icon" />
      <span class="m-tabbar-txt">{{ t.label }}</span>
      <span v-if="t.key === 'todo' && todoCount" class="m-tabbar-dot">{{ todoCount > 99 ? '99+' : todoCount }}</span>
    </button>
  </nav>
</template>

<script setup lang="ts">
/**
 * IDP 移动端底部导航壳（2027-01 定稿，原型 prototype/m0-nav.html）：
 * 4 tab——待办（全员，首页）/ 我的（全员）/ 下属（全员，无下属页面内显空态）/ 管理（仅 HR）。
 * 高亮按当前路径推导（tab 页之间 seg 切换走 router.push，URL 语义清晰、深链可落）；
 * 待办角标 = 工作台接口 todos 数（拉失败静默，不打扰页面）。
 * 管理显隐与 PC useHrRole 同判定（系统管理员/维度管理员）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getIdpMyWorkspace } from '@/api/idp'
import { fetchCurrentUser } from '@/api/auth'
import { getToken } from '@/utils/auth'
import { useUserStore } from '@/stores/user'
import { useHrRole } from '@/composables/useHrRole'

const ICO_TODO = '<svg viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 5H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-2"/><rect x="9" y="3" width="6" height="4" rx="1"/><path d="M9 12h6M9 16h4"/></svg>'
const ICO_MINE = '<svg viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="9"/><path d="M15.5 8.5 13 13l-4.5 2.5L11 11z"/></svg>'
const ICO_SUB = '<svg viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="9" cy="8" r="3.2"/><path d="M3.5 19c.6-3 2.8-4.6 5.5-4.6S13.9 16 14.5 19"/><circle cx="17" cy="9.5" r="2.4"/><path d="M15.8 14.6c2.3.2 4.1 1.6 4.7 4.4"/></svg>'
const ICO_ADMIN = '<svg viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 21v-8"/><path d="M12 13c0-3.5-2.7-6-6.5-6C5.5 10.5 8 13 12 13z"/><path d="M12 11c0-3.5 2.7-6 6.5-6C18.5 8.5 16 11 12 11z"/></svg>'

const route = useRoute()
const router = useRouter()
const { isHr } = useHrRole()
const userStore = useUserStore()

onMounted(() => {
  // bare 页没有布局壳的 onMounted，这里以服务端为准刷新身份（与 IdpLayout/MainLayout 同口径）：
  // 缓存里的 admin 是上次登录快照，不刷新会让 HR 的「管理」tab 时有时无
  if (getToken()) {
    fetchCurrentUser()
      .then(info => userStore.refresh(info))
      .catch(() => { /* 失败保持缓存快照，宁可不显示也不要错放行（真实拦截在后端） */ })
  }
})

interface TabItem { key: string; label: string; path: string; icon: string }

const allTabs = computed<TabItem[]>(() => [
  { key: 'todo', label: '待办', path: '/m/idp/todo', icon: ICO_TODO },
  { key: 'mine', label: '我的', path: '/m/idp/my-plans', icon: ICO_MINE },
  { key: 'sub', label: '下属', path: '/m/idp/sub-plans', icon: ICO_SUB },
  { key: 'admin', label: '管理', path: '/m/idp/plans', icon: ICO_ADMIN },
])
const visibleTabs = computed(() => allTabs.value.filter(t => t.key !== 'admin' || isHr.value))

/** 哪个 tab 亮：主页面直达 + 页内二级页（my-reviews/sub-reviews/initiate）归属各自 tab；旧路由也计入 */
const current = computed(() => {
  const p = route.path
  if (p.startsWith('/m/idp/todo') || p === '/m/idp/my') return 'todo'
  if (p.startsWith('/m/idp/my-plans') || p.startsWith('/m/idp/my-plan') || p.startsWith('/m/idp/my-reviews')) return 'mine'
  if (p.startsWith('/m/idp/sub-plans') || p.startsWith('/m/idp/sub-reviews') || p.startsWith('/m/idp/supervisor')) return 'sub'
  if (p.startsWith('/m/idp/plans') || p.startsWith('/m/idp/initiate')) return 'admin'
  return ''
})

const go = (path: string) => {
  if (route.path === path) return
  router.push(path)
}

/** 待办角标：轻量取一次；页面内的操作变化不回写（回到待办 tab 会重拉） */
const todoCount = ref(0)
onMounted(() => {
  getIdpMyWorkspace()
    .then(v => { todoCount.value = v.todos.length })
    .catch(() => { /* 角标失败不拦页面 */ })
})
</script>

<style scoped>
.m-tabbar {
  position: fixed;
  bottom: 0;
  left: 0;
  right: 0;
  z-index: 30;
  display: flex;
  background: var(--color-card, #fff);
  border-top: 1px solid var(--color-border, #e5e6eb);
  padding: 4px 0 calc(4px + env(safe-area-inset-bottom));
}
.m-tabbar-btn {
  position: relative;
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 1px;
  padding: 3px 0;
  border: none;
  background: none;
  font-family: inherit;
  color: var(--color-text-muted, #86909c);
  font-size: 10px;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.m-tabbar-btn.is-on {
  color: var(--color-primary, #2563eb);
  font-weight: 600;
}
.m-tabbar-ico {
  height: 21px;
  line-height: 1;
  opacity: 0.6;
}
.m-tabbar-btn.is-on .m-tabbar-ico {
  opacity: 1;
}
.m-tabbar-dot {
  position: absolute;
  top: 0;
  left: calc(50% + 4px);
  min-width: 15px;
  height: 15px;
  line-height: 15px;
  border-radius: 8px;
  padding: 0 4px;
  background: var(--color-danger, #f53f3f);
  color: #fff;
  font-size: 10px;
  font-weight: 600;
  box-sizing: border-box;
}
</style>
