<template>
  <div class="page">
    <div class="page-header">
      <h2>测评待办催办</h2>
      <p class="page-desc">
        谁还欠着评价没交、欠的是谁。只统计进行中测评（含自评），已提交、已撤回、年度已关闭的不在此列。
      </p>
    </div>

    <div class="layout">
      <!-- 左：公司/部门树 -->
      <el-card class="tree-card" shadow="never">
        <el-input v-model="treeFilter" placeholder="搜索部门" clearable size="small" />
        <el-tree
          class="org-tree"
          :data="treeWithKey"
          :props="treeProps"
          node-key="key"
          :filter-node-method="filterNode"
          :default-expanded-keys="defaultExpanded"
          :default-expand-all="false"
          highlight-current
          empty-text="暂无组织数据"
          @node-click="onNodeClick"
          ref="treeRef"
        >
          <template #default="{ data }">
            <span class="tree-node">
              <span class="tree-node-icon">{{ data.type === 'company' ? '🏢' : '🏷' }}</span>
              <span>{{ data.name }}</span>
            </span>
          </template>
        </el-tree>
      </el-card>

      <!-- 右：人员列表 -->
      <el-card class="list-card" shadow="never">
        <div class="toolbar">
          <el-tag v-if="activeNode" closable size="large" @close="clearFilter">
            {{ activeNode.name }}
          </el-tag>
          <span class="summary">共 {{ filtered.length }} 人有待办 / 欠 {{ totalPending }} 条评价</span>
          <el-button size="small" @click="loadList">刷新</el-button>
        </div>

        <el-table v-loading="loading" :data="paged" border empty-text="没有待办 —— 进行中的测评都已交齐">
          <el-table-column prop="subcompanyName" label="公司" width="140" show-overflow-tooltip>
            <template #default="{ row }">{{ row.subcompanyName || '—' }}</template>
          </el-table-column>
          <el-table-column prop="deptName" label="部门" width="140" show-overflow-tooltip>
            <template #default="{ row }">{{ row.deptName || '—' }}</template>
          </el-table-column>
          <el-table-column prop="raterName" label="姓名" width="110">
            <template #default="{ row }">
              <span class="rater-name">{{ row.raterName }}</span>
            </template>
          </el-table-column>
          <el-table-column label="待办项" min-width="400">
            <template #default="{ row }">
              <div class="pending-cell">
                <el-tag
                  v-for="t in row.pendingTargets"
                  :key="t"
                  type="warning"
                  effect="plain"
                  class="pending-tag"
                >
                  {{ t }}
                </el-tag>
                <span v-if="!row.pendingTargets.length" class="muted">—</span>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <el-pagination
          v-if="filtered.length > pageSize"
          class="pager"
          layout="total, prev, pager, next"
          :total="filtered.length"
          :page-size="pageSize"
          :current-page="page"
          @current-change="(p: number) => (page = p)"
        />
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch, onMounted } from 'vue'
import { listPaPendingUrge } from '@/api/paTask'
import type { PaPendingUrgeItem } from '@/types/paTask'
import { useDepartmentTree, type DeptTreeNode } from '@/composables/useDepartmentTree'

/**
 * 测评待办催办（2027-01，只读）：左树右表。
 * 树节点点公司 → 按分部过滤；点部门 → 按部门过滤；再点已选节点取消。
 * 后端一次回全量（当前维度），树过滤和分页都在前端做 —— 数据是「人」，量级百级。
 */
const { treeData, load: loadDeptTree } = useDepartmentTree()

interface TreeKeyNode extends DeptTreeNode {
  key: string
}

/** el-tree 的 node-key 要唯一：公司/部门的 id 可能撞，拼 type 前缀隔开 */
const withKey = (nodes: DeptTreeNode[]): TreeKeyNode[] =>
  nodes.map((n) => ({
    ...n,
    key: `${n.type}-${n.id}`,
    children: n.children ? withKey(n.children) : undefined,
  }))

