import request from '@/utils/request'

/** 一级分部（顶层公司） */
export interface Level1SubCompany {
  id: number
  subcompanyname: string
}

/**
 * 一级分部全量列表（授权配置选择器数据源；勾选一级分部覆盖其全部下级分支人员，服务端按上级链匹配）
 */
export const listLevel1SubCompanies = (): Promise<Level1SubCompany[]> => {
  return request.get('/sub-companies/level1')
}

/** 分部树节点（授权选择器：可勾父分部，也可单独勾某一级下级、或把它排除掉） */
export interface SubCompanyTreeNode {
  id: number
  name: string
  children: SubCompanyTreeNode[]
}

/**
 * 全部分部的树形列表（不分页不截断）。
 * 树是给授权选择器用的：少一个分部，等于那个分部的人永远配不上权限，且没有任何提示。
 */
export const listSubCompanyTree = (): Promise<SubCompanyTreeNode[]> => {
  return request.get('/sub-companies/tree')
}

/** 人员搜索结果行（/search/resources） */
export interface ResourceSearchRow {
  id: number
  lastname: string
  departmentid: number
  jobtitle?: number
  departmentName?: string
  subcompanyid1?: number
  companyName?: string
}

/**
 * 人员搜索参数（发起弹窗的「培养对象」下拉用）。
 * includeSubDepartments：部门选上级时把下级部门一并纳入（后端按 supdepid 树展开）。
 */
export interface ResourceSearchParams {
  keyword: string
  pageNum?: number
  pageSize?: number
  departmentIds?: string | number
  dimensionScoped?: boolean
  includeSubDepartments?: boolean
}

/**
 * 分页搜索人员（姓名/拼音）。
 * 返回 { list, total, ... }；keyword 传空串表示不过滤姓名（部门下拉点开时拉全量用）。
 */
export const searchResources = (params: ResourceSearchParams): Promise<{
  list: ResourceSearchRow[]
  total: number
  pageNum: number
  pageSize: number
}> => {
  const query: Record<string, string | number> = {
    keyword: params.keyword,
    pageNum: params.pageNum ?? 1,
    pageSize: params.pageSize ?? 10,
  }
  if (params.departmentIds !== undefined && params.departmentIds !== '') {
    query.departmentIds = params.departmentIds
  }
  if (params.dimensionScoped) query.dimensionScoped = 'true'
  if (params.includeSubDepartments) query.includeSubDepartments = 'true'
  return request.get('/search/resources', { params: query })
}
