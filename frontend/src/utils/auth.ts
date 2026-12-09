import type { CurrentUser } from '@/types/auth'
import { DIMENSION_STORAGE_KEY } from './dimensionKey'

const TOKEN_KEY = 'ability-login-v1'
const USER_KEY = 'ability-profile-v1'
const SSO_REDIRECT_TS_KEY = 'ability-sso-ts-v1'
/** 触发跳转后该窗口期内不再自动跳转（防登录失败死循环） */
const LOOP_GUARD_MS = 10000

export const getToken = (): string | null => localStorage.getItem(TOKEN_KEY)

/**
 * 登录态是否失效：token 缺失、无法解析或 exp 已过。
 * 供路由守卫使用，把过期 token 视同未登录，避免「页面可打开但接口 401」的闪烁。
 * 仅读 payload 的过期时间，不做签名校验（权威校验始终在服务端）。
 */
export const isAuthExpired = (): boolean => {
  const token = getToken()
  if (!token) return true
  const parts = token.split('.')
  if (parts.length !== 3) return true
  try {
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/')
    const padded = base64 + '='.repeat((4 - (base64.length % 4)) % 4)
    const { exp } = JSON.parse(atob(padded)) as { exp?: number }
    return typeof exp !== 'number' || exp * 1000 <= Date.now()
  } catch {
    return true
  }
}

export const setToken = (token: string): void => {
  localStorage.setItem(TOKEN_KEY, token)
}

export const getStoredUser = (): CurrentUser | null => {
  const raw = localStorage.getItem(USER_KEY)
  if (!raw) return null
  try {
    return JSON.parse(raw) as CurrentUser
  } catch {
    return null
  }
}

export const setStoredUser = (user: CurrentUser): void => {
  localStorage.setItem(USER_KEY, JSON.stringify(user))
}

