import type { CurrentUser } from '@/types/auth'
import { DIMENSION_STORAGE_KEY } from './dimensionKey'

const TOKEN_KEY = 'ability-login-v1'
const USER_KEY = 'ability-profile-v1'
const SSO_REDIRECT_TS_KEY = 'ability-sso-ts-v1'
/** 触发跳转后该窗口期内不再自动跳转（防登录失败死循环） */
const LOOP_GUARD_MS = 10000
/**
 * 「刚用泛微当前会话核对过身份」的一次性标记：回调登录成功时打上，
 * 下一次整页加载的冷启动核对<b>消费掉</b>（读后即删）。
 *
 * <p><b>为什么做成一次性</b>：回调 → 整页跳转 → 冷启动这条链必须靠它放行，
 * 否则登录回来又核对一遍成环。但它不能长期留存 —— A 登录后标签页一直开着，
 * B 接手同一个标签页点 OA 菜单时本该核对，旧标记若还在就把串号放行了。
 * 读后即删让标记只存在于「刚核对完」到「下一次冷启动」之间，两个方向都堵住。</p>
 */
const JUST_AUTHED_KEY = 'ability-just-authed-v1'

/**
 * 本页加载周期内是否已处理过冷启动身份核对（模块级变量：整页加载才重置）。
 *
 * <p>路由守卫在 SPA 内部每次导航都会跑，而核对必须<b>只做一次</b>：放行标记是
 * 一次性消费的，若 SPA 导航也来消费，导航一次消费一次，第二次起就又该核对了 ——
 * 用户每切一个页面都被整页弹去 SSO 再回来，填了一半的表单直接丢。所以核对只认
 * 「本页第一次守卫」，SPA 后续导航一律不再过问。</p>
 */
let identityRecheckHandled = false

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
 * 本机身份是否可能在泛微侧发生过切换 —— 是则本地 JWT 不可信。
 *
 * <p>判定依据「本标签页的会话记忆」：泛微认证中心在同一浏览器里换号后（A 退出、
 * B 登录），本地测评 JWT 依然有效且属于 A，服务端无从分辨。唯一可靠的核对时机是
 * 整页加载（SPA 冷启动）：此时浏览器带着泛微的会话去走一遍静默 SSO，兑换出
 * <b>当前</b>泛微登录者的工号，覆盖本地旧身份。</p>
 *
 * <p>用 sessionStorage 而非 localStorage：<b>每个标签页独立</b>，新开标签页没有
 * 「刚核对过」的标记，仍会核对一次（正确）；本页内 router 跳转不重新加载页面，
 * 由 {@link recheckIdentityViaSso} 的「每页一次」保证不会反复核对。</p>
 */
const justAuthedFresh = (): boolean => sessionStorage.getItem(JUST_AUTHED_KEY) === '1'

/** 消费一次性放行标记：读后即删，下一次整页加载就不再有这个标记 */
const consumeJustAuthed = (): void => {
  sessionStorage.removeItem(JUST_AUTHED_KEY)
}

