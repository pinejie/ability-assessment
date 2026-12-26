<template>
  <div class="idp-app-layout">
    <!-- 侧边栏：IDP 独立菜单（与能力测评的 MainLayout 分开） -->
    <aside class="sidebar">
      <div class="sidebar-header">
        <h1 class="logo">IDP系统</h1>
      </div>
      <nav class="sidebar-nav">
        <router-link
          v-for="item in visibleMenuItems"
          :key="item.path"
          :to="item.path"
          class="nav-item"
          :class="{ active: currentPath === item.path }"
        >
          <span class="nav-icon">{{ item.icon }}</span>
          <span class="nav-text">{{ item.title }}</span>
        </router-link>
      </nav>
    </aside>

    <!-- 主内容区 -->
    <main class="main-content">
      <header class="top-bar">
        <div class="breadcrumb">
          <span class="breadcrumb-item">{{ currentPageTitle }}</span>
        </div>
        <div class="user-info">
          <el-dropdown trigger="click" @command="handleUserCommand">
            <span class="user-name">{{ displayName }} <span class="user-caret">▾</span></span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="logout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <!-- IDP 页面按登录人取数（noDimension），不设维度门控；需要维度的面板自行拉取 -->
      <div class="page-content">
        <router-view />
      </div>
    </main>
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 专用外壳（2026-12-19 独立菜单第一步）：
 * IDP 从能力测评菜单里独立出来，用自己的侧栏与标题（「IDP系统」）。
 * 菜单条目集中在 menuItems 一处配置，挂哪些菜单待定，先留空壳。
 */
import { computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { fetchCurrentUser, requestLogout } from '@/api/auth'
import { getToken } from '@/utils/auth'
import { useHrRole } from '@/composables/useHrRole'

interface IdpMenuItem {
  path: string
  title: string
  icon: string
  /** 仅 HR（系统管理员 ∪ 维度管理员）可见（2026-12-22：计划发起） */
  hrOnly?: boolean
}

/** 菜单配置（2026-12-19 用户定）：待办 / 我的计划 / 我的复盘 / 下属的计划 / 下属的复盘（2026-12-22 新增）/ 人才发展（2026-12-23 新增，仅 HR）/ 计划发起（2026-12-22 新增，仅 HR）。 */
const menuItems: IdpMenuItem[] = [
  { path: '/idp/todo', title: '待办', icon: '📝' },
  { path: '/idp/my-plans', title: '我的计划', icon: '🧭' },
  { path: '/idp/my-reviews', title: '我的复盘', icon: '🔁' },
  { path: '/idp/sub-plans', title: '下属的计划', icon: '👥' },
  { path: '/idp/sub-reviews', title: '下属的复盘', icon: '📋' },
  { path: '/idp/plan-initiate', title: '计划发起', icon: '🚀', hrOnly: true },
  { path: '/idp/hr-plans', title: '人才发展', icon: '🌱', hrOnly: true },
]

const { isHr } = useHrRole()
const visibleMenuItems = computed(() => menuItems.filter(i => !i.hrOnly || isHr.value))

const route = useRoute()
const userStore = useUserStore()

onMounted(() => {
  // 以服务端为准刷新身份（与 MainLayout 同口径，角色变更无需重登）
  if (getToken()) {
    fetchCurrentUser()
      .then(info => userStore.refresh(info))
      .catch(() => {
        /* 失败已由拦截器统一处理；这里收掉缓存里的管理员标记，宁可不显示也不要错放行 */
        userStore.downgrade()
      })
  }
})

const displayName = computed(() => userStore.user?.name ?? '未登录')
const currentPath = computed(() => route.path)
const currentPageTitle = computed(() => (route.meta.title as string | undefined) || 'IDP')

/** 顶栏用户下拉菜单命令（同 MainLayout：跳转泛微统一注销） */
const handleUserCommand = async (command: string) => {
  if (command !== 'logout') return
  try {
    const { logoutUrl } = await requestLogout()
    userStore.clear()
    window.location.assign(logoutUrl)
  } catch {
    userStore.clear()
    ElMessage.success('已退出本系统登录')
    window.location.reload()
  }
}
</script>

<style scoped>
.idp-app-layout {
  display: flex;
  height: 100vh;
  background: #F5F7FA;
}

/* 侧边栏（视觉沿用 MainLayout 口径） */
.sidebar {
  width: 240px;
  background: #FFFFFF;
  border-right: 1px solid #E5E6EB;
  display: flex;
  flex-direction: column;
}

.sidebar-header {
  height: 60px;
  display: flex;
  align-items: center;
  padding: 0 24px;
  border-bottom: 1px solid #E5E6EB;
}

.logo {
  font-size: 18px;
  font-weight: 600;
  color: #1D2129;
  letter-spacing: -0.02em;
}

.sidebar-nav {
  flex: 1;
  padding: 10px 12px;
  overflow-y: auto;
}

.nav-item {
  display: flex;
  align-items: center;
  padding: 7px 12px 7px 16px;
  margin-bottom: 1px;
  border-radius: 8px;
  color: #4E5969;
  font-size: 13px;
  text-decoration: none;
  transition: all 0.2s ease;
  cursor: pointer;
}

.nav-item:hover {
  background: #F5F7FA;
  color: #1D2129;
}

.nav-item.active {
  background: #EFF4FF;
  color: #2563EB;
  font-weight: 500;
}

.nav-icon {
  width: 24px;
  margin-right: 12px;
  font-size: 16px;
}

.nav-text {
  font-size: 14px;
}

/* 主内容区 */
.main-content {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

/* 顶部栏 */
.top-bar {
  height: 60px;
  background: #FFFFFF;
  border-bottom: 1px solid #E5E6EB;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 24px;
}

.breadcrumb {
  display: flex;
  align-items: center;
  font-size: 14px;
}

.breadcrumb-item {
  color: #1D2129;
  font-weight: 500;
}

.user-info {
  display: flex;
  align-items: center;
  gap: 16px;
}

.user-name {
  font-size: 14px;
  color: #4E5969;
  cursor: pointer;
  outline: none;
}

.user-caret {
  font-size: 12px;
  color: #86909C;
}

/* 页面内容 */
.page-content {
  flex: 1;
  overflow-y: auto;
  padding: 24px;
  background: #F5F7FA;
}
</style>