export const clearAuth = (): void => {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

/**
 * 整页跳转到后端发起 SSO 登录（GET /auth/sso/login → 302 到该维度配置的认证中心）。
 * 走页面导航而非 axios：后端 302 需要浏览器跟随。
 *
 * @param from  登录完成后要回跳的站内路径（默认当前地址）
 * @param force 用户手动重试时跳过循环保护
 * @returns 是否已触发跳转；false 表示被循环保护拦截（调用方应展示错误页而非白屏）
 */
export const redirectToSsoLogin = (from?: string, force = false): boolean => {
  // 回调页/错误页自身处理结果，不在这里再跳
  if (isSsoCallbackPath()) return false
  const last = Number(sessionStorage.getItem(SSO_REDIRECT_TS_KEY) || '0')
  if (!force && Date.now() - last < LOOP_GUARD_MS) return false
  sessionStorage.setItem(SSO_REDIRECT_TS_KEY, String(Date.now()))
  const rawFrom = from ?? window.location.pathname + window.location.search
  const target = encodeURIComponent(stripEntryToken(rawFrom))
  const dimensionId = ssoDimensionId()
  // 维度号必须带上：不带的话后端会落到「排序最靠前的启用维度」（目前是泛微），
  // 从三方门户进来的人会拿着泛微的配置去登，必失败。
  // 旧链接（泛微门户里挂的菜单）本来就没有维度号，那种情况仍然不带，行为不变。
  const p = dimensionId == null ? '' : `&p=${dimensionId}`
  // 入口一次性凭证要单独交给后端 `/auth/sso/login?…&token=T`，不能只留在 from 里：
  // 后端凭它往 authorize 上透传，少了对方就认不出人（后端 AuthController#login 收这个参数）
  const token = entryToken(from)
  const t = token ? `&token=${encodeURIComponent(token)}` : ''
  // 入口链接带 s=alt 时一并透传：备用登录（集团泛微）与主套（本维度自己的
  // 认证中心）走不同的 client_id / 密钥，缺了 s 后端只会用主套去换备用票，必失败
  const s = ssoVariant()
  const sv = s ? `&s=${s}` : ''
  window.location.assign(
    `${import.meta.env.VITE_API_BASE_URL}/auth/sso/login?from=${target}${p}${t}${sv}`,
  )
  return true
}

/** 入口一次性凭证的参数名（易捷宝 2.0 钉钉菜单，见 docs/21-…对接说明 §6） */
const ENTRY_TOKEN_PARAM = 'token'

/**
 * 入口链接带来的一次性凭证（易捷宝 2.0，60 秒有效）。
 *
 * 钉钉菜单直接指向前端页面（`/my-assess-tasks?bare=1&p=8&token=T`），
 * 而真正发起登录的是 `redirectToSsoLogin` —— 不把它转交给后端，后端的 authorize
 * 就没有 token 可透传，对方认不出「当前点菜单的是谁」，会 302 到它自己的登录页：
 * 用户明明在钉钉里登着，却要再登一次。不报错，所以最容易漏。
 *
 * 优先认当前地址；`from` 是显式传入的路径时也认（站内别处调用可能把整条带 token 的路径传进来）。
 */
const entryToken = (from?: string): string | null => {
  const own = new URLSearchParams(window.location.search).get(ENTRY_TOKEN_PARAM)
  if (own) return own
  if (!from) return null
  const q = from.indexOf('?')
  if (q < 0) return null
  return new URLSearchParams(from.slice(q + 1)).get(ENTRY_TOKEN_PARAM)
}

/**
 * 回跳地址去掉一次性凭证。
 *
 * 登录完成时这个 60 秒凭证早已过期，页面也不读它；留在地址里只会进浏览器历史与
 * Referer —— 本项目刚因 Referer 带裸 IP 被入口 WAF 拦过，不往 URL 里留无用凭证。
 */
const stripEntryToken = (path: string): string => {
  const q = path.indexOf('?')
  if (q < 0) return path
  const hashAt = path.indexOf('#', q)
  const search = path.slice(q + 1, hashAt < 0 ? undefined : hashAt)
  const params = new URLSearchParams(search)
  if (!params.has(ENTRY_TOKEN_PARAM)) return path
  params.delete(ENTRY_TOKEN_PARAM)
  const qs = params.toString()
  const hash = hashAt < 0 ? '' : path.slice(hashAt)
  return path.slice(0, q) + (qs ? `?${qs}` : '') + hash
}

/** 本次浏览器会话内「登录用的是哪个维度」。关标签页即忘，不跨会话污染 */
const SSO_DIMENSION_SESSION_KEY = 'ability-sso-dimension-id'

/**
 * 本次登录该用哪个维度号。
 *
 * 两种来源按优先级：
 *   1. 当前地址带 `?p=` —— 消息链接、门户菜单里就是带号的完整地址，最权威
 *   2. 本会话内之前已经发起过登录（重登/换页）—— 记在 sessionStorage
 *   都没有则返回 undefined，调用方不传 p，由后端用默认维度（旧链接的行为）。
 *
 * <p><b>为什么不再读 localStorage（2026-12-03）</b>：localStorage 跨会话存活，
 * 用户上次从泛微登过、这次从易捷宝入口进来，链接上没带 p 的话就会拿着上次
 * 的维度号去跳泛微的认证中心 —— 「换了个入口，单点还是老系统」的根因。
 * SSO 选配置和用户当前看哪个租户的数据是两回事：前者只跟「这次从哪儿进来」走，
 * 后者才需要跨刷新记住（由 dimension store / X-Dimension-Id 继续用 localStorage）。</p>
 *
 * 地址上带了 p 就顺手写进两处存储：sessionStorage 供本会话内后续重登沿用，
 * localStorage 写的是数据维度上下文 —— 让登录后各类请求的 X-Dimension-Id 与
 * 本次登录属于同一套配置，否则会出现「用维度 7 登进来、读的却是维度 3 的数据」。
 */
export const ssoDimensionId = (): number | undefined => {
  const fromQuery = new URLSearchParams(window.location.search).get('p')
  if (fromQuery && /^\d+$/.test(fromQuery)) {
    const id = Number(fromQuery)
    sessionStorage.setItem(SSO_DIMENSION_SESSION_KEY, String(id))
    localStorage.setItem(DIMENSION_STORAGE_KEY, String(id))
    return id
  }
  const stored = sessionStorage.getItem(SSO_DIMENSION_SESSION_KEY)
  return stored && /^\d+$/.test(stored) ? Number(stored) : undefined
}

/**
 * 本次登录该用哪套 SSO 配置（登录套别）。
 *
 * 只有入口链接显式带 `s=alt` 才返回 "alt"（备用登录，如集团泛微）；
 * 其它任何值（没有 s、写错值）都返回 undefined = 主套，与后端
 * SsoVariant.isAlt 的口径一致 —— 备用只有一个合法值，不猜。
 *
 * 与维度号同源同优先级：地址上的最权威；本会话内之前发起过备用登录
 * （重登/换页）时沿用 sessionStorage 里记的。备用登录是入口属性，
 * 不写 localStorage —— 换了入口就跟着换，不跨会话污染。
 */
const SSO_VARIANT_SESSION_KEY = 'ability-sso-variant'

export const ssoVariant = (): string | undefined => {
  const fromQuery = new URLSearchParams(window.location.search).get('s')
  if (fromQuery && fromQuery.toLowerCase() === 'alt') {
    sessionStorage.setItem(SSO_VARIANT_SESSION_KEY, 'alt')
    return 'alt'
  }
  const stored = sessionStorage.getItem(SSO_VARIANT_SESSION_KEY)
  return stored === 'alt' ? 'alt' : undefined
}

/** 当前是否停在 SSO 回调页（含 /sso/callback/3 这类带维度号的路径） */
export const isSsoCallbackPath = (): boolean =>
  window.location.pathname.startsWith('/sso/callback') || window.location.pathname === '/sso/error'

/**
 * 从回调地址里取维度号。
 *
 * 三种来源按优先级：
 *   1. 路径带（/sso/callback/3）—— 新链接推荐形态
 *   2. query 带（/sso/callback?p=3）—— 认证中心若不允许回调路径带尾段时的退路
 *   3. 都没有 —— 返回 undefined，交给后端用默认维度，保证旧链接不断
 *
 * @param pathname 当前路径名
 * @param search   当前 query 串
 */
export const resolveDimensionId = (pathname: string, search: string): number | undefined => {
  const fromPath = /^\/sso\/callback\/(\d+)/.exec(pathname)
  if (fromPath) return Number(fromPath[1])
  const fromQuery = new URLSearchParams(search).get('p')
  if (fromQuery && /^\d+$/.test(fromQuery)) return Number(fromQuery)
  return undefined
}
