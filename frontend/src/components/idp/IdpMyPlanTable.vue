<template>
  <div class="idp-my-plans">
    <p class="tab-desc">我是培养对象的计划，列与 HR 管理列表一致；操作按钮按我的角色出现（无 HR 专属操作）。</p>

    <el-table v-if="plans.length" v-loading="loading" :data="plans" border>
      <el-table-column prop="resourceName" label="姓名" width="90" />
      <el-table-column label="部门/岗位" min-width="150" show-overflow-tooltip>
        <template #default="{ row }">
          {{ row.departmentName }}<template v-if="row.postName"> / {{ row.postName }}</template>
        </template>
      </el-table-column>
      <el-table-column prop="planName" label="计划名" min-width="190" show-overflow-tooltip />
      <el-table-column label="周期" width="160">
        <template #default="{ row }">{{ row.periodStart }} ~ {{ row.periodEnd }}</template>
      </el-table-column>
      <el-table-column label="状态" width="130">
        <template #default="{ row }">
          <IdpLampBand :status="row.status" :end-type="row.endType" size="mini" />
          <IdpStatusTag :status="row.status" />
        </template>
      </el-table-column>
      <el-table-column label="总进度" width="140">
        <template #default="{ row }">
          <div class="prog">
            <div class="prog-bar"><div class="prog-fill" :style="{ width: (row.totalProgress || 0) + '%' }" /></div>
            <span class="prog-num">{{ row.donePeriodCount || 0 }}/{{ row.totalPeriodCount || 0 }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="标记" width="100">
        <template #default="{ row }">
          <span v-if="row.pendingFlag" class="pending-flag">{{ row.pendingFlag }}</span>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <el-button
            v-if="row.status === 1"
            link type="primary"
            @click="router.push(`/idp/plans/${row.id}/fill`)"
          >去填写</el-button>
          <el-button
            v-if="row.status === 3"
            link type="primary"
            @click="router.push(`/idp/reviews/${row.id}?maskSelf=1`)"
          >去复盘</el-button>
          <el-button link type="primary" @click="router.push(`/idp/plans/${row.id}?maskSelf=1`)">详情</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-empty v-else-if="!loading" description="还没有您作为培养对象的计划">
      <p class="empty-hint">人力资源部为您发起培养计划后，这里会显示计划内容与进度。</p>
    </el-empty>
  </div>
</template>

<script setup lang="ts">
/**
 * 「我的计划」表格（2026-12-19 从「我的发展」页抽出的共用件）：
 * 独立菜单页 /idp/my-plans 与 /idp/my 页内 tab 共用一份。
 * 我是培养对象的计划；按钮按我的角色出现（填写/复盘/详情）。
 */
import { useRouter } from 'vue-router'
import type { IdpPlanRow } from '@/types/idp'
import IdpStatusTag from '@/components/idp/IdpStatusTag.vue'
import IdpLampBand from '@/components/idp/IdpLampBand.vue'

defineProps<{ plans: IdpPlanRow[]; loading: boolean }>()

const router = useRouter()
</script>

<style scoped>
.tab-desc {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  margin: 0 0 14px;
}
.prog {
  display: flex;
  align-items: center;
  gap: 8px;
}
.prog-bar {
  width: 70px;
  height: 6px;
  border-radius: 3px;
  background: var(--color-border, #e5e6eb);
  overflow: hidden;
  flex-shrink: 0;
}
.prog-fill {
  height: 100%;
  background: var(--color-primary, #2563eb);
  border-radius: 3px;
}
.prog-num {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.pending-flag {
  font-size: 12px;
  color: #d25f00;
}
.muted {
  color: var(--color-text-muted, #86909c);
}
.empty-hint {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  line-height: 1.8;
}
</style>