/** 回调登录成功后打标记：下一次整页加载（本页冷启动守卫）消费它，放行一次 */
export const markJustAuthed = (): void => {
  sessionStorage.setItem(JUST_AUTHED_KEY, '1')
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

/**
 * SSO 跳转成功落地后清掉循环保护时间戳。
 *
 * <p>{@link redirectToSsoLogin} 只写不清：10 秒窗口本意只拦「跳转失败后反复重试」
 * 的死循环，但回调登录成功后时间戳仍留在 sessionStorage —— 期间第二次整页加载
 * （连切维度、快速 F5）静默核对身份时跳不出去，按 fail-closed 落「登录状态异常」
 * 错误页。连切两个维度对比数据正好撞进这个窗口，天天误报。</p>
 *
 * <p>成功核对 = 本次 SSO 往返已闭环，窗口到此为止；保护只对真的连续失败生效。
 * 只在成功时清：回调失败说明可能真是失败循环，窗口要继续拦。</p>
 */
export const clearSsoRedirectTs = (): void => {
  sessionStorage.removeItem(SSO_REDIRECT_TS_KEY)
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

/**
 * 冷启动身份核对：本地有 JWT 但本次页面加载还没核对过身份时，整页重走一遍 SSO。
 *
 * <p><b>解决什么</b>：同一浏览器里泛微换了账号（A 退出、B 登录）后，本地 JWT
 * 仍是 A 的且未过期，路由守卫「有 token 就放行」会让 B 全程以 A 的身份操作系统。
 * 本地 token 无法自证「它属于泛微当前登录的那个人」，唯一可信的核对是拿泛微
 * 当前会话重新兑换一次。</p>
 *
 * <p><b>为什么静默</b>：泛微已登录时 authorize 直接出票回来，用户只看到两次
 * 重定向（约 1 秒），不弹登录页；核对完兑换出的是<b>当前</b>泛微登录者，覆盖
 * 本地旧身份。泛微已退出（换号后还没重登、或收藏夹直开）则如实弹泛微登录页 ——
 * 这是把「用谁的身份」的决定权交还给泛微。</p>
 *
 * <p><b>防环（两层）</b>：① 每页加载只核对一次（模块级标记，SPA 内部导航不再
 * 触发）；② 回调登录成功打的一次性标记供回调后的那次冷启动消费（读后即删），
 * 之后再次刷新就核对 —— 正确，因为那又是一次「本机身份可能变过」的新加载。
 * 循环保护（{@link redirectToSsoLogin} 的 10 秒窗口）兜底出票失败的情形。</p>
 *
 * <p><b>被循环保护拦下时宁可错报（fail-closed）</b>：跳转被 10 秒窗口拦下说明
 * 本次加载核对不成，此时放行等于让「A 最后一次跳转后 10 秒内接手的 B」带着
 * A 的旧身份静默进场 —— 正是要防的串号本身。所以返回 blocked 让守卫落错误页
 * （手动「重新登录」会跳过保护），代价只是 10 秒内连按两次 F5 的罕见场景多见
 * 一次错误页。安全核对失败必须封闭，不能放行未核对的旧身份。</p>
 *
 * <p><b>换号残留的清理放在回调处</b>而非这里：核对发起时还不知道新身份是谁 ——
 * 同一个人刷新页面不该丢掉手动选过的租户。回调拿到登录结果后按「新旧身份是否
 * 同一人」精确清理（见 SsoCallback.vue）。</p>
 *
 * @returns jumped = 已触发整页跳转（守卫应中断导航）；blocked = 跳转被循环保护
 *          拦下、核对不成（守卫应落错误页，不放行旧身份）；ok = 无需核对或已放行
 */
export const recheckIdentityViaSso = (): 'jumped' | 'blocked' | 'ok' => {
  if (identityRecheckHandled) {
    return 'ok'
  }
  identityRecheckHandled = true
  if (justAuthedFresh()) {
    // 回调登录回来的那次冷启动：标记刚打上（登录 = 刚核对过），消费掉直接放行
    consumeJustAuthed()
    return 'ok'
  }
  if (getToken()) {
    // 本地有 token 但本页加载还没核对过 —— 走静默 SSO 兑换当前泛微身份
    return redirectToSsoLogin() ? 'jumped' : 'blocked'
  }
  return 'ok'
}

/**
 * 回调登录成功后的换号残留清理：身份变了才清旧账号的数据痕迹。
 *
 * <p><b>按结果精确清</b>：核对后兑换出的可能仍是同一个人（A 自己刷新/重开标签页），
 * 此时手动选过的租户（X-Dimension-Id）要保留 —— 它是用户的视角选择，不是身份残留。
 * 只有新旧 resourceId 不同（真的换了人）才清维度上下文，让 dimension store 按
 * 新账号的授权重新落位。</p>
 *
 * <p>入口 ?p= 指定的维度无条件保留：那是「这次从哪进来」的意图，会话内重登时
 * sessionStorage 里记着它，换号后 B 从 A 的标签页点 OA 菜单，带的仍是入口维度号 ——
 * 该不该看由后端按 B 的授权判，前端不替 B 丢弃入口意图。</p>
 */
export const clearStaleIdentityContext = (prevResourceId: number | null, newResourceId: number): void => {
  if (prevResourceId != null && prevResourceId === newResourceId) {
    return
  }
  localStorage.removeItem(DIMENSION_STORAGE_KEY)
}

/** 旧登录态里记的 resourceId（换号比对用）；没有登录态或解析失败返回 null */
export const prevResourceId = (): number | null => {
  const user = getStoredUser()
  return user && typeof user.resourceId === 'number' ? user.resourceId : null
}
