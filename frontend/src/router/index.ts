import { createRouter, createWebHistory } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getToken, isAuthExpired, redirectToSsoLogin, recheckIdentityViaSso } from '@/utils/auth'
import { isMobileUa } from '@/utils/device'
import { useUserStore } from '@/stores/user'

const routes: RouteRecordRaw[] = [
  {
    path: '/',
    name: 'Home',
    redirect: '/pa-posts',
  },
  {
    path: '/sso/callback/:dimensionId(\\d+)?',
    name: 'SsoCallback',
    component: () => import('@/views/SsoCallback.vue'),
    // bare：SSO 过渡页必须整页自绘。不标的话它会被 App.vue 套进 MainLayout，
    // 移动端在换取 ticket 的两三秒里会看到完整的 PC 侧边栏 + 顶栏，
    // 直到 window.location.replace 二次引导完成才切走（2026-11-16 用户反馈）。
    //
    // 维度号可选：/sso/callback（旧链接，后端用默认维度）与 /sso/callback/3
    // （新链接，指定维度）都要能落地。不带可选标记的话旧菜单地址会 404。
    meta: { public: true, bare: true },
  },
  {
    path: '/sso/error',
    name: 'SsoError',
    component: () => import('@/views/SsoError.vue'),
    meta: { public: true, bare: true },
  },
  // 岗位能力模型重构（方案 17）新页面：岗位管理 → 岗位能力模型 → 人员岗位映射
  {
    path: '/pa-posts',
    name: 'PaPosts',
    component: () => import('@/views/PaPostList.vue'),
    meta: { title: '岗位管理' },
  },
  // 岗位能力模型拆成「列表 + 详情」两页（2026-11-22）：岗位一多，一页里先选部门再选岗位
  // 的写法既找不到人配到哪一步，也没法整页浏览。列表页负责找和看进度，详情页只管一个岗位。
  {
    path: '/pa-models',
    name: 'PaModels',
    component: () => import('@/views/PaModelList.vue'),
    meta: { title: '岗位能力模型' },
  },
  {
    // 不用 \d+ 约束 postId：手改成 /pa-models/abc 时正则会让路由匹配不上，
    // 结果是一整片空白页（还没注册兜底路由）。放开约束由详情页自己校验并打回列表。
    path: '/pa-models/:postId',
    name: 'PaModelDetail',
    component: () => import('@/views/PaModelDetail.vue'),
    // activeMenu：详情页在侧边栏里要算作「岗位能力模型」，否则高亮和面包屑都会掉到「首页」
    meta: { title: '岗位能力模型', activeMenu: '/pa-models' },
  },
  {
    path: '/assess-dimensions',
    name: 'AssessDimensions',
    component: () => import('@/views/AssessDimensionList.vue'),
    meta: { title: '维度设置', admin: true },
  },
  {
    path: '/assess-admins',
    name: 'AssessAdmins',
    component: () => import('@/views/AdminList.vue'),
    meta: { title: '管理员配置', super: true },
  },
  // 能力结构导入：2026-12-01 起不设写权（方案 C），能看到菜单就能用，
  // 所以不标 meta.admin；未登录仍由 SecurityConfig 统一 401。
  {
    path: '/ability-structure-import',
    name: 'AbilityStructureImport',
    component: () => import('@/views/AbilityStructureImport.vue'),
    meta: { title: '能力结构导入' },
  },
  {
    // 年度设置 2026-11-23 从前端「管理员设置」搬到「基础数据维护」：
    // 年度挂在维度上，但 2026-12-01 起不设写权（方案 C）：能看到菜单就能用，
    // 因此不标 meta.admin。维度隔离由后端每条 SQL 的 dimension_id 条件保证。
    path: '/assess-periods',
    name: 'AssessPeriods',
    component: () => import('@/views/AssessPeriodList.vue'),
    meta: { title: '年度设置' },
  },
  {
    // 原「测评数据汇总」改名为「个人测评报告」（方案 17 §7.2）：路径保留，
    // 因为它是 OA 门户/书签里的既有地址；换的是组件与接口（读 uf_pa_* 而非旧页面表）。
    path: '/assess-sheets',
    name: 'AssessSheets',
    component: () => import('@/views/PaReportList.vue'),
    meta: { title: '测评报告' },
  },
  {
    // 看板（2026-12-02 从「测评报表」改名）：维度 × 当前激活年度下的等级分布，
    // 只算已封存的报告。与 /assess-sheets 是两回事 —— 那个是人级明细（一份报告一行），
    // 这个是群级统计。路径保留不改：OA 门户与书签里挂的是这个地址。
    path: '/pa-report-board',
    name: 'PaReportBoard',
    component: () => import('@/views/PaReportBoard.vue'),
    meta: { title: '看板' },
  },
  // 评价填写页：无菜单、无导航的沉浸式页面。点消息链接或「我的评价」列表进入（方案 17 §7.2）。
  // P3 起旧链路 /assess/fill 已删除：旧表与旧 token 随 sql/51 一起清理，
  // 存量的旧链接点开只会落到「链接无效」，需要 HR 在新链路重新发起。
  {
    path: '/pa/assess-fill/:token',
    name: 'PaAssessFill',
    component: () => import('@/views/PaAssessFill.vue'),
    meta: { title: '能力测评填写', bare: true },
  },
  // 移动端评价填写页（H5）：给泛微 e9 APP 内置浏览器用。
  // 独立的 /m/ 前缀而不是同一路由内切版式 —— 手机打开时不用先下载 PC 版的样式和组件，
  // 且 e9 消息可以把 mobile_url 直接指向这里，不依赖 UA 嗅探一定成功。
  {
    path: '/m/pa/assess-fill/:token',
    name: 'PaAssessFillMobile',
    component: () => import('@/views/PaAssessFillMobile.vue'),
    meta: { title: '能力测评填写', bare: true },
  },
  // 「我的测评」移动端（H5）：评价人在手机上的固定入口。
  // 单独一页而不是给 PC 版加断点 —— PC 版是定宽 el-table，列宽写在
  // el-table-column 的 width 属性里，@media 改不动，窄屏只能横向滚动。
  {
    path: '/m/my-assess-tasks',
    name: 'MyAssessTasksMobile',
    component: () => import('@/views/MyAssessTasksMobile.vue'),
    meta: { title: '我参与的测评', bare: true },
  },
  // 本人报告的手机版。独立路由而不是弹层：手机有返回键，做成弹层时
  // Android 物理返回会直接退出页面，而不是关弹层。
  {
    path: '/m/my-assess-tasks/report/:sheetId',
    name: 'MyReportMobile',
    component: () => import('@/views/MyReportMobile.vue'),
    meta: { title: '测评报告', bare: true },
  },
  // 下属报告的手机版（2026-11-24）：直接下属的测评报告，只读。
  // 复用 MyReportMobile 排版，靠 meta.subReport 切换取数口子与标题 ——
  // 「下属的报告」与「自己的报告」卡片排版完全一样，为它再抄一份页面只会多一处漂移。
  {
    path: '/m/my-assess-tasks/sub-report/:sheetId',
    name: 'MySubReportMobile',
    component: () => import('@/views/MyReportMobile.vue'),
    meta: { title: '下属测评报告', bare: true, subReport: true },
  },
  // 发起测评：管理员选年度 + 被测人 + 360 测评人，生成三条专属链接
  {
    path: '/pa/assess-tasks',
    name: 'PaAssessTasks',
    component: () => import('@/views/PaAssessTaskList.vue'),
    meta: { title: '发起测评' },
  },
  // 测评任务发起：进度、催办、撤回、重算
  {
    path: '/pa/assess-task-manage',
    name: 'PaAssessTaskManage',
    component: () => import('@/views/PaAssessTaskManage.vue'),
    meta: { title: '测评任务发起' },
  },
  // 测评待办催办（2027-01，只读）：按评价人聚合的未完成评价，左树右表盯欠账
  {
    path: '/pa/pending-urge',
    name: 'PaPendingUrge',
    component: () => import('@/views/PaPendingUrge.vue'),
    meta: { title: '测评待办催办' },
  },
  // 我的测评（2026-11-23 由「我的评价」改名并扩内容）：上半是自己要评的，
  // 下半是自己的测评报告。路径保持不变 —— OA 门户与消息里挂的是这个地址。
  {
    path: '/my-assess-tasks',
    name: 'MyAssessTasks',
    component: () => import('@/views/MyAssessTasks.vue'),
    // noDimension：这页按「登录人」取数，跨维度汇总（同一年度多维度合并成一行），
    // 维度头对它没有意义。标了之后顶栏不显示维度下拉，也不再用「无可访问租户」挡住
    // 只被授权了分部数据、甚至完全没有维度授权的普通评价人。
    meta: { title: '我参与的测评', noDimension: true },
  },

  // ------------------------------------------------ 人才发展管理（IDP，第五批）
  // PC 端 7 页：无 meta.admin —— 列表页按 scope 自证（all 仅 HR 返 40903），
  // 填写/合并/复盘/评价四类页面靠后端四角色可见性（requireReadable）把门。
  {
    // IDP 系统首页入口（2026-12-23 定）：/idp 直接落到待办首页
    path: '/idp',
    redirect: '/idp/todo',
  },
  {
    path: '/idp/plans',
    name: 'IdpPlanList',
    component: () => import('@/views/idp/IdpPlanList.vue'),
    meta: { title: '人才发展' },
  },
  {
    path: '/idp/plans/:id',
    name: 'IdpPlanDetail',
    component: () => import('@/views/idp/IdpPlanDetail.vue'),
    // 2026-12-19 个人链路挂 IDP 外壳（IdpLayout，带「待办/我的计划/我的复盘/下属的计划」菜单）；
    // ?bare=1 仍是裸页（门户挂载用，App.vue 访问级 bare 对所有页面生效）
    meta: { title: '计划详情', idp: true },
  },
  {
    // 上级填第一部分（计划目标 + 能力项选定）
    path: '/idp/plans/:id/part1',
    name: 'IdpPart1Fill',
    component: () => import('@/views/idp/IdpPart1Fill.vue'),
    meta: { title: '填写第一部分', idp: true },
  },
  {
    // 双方填行动计划（本人/上级同一页面，按 draft.authorRole 分视角）
    // 2026-12-19 用户定：表格列表版（IdpFillTable）为唯一填写页，旧折叠卡片版已删除
    path: '/idp/plans/:id/fill',
    name: 'IdpFill',
    component: () => import('@/views/idp/IdpFillTable.vue'),
    meta: { title: '发展计划填写', noDimension: true, idp: true },
  },
  {
    // 上级三列裁决合并
    path: '/idp/plans/:id/merge',
    name: 'IdpMerge',
    component: () => import('@/views/idp/IdpMerge.vue'),
    meta: { title: '合并终稿', idp: true },
  },
  {
    // 本人区间复盘（?periodId= 定区间，缺省取当前复盘节点）
    path: '/idp/reviews/:planId',
    name: 'IdpReview',
    component: () => import('@/views/idp/IdpReview.vue'),
    meta: { title: '区间复盘', idp: true },
  },
  {
    // 责任人待评列表（入口页）：批次卡片 → 点「去评价」进批次填写页
    path: '/idp/responsible',
    name: 'IdpResponsible',
    component: () => import('@/views/idp/IdpResponsible.vue'),
    meta: { title: '待复盘确认', noDimension: true, idp: true },
  },
  {
    // 责任人评价批次填写页（PC 版 M5，2026-12-18）：一批一页，任务平铺一次评完
    path: '/idp/responsible/:planId/:triggerId',
    name: 'IdpResponsibleFill',
    component: () => import('@/views/idp/IdpResponsibleFill.vue'),
    meta: { title: '任务复盘确认', noDimension: true, idp: true },
  },
  {
    // 我的发展（个人工作台，2026-12-18）：待办/我的计划/下属的计划按登录人取数，跨维度。
    // 2026-12-16 曾改裸页；2026-12-18 用户要求与「人才发展」并排为一级菜单，改回挂主框架。
    // 免维度门控：按登录人取数（同「我参与的测评」），维度头不显示。
    // ?bare=1 仍可免菜单（泛微门户挂载用，App.vue 的访问级 bare 对所有页面生效）。
    path: '/idp/my',
    name: 'IdpMyDevelopment',
    component: () => import('@/views/idp/IdpMyDevelopment.vue'),
    // 2026-12-19 IDP 独立菜单第一步：挂 IDP 专用外壳（IdpLayout，标题「IDP系统」）；
    // ?bare=1 嵌入仍可免菜单（App.vue 访问级 bare 生效）
    meta: { title: '我的发展', noDimension: true, idp: true },
  },
  // IDP 独立菜单四页（2026-12-19 用户定）：待办 / 我的计划已接入原「我的发展」对应内容；
  // 我的复盘 / 下属的计划仍是占位页（IdpPlaceholder，内容后续再做）
  {
    path: '/idp/todo',
    name: 'IdpTodo',
    component: () => import('@/views/idp/IdpTodoPage.vue'),
    meta: { title: '待办', noDimension: true, idp: true },
  },
  {
    path: '/idp/my-plans',
    name: 'IdpMyPlans',
    component: () => import('@/views/idp/IdpMyPlansPage.vue'),
    meta: { title: '我的计划', noDimension: true, idp: true },
  },
  {
    // 我的复盘（2026-12-21）：同「我的计划」按年份切换，缺省展示所选年份计划的进度监控内容（去掉顶部一级进度图）
    path: '/idp/my-reviews',
    name: 'IdpMyReviews',
    component: () => import('@/views/idp/IdpMyReviewsPage.vue'),
    meta: { title: '我的复盘', noDimension: true, idp: true },
  },
  {
    // 下属的计划（2026-12-21）：版式同「我的计划」（下属 + 年份下拉 + 计划详情），整页只读
    path: '/idp/sub-plans',
    name: 'IdpSubPlans',
    component: () => import('@/views/idp/IdpSubPlansPage.vue'),
    meta: { title: '下属的计划', noDimension: true, idp: true },
  },
  {
    // 下属的复盘（2026-12-22）：版式同「我的复盘」+ 下属下拉（下属 + 年份筛选），上级视角只读
    path: '/idp/sub-reviews',
    name: 'IdpSubReviews',
    component: () => import('@/views/idp/IdpSubReviewsPage.vue'),
    meta: { title: '下属的复盘', noDimension: true, idp: true },
  },
  {
    // 人才发展（2026-12-23）：IDP 独立菜单入口，内容 = /idp/plans 同款人才发展列表（IdpHrPanel），仅 HR
    path: '/idp/hr-plans',
    name: 'IdpHrPlans',
    component: () => import('@/views/idp/IdpHrPlansPage.vue'),
    meta: { title: '人才发展', noDimension: true, idp: true },
  },
  {
    // 计划发起（2026-12-22）：泛微新入职 + HR 勾选培养对象人员列表（分页）+ 发起计划入口，仅 HR
    path: '/idp/plan-initiate',
    name: 'IdpPlanInitiate',
    component: () => import('@/views/idp/IdpPlanInitiatePage.vue'),
    meta: { title: '计划发起', noDimension: true, idp: true },
  },
  // 移动端 7 页（H5，全部 bare 整页自绘；落点 = 推送 mobile_url）
  {
    path: '/m/idp/plans',
    name: 'IdpPlansMobile',
    component: () => import('@/views/idp/IdpPlansMobile.vue'),
    meta: { title: '人才发展', bare: true },
  },
  {
    // 我的计划（旧路由）：2027-01 挂壳版平移到 /m/idp/my-plans，老链接重定向跟上
    path: '/m/idp/my-plan',
    redirect: '/m/idp/my-plans',
  },
  {
    path: '/m/idp/plan/:id',
    name: 'IdpPlanMobile',
    component: () => import('@/views/idp/IdpPlanMobile.vue'),
    meta: { title: '计划详情', bare: true },
  },
  {
    // 填写第一部分（移动版，2026-12-11 补齐）：上级在手机上填绩效目标与能力项
    path: '/m/idp/plan/:id/part1',
    name: 'IdpPart1FillMobile',
    component: () => import('@/views/idp/IdpPart1FillMobile.vue'),
    meta: { title: '填写第一部分', bare: true },
  },
  {
    // 对比合并（移动版，2026-12-14 补齐）：上级裁决终稿，与 PC 版 IdpMerge 同口径
    path: '/m/idp/plan/:id/merge',
    name: 'IdpMergeMobile',
    component: () => import('@/views/idp/IdpMergeMobile.vue'),
    meta: { title: '对比合并', bare: true },
  },
  {
    // 双方填行动计划（移动版，2026-12-17 补齐）：与 PC 版 IdpFill 同口径
    path: '/m/idp/plan/:id/fill',
    name: 'IdpFillMobile',
    component: () => import('@/views/idp/IdpFillMobile.vue'),
    meta: { title: '填写发展计划', bare: true },
  },
  {
    path: '/m/idp/review/:id',
    name: 'IdpReviewMobile',
    component: () => import('@/views/idp/IdpReviewMobile.vue'),
    meta: { title: '区间复盘', bare: true },
  },
  {
    path: '/m/idp/responsible',
    name: 'IdpResponsibleMobile',
    component: () => import('@/views/idp/IdpResponsibleMobile.vue'),
    meta: { title: '待复盘确认', bare: true },
  },
  {
    path: '/m/idp/responsible/:planId/:triggerId',
    name: 'IdpResponsibleFillMobile',
    component: () => import('@/views/idp/IdpResponsibleFillMobile.vue'),
    meta: { title: '任务复盘确认', bare: true },
  },
  {
    // 下属计划（旧路由）：2027-01 挂壳版平移到 /m/idp/sub-plans，老链接重定向跟上
    path: '/m/idp/supervisor',
    redirect: '/m/idp/sub-plans',
  },
  {
    // 我的发展（移动版，2026-12-18 三 tab 页）：2027-01 导航壳定稿后废弃，
    // 老链接/旧推送落点 302 到新待办首页（待办内容原样独立成页）
    path: '/m/idp/my',
    redirect: '/m/idp/todo',
  },
  {
    // 待办首页（2027-01 导航壳 M0a）：原 /m/idp/my 待办 tab 独立成页，壳的默认落点
    path: '/m/idp/todo',
    name: 'IdpTodoMobile',
    component: () => import('@/views/idp/IdpTodoMobile.vue'),
    meta: { title: '待办', bare: true },
  },
  {
    // 我的计划（2027-01 挂壳，原 /m/idp/my-plan 版式平移）：与我的复盘构成「我的」tab
    path: '/m/idp/my-plans',
    name: 'IdpMyPlansMobile',
    component: () => import('@/views/idp/IdpMyPlansMobile.vue'),
    meta: { title: '我的计划', bare: true },
  },
  {
    // 我的复盘（2027-01 新建）：对齐 PC /idp/my-reviews（年份+进度监控内容，compact+hideTrack）
    path: '/m/idp/my-reviews',
    name: 'IdpMyReviewsMobile',
    component: () => import('@/views/idp/IdpMyReviewsMobile.vue'),
    meta: { title: '我的复盘', bare: true },
  },
  {
    // 下属的计划（2027-01 挂壳，原 /m/idp/supervisor 口径平移）
    path: '/m/idp/sub-plans',
    name: 'IdpSubPlansMobile',
    component: () => import('@/views/idp/IdpSubPlansMobile.vue'),
    meta: { title: '下属的计划', bare: true },
  },
  {
    // 下属的复盘（2027-01 新建）：对齐 PC /idp/sub-reviews（下属 chips+年份，只读）
    path: '/m/idp/sub-reviews',
    name: 'IdpSubReviewsMobile',
    component: () => import('@/views/idp/IdpSubReviewsMobile.vue'),
    meta: { title: '下属的复盘', bare: true },
  },
  {
    // 发起计划页（2027-01 重构对齐 PC plan-initiate：新入职列表+行内发起；
    // ?relaunch= 与旧直链仍进整页表单模式）
    path: '/m/idp/initiate',
    name: 'IdpInitiateMobilePage',
    component: () => import('@/views/idp/IdpInitiateMobilePage.vue'),
    meta: { title: '发起计划', bare: true },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

/**
 * 全局登录守卫：无登录态的页面访问整页跳转后端发起泛微 SSO。
 * 10 秒内已自动跳转过仍未拿到登录态时落到错误提示页，避免死循环。
 * meta.admin 仅管理员、meta.super 仅超级管理员（体验层门控；后端接口有权威拦截）。
 */
router.beforeEach((to) => {
  // 手机打开 PC 链接时换到 H5 版：泛微 e9 到底用 pc_url 还是 mobile_url 打开我们控制不了，
  // 两个字段都指向自己的正确版本之后，这条兜底只在「泛微只认 pc_url」时起作用。
  if (to.name === 'PaAssessFill' && isMobileUa()) {
    return { name: 'PaAssessFillMobile', params: to.params, query: to.query, replace: true }
  }
  // 「我的测评」同理：OA 门户里挂的固定入口是 /my-assess-tasks?bare=1，
  // 手机上换到 /m/ 版本。query 原样带过去，?bare=1 在 H5 路由上只是无害的多余参数
  // （H5 版本身就是 bare），但保留了它，PC 与手机就可以共用同一个门户地址。
  // H5 版 2026-11-23 已补齐「我的测评报告」块（/m/my-assess-tasks/report/:sheetId），
  // 与 PC 端对齐：年度筛选 + 待办 + 本人报告。
  if (to.name === 'MyAssessTasks' && isMobileUa()) {
    return { name: 'MyAssessTasksMobile', query: to.query, replace: true }
  }
  // IDP：手机打开 PC 链接时换 H5 版。填写/合并/复盘三流程页已写移动版，
  // 直接同名映射；列表类 PC 入口换到固定移动入口（我的计划/待评价/下属计划）。
  if (isMobileUa() && typeof to.name === 'string' && to.name.startsWith('Idp') && !to.name.endsWith('Mobile')) {
    if (to.name === 'IdpPlanList' || to.name === 'IdpHrPlans') {
      // 2026-12-18 人才发展拆为 HR 一级菜单后，手机换到 HR 管理列表（原换「我的计划」，
      // 但手机 UA 进 /idp/plans 的是 HR 通知落点与管理员，不是普通培养对象）
      // 2026-12-23 IDP 独立菜单「人才发展」(/idp/hr-plans) 同款内容，同样换到移动管理列表
      return { name: 'IdpPlansMobile', query: to.query, replace: true }
    }
    if (to.name === 'IdpPlanDetail') {
      return { name: 'IdpPlanMobile', params: to.params, query: to.query, replace: true }
    }
    if (to.name === 'IdpPart1Fill') {
      // 2026-12-11 移动版填写页已补，直接同名映射
      return { name: 'IdpPart1FillMobile', params: to.params, query: to.query, replace: true }
    }
    if (to.name === 'IdpMerge') {
      // 2026-12-14 移动版合并流程页已补，直接同名映射
      return { name: 'IdpMergeMobile', params: to.params, query: to.query, replace: true }
    }
    if (to.name === 'IdpFill') {
      return { name: 'IdpPlanMobile', params: { id: to.params.id }, query: to.query, replace: true }
    }
    if (to.name === 'IdpReview') {
      return { name: 'IdpReviewMobile', params: { id: to.params.planId }, query: to.query, replace: true }
    }
    if (to.name === 'IdpResponsible') {
      return { name: 'IdpResponsibleMobile', query: to.query, replace: true }
    }
    if (to.name === 'IdpResponsibleFill') {
      return { name: 'IdpResponsibleFillMobile', params: to.params, query: to.query, replace: true }
    }
    if (to.name === 'IdpMyDevelopment') {
      // 2027-01 我的发展三 tab 页废弃：手机开 PC /idp/my 直接落新待办首页
      return { name: 'IdpTodoMobile', query: to.query, replace: true }
    }
    if (to.name === 'IdpTodo') {
      // 2027-01 IDP 独立菜单待办：手机换到壳的待办首页
      return { name: 'IdpTodoMobile', query: to.query, replace: true }
    }
    if (to.name === 'IdpMyPlans') {
      return { name: 'IdpMyPlansMobile', query: to.query, replace: true }
    }
    if (to.name === 'IdpMyReviews') {
      return { name: 'IdpMyReviewsMobile', query: to.query, replace: true }
    }
    if (to.name === 'IdpSubPlans') {
      return { name: 'IdpSubPlansMobile', query: to.query, replace: true }
    }
    if (to.name === 'IdpSubReviews') {
      return { name: 'IdpSubReviewsMobile', query: to.query, replace: true }
    }
    if (to.name === 'IdpPlanInitiate') {
      return { name: 'IdpInitiateMobilePage', query: to.query, replace: true }
    }
  }
  if (to.meta.public || (getToken() && !isAuthExpired())) {
    // 冷启动身份核对：本地有 token 但本次页面加载还没经泛微核对过身份时，整页
    // 重走静默 SSO。防「同一浏览器泛微换号后，测评仍以旧账号身份放行」—— 本地
    // JWT 无法自证属于泛微当前登录者，只有重新兑换才能确认。每页加载只核对一次
    // （SPA 内部导航不触发）；回调页登录成功打的一次性标记供回调后的那次冷启动
    // 消费。放在 public 判断之后：回调页/错误页自身处理结果，不能再往外跳（会成环）。
    if (!to.meta.public) {
      const recheck = recheckIdentityViaSso()
      if (recheck === 'jumped') {
        return false
      }
      // blocked = 核对被 10 秒循环保护拦下、本次加载核对不成：落错误页而非放行。
      // 放行等于让 A 最后一次跳转后 10 秒内接手的 B 带着旧身份静默进场 —— 宁可
      // 罕见场景（10 秒内连续两次整页加载）多见一次错误页，也不放未核对的旧身份
      if (recheck === 'blocked') {
        return { name: 'SsoError' }
      }
    }
    const userStore = useUserStore()
    if (to.meta.super && !userStore.isSuperAdmin) {
      ElMessage.warning('该页面仅超级管理员可访问')
      return { path: '/' }
    }
    if (to.meta.admin && !userStore.isAdmin) {
      ElMessage.warning('该页面需要管理员权限')
      return { path: '/' }
    }
    return true
  }
  return redirectToSsoLogin(to.fullPath) ? false : { name: 'SsoError' }
})

// 浏览器标签标题：IDP 页面显示「IDP系统」，其余保持「能力测评系统」
router.afterEach((to) => {
  document.title = to.meta.idp === true ? 'IDP系统' : '能力测评系统'
})

export default router
