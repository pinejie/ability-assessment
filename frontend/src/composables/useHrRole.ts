import { computed, onMounted, ref } from 'vue'
import { getToken } from '@/utils/auth'
import { listAuthorizedDimensions } from '@/api/assessDimension'
import { useUserStore } from '@/stores/user'

/**
 * HR 身份判定（2026-12-19 从布局抽成公共件）：系统管理员走 /auth/me 刷新后的
 * admin 标记；维度管理员改用「维度授权人员名单含本人」判定
 * （/assess-dimensions/authorized 的 persons 只给 id 不给名字，普通授权人判不出）。
 * 「人才发展」面板（/idp/my 页内）、侧栏菜单与 /idp/plans 壳页都用同一口径。
 */
export function useHrRole() {
  const userStore = useUserStore()
  const authorizedDims = ref<Awaited<ReturnType<typeof listAuthorizedDimensions>>>([])
  /** 判定依据是否已就绪：名单回来（或失败）即就绪；就绪前的 isHr=false 不算数 */
  const hrResolved = ref(false)

  const isHr = computed(() => {
    if (userStore.isAdmin) return true
    const uid = userStore.user?.resourceId
    return !!uid && authorizedDims.value.some(
      d => (d.persons ?? []).some(p => p.id === uid),
    )
  })

  onMounted(() => {
    // 失败按非管理员处理（与布局原逻辑一致：宁可不显示也不要错放行）
    if (getToken()) {
      listAuthorizedDimensions()
        .then(dims => { authorizedDims.value = dims })
        .catch(() => { /* 保持空，按非 HR */ })
        .finally(() => { hrResolved.value = true })
    } else {
      hrResolved.value = true
    }
  })

  return { isHr, hrResolved }
}