const treeWithKey = computed<TreeKeyNode[]>(() => withKey(treeData.value))

/** 默认展开 1 级（2027-01-02）：根分部（一级公司）直接可见，下级点开再看 */
const defaultExpanded = computed(() => treeWithKey.value.map((n) => n.key))

// 与 useDepartmentTree.deptTreeProps 的差别：公司节点不禁用 —— 本页点公司也是有效过滤
const treeProps = { label: 'name', children: 'children' }

const treeRef = ref()
const treeFilter = ref('')
watch(treeFilter, (v) => treeRef.value?.filter(v))
const filterNode = (value: string, data: TreeKeyNode) =>
  !value || data.name.includes(value)

const loading = ref(false)
const list = ref<PaPendingUrgeItem[]>([])

/** 当前选中的树节点：公司节点带 type=company，部门节点带 type=department */
const activeNode = ref<TreeKeyNode | null>(null)

const loadList = async () => {
  loading.value = true
  try {
    list.value = await listPaPendingUrge({})
    page.value = 1
  } finally {
    loading.value = false
  }
}

const onNodeClick = (data: TreeKeyNode) => {
  // 再点已选中的节点 = 取消过滤（el-tree 没有 deselect，自己判断）
  if (activeNode.value?.key === data.key) {
    clearFilter()
    return
  }
  activeNode.value = data
  page.value = 1
}

const clearFilter = () => {
  activeNode.value = null
  treeRef.value?.setCurrentKey(null)
  page.value = 1
}

/** 树节点过滤：公司按分部子树（后端展开），部门按 departmentid 精确 */
const filtered = computed(() => {
  const n = activeNode.value
  if (!n) return list.value
  return n.type === 'company' ? listBySubcompany.value : list.value.filter((it) => it.departmentId === n.id)
})

/** 公司节点过滤在后端没做（列表一次拉全量），这里在前端补：
 *  用部门树上「该公司节点下的所有部门 id 集合」圈人。
 *  人的部门可能不在树上（授权裁剪过），圈不到就当不在该公司 —— 与树看到的一致。 */
const listBySubcompany = computed(() => {
  const n = activeNode.value
  if (!n) return []
  const deptIds = new Set<number>()
  const collect = (nodes: DeptTreeNode[]) =>
    nodes.forEach((d) => {
      if (d.type === 'department') deptIds.add(d.id)
      if (d.children) collect(d.children)
    })
  collect(n.children ?? [])
  return list.value.filter((it) => it.departmentId != null && deptIds.has(it.departmentId))
})

// 后端列表已带回评价人 departmentId，部门/公司过滤都在前端做
const pageSize = 50
const page = ref(1)
const paged = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))

const totalPending = computed(() => filtered.value.reduce((s, it) => s + it.pendingCount, 0))

onMounted(() => {
  loadDeptTree()
  loadList()
})
</script>

<style scoped>
.page {
  padding: 16px;
}
.page-header h2 {
  margin: 0 0 4px;
  font-size: 18px;
}
.page-desc {
  margin: 0 0 12px;
  color: #909399;
  font-size: 13px;
}
.layout {
  display: flex;
  gap: 12px;
  align-items: flex-start;
}
.tree-card {
  width: 260px;
  flex-shrink: 0;
}
.org-tree {
  margin-top: 8px;
  max-height: calc(100vh - 260px);
  overflow: auto;
}
.tree-node {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
}
.tree-node-icon {
  font-size: 12px;
}
.list-card {
  flex: 1;
  min-width: 0;
}
.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}
.summary {
  color: #606266;
  font-size: 13px;
}
.rater-name {
  font-weight: 600;
}
.pending-cell {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.pending-tag {
  max-width: 180px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.muted {
  color: #c0c4cc;
}
.pager {
  margin-top: 12px;
  justify-content: flex-end;
}
</style>
