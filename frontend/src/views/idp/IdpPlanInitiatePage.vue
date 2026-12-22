<template>
  <div class="idp-plan-initiate-page">
    <!-- 顶部：标题 + 右上角发起计划入口 -->
    <div class="idp-plan-initiate-head">
      <h2 class="idp-plan-initiate-title">计划发起</h2>
      <el-button type="primary" @click="openInitiate()">发起计划</el-button>
    </div>

    <!-- 非 HR：无权限提示（后端列表接口同样按 HR 身份拦） -->
    <el-empty v-if="hrResolved && !isHr" description="只有 HR/管理员可以使用计划发起" />

    <template v-else>
      <div v-if="loadError" class="idp-plan-initiate-error">
        <el-result icon="error" title="加载失败" sub-title="待发起人员没能取回来">
          <template #extra>
            <el-button type="primary" @click="load">重新加载</el-button>
          </template>
        </el-result>
      </div>

      <template v-else>
        <el-table v-loading="loading" :data="rows" style="width: 100%" class="idp-table">
          <el-table-column prop="companyName" label="公司" min-width="180" show-overflow-tooltip />
          <el-table-column prop="departmentName" label="部门" min-width="180" show-overflow-tooltip />
          <el-table-column prop="postName" label="岗位" min-width="160" show-overflow-tooltip />
          <el-table-column prop="name" label="姓名" width="110" />
          <el-table-column label="操作" width="120" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openInitiate(row)">计划发起</el-button>
            </template>
          </el-table-column>
          <template #empty>
            <el-empty description="暂无待发起人员" />
          </template>
        </el-table>

        <el-pagination
          v-model:current-page="pageNum"
          :page-size="pageSize"
          :total="total"
          layout="total, prev, pager, next"
          class="idp-pagination"
          @current-change="load"
        />
      </template>
    </template>

    <!-- 发起弹窗：右上角「发起计划」= 空表单自选人员；行内「计划发起」= 预填该人员 -->
    <IdpInitiateDialog
      v-model="dialogVisible"
      :preset-resource="presetResource"
      @created="onCreated"
    />
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 独立菜单「计划发起」页（2026-12-22 用户定）：
 * 顶部「发起计划」入口 + 下方分页列表（公司/部门/岗位/姓名/操作-计划发起）。
 * 列表数据 = 泛微侧新入职且被 HR 勾选为培养对象的人员——泛微侧功能还没做，
 * 后端接口 /idp/plan-initiate/candidates 目前返回空分页（页面显示空态），
 * 等泛微侧就绪后只需补后端取数逻辑，本页不用改。
 * 仅 HR/管理员可用（菜单与后端接口同口径校验）。
 */
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { listIdpPlanInitiateCandidates } from '@/api/idp'
import type { IdpPlanInitiateCandidateRow } from '@/types/idp'
import IdpInitiateDialog from '@/components/idp/IdpInitiateDialog.vue'
import { useHrRole } from '@/composables/useHrRole'

const { isHr, hrResolved } = useHrRole()

const loading = ref(false)
const loadError = ref(false)
const rows = ref<IdpPlanInitiateCandidateRow[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = 10

const load = async () => {
  if (!isHr.value) return
  loading.value = true
  loadError.value = false
  try {
    const page = await listIdpPlanInitiateCandidates({
      pageNum: pageNum.value,
      pageSize,
    })
    rows.value = page.list
    total.value = page.total
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}

const dialogVisible = ref(false)
/** 行内发起时预填的培养对象；null = 空表单自选 */
const presetResource = ref<{ resourceId: number; name?: string } | null>(null)

const openInitiate = (row?: IdpPlanInitiateCandidateRow) => {
  presetResource.value = row ? { resourceId: row.resourceId, name: row.name } : null
  dialogVisible.value = true
}

const onCreated = () => {
  dialogVisible.value = false
  ElMessage.success('计划已发起')
  load()
}

// HR 身份要等授权名单回来才确定（维度管理员不是 admin 标记）：判定就绪且是 HR 才拉列表
// （名单没回来前 isHr=false 不算数；非 HR 保持无权限提示）
watch([isHr, hrResolved], ([hr, resolved]) => {
  if (resolved && hr) void load()
}, { immediate: true })
</script>

<style scoped>
/* 内容铺满内容区（不留居中限宽）：外层 IdpLayout 已有统一页边距 */
.idp-plan-initiate-page {
  width: 100%;
}
.idp-plan-initiate-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}
.idp-plan-initiate-title {
  font-size: 20px;
  font-weight: 600;
  color: #1d2129;
  margin: 0;
}
.idp-plan-initiate-error {
  margin-top: 24px;
}
.idp-pagination {
  margin-top: 16px;
  justify-content: flex-end;
}
</style>