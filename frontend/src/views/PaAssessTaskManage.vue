<template>
  <div class="task-manage-page">
    <div class="page-header">
      <div>
        <h1 class="page-title">测评任务发起</h1>
        <p class="page-description">
          查看本期测评任务的进度，可催办未提交者；发起有误可撤回后重新发起。
          撤回会删除已提交的评价并通知当事人，不可撤销。
        </p>
      </div>
      <el-button type="primary" @click="router.push('/pa/assess-tasks')">发起测评</el-button>
    </div>

    <el-card class="filter-card">
      <!--
        条件变更即查（2026-11-14）：下拉离散选择，改一次查一次；文字输入用防抖，
        停止输入 400ms 后才发请求，避免逐字打就逐字查。
        回车仍然立即查，手快的人不用等防抖。
      -->
      <el-form :inline="true" :model="query">
        <el-form-item label="年度">
          <el-select v-model="query.year" clearable placeholder="全部" style="width: 140px"
                     @change="reload">
            <el-option v-for="p in periods" :key="p.id" :label="`${p.year} 年度`" :value="p.year" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" clearable placeholder="有效任务" style="width: 160px"
                     @change="reload">
            <el-option v-for="s in STATUS_OPTIONS" :key="s.value" :label="s.label" :value="s.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="部门">
          <!-- 树形下拉：部门是层级结构，直接平铺下拉会变成 371 个名字的滚动条 -->
          <el-tree-select
            v-model="query.departmentId"
            :data="deptTree"
            :props="deptTreeProps"
            node-key="id"
            check-strictly
            filterable
            clearable
            placeholder="全部"
            style="width: 200px"
            @change="reload"
          />
        </el-form-item>
        <el-form-item label="被测人">
          <!--
            人员自动补全（2026-12-29，与测评报告页同一套）：输入姓名/拼音弹候选点选，
            选中/清空即查。原来这里是个纯文本框按姓名/工号模糊匹配，
            同名分不清是哪个人 —— 点选具体人后走 resourceId 精确过滤。
          -->
          <ResourceAutocomplete
            v-model="query.resourceId"
            placeholder="搜索人员（姓名/拼音）"
            style="width: 200px"
            @change="onResourceFilterChange"
          />
        </el-form-item>
        <el-form-item>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card v-loading="loading">
      <el-table :data="items" border @row-click="openDetail">
        <el-table-column prop="year" label="年度" width="80" />
        <el-table-column prop="targetName" label="被测人" width="100" />
        <el-table-column prop="deptName" label="部门" width="140" show-overflow-tooltip />
        <el-table-column prop="postName" label="岗位" width="150" show-overflow-tooltip />
        <el-table-column prop="leaderName" label="直接上级" width="100" />
        <el-table-column label="进度" width="150">
          <template #default="{ row }">
            <span class="progress-text">{{ row.submittedCount }} / {{ row.raterTotal }}</span>
            <el-progress
              :percentage="row.raterTotal ? Math.round((row.submittedCount / row.raterTotal) * 100) : 0"
              :stroke-width="6"
              :show-text="false"
              class="progress-bar"
            />
            <!-- 自评不参与算分（口径 #4），但没交也要让 HR 看得见，否则「进度满格却没出分」无解释 -->
            <el-tooltip
              v-if="row.selfPending"
              :content="row.status === 2
                ? '自评未提交（不影响出分）。任务已完成，自评人仍可补交，可点击催办提醒。'
                : '自评未提交，不影响出分'"
              placement="top"
            >
              <span class="self-pending">自评未交</span>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column label="360 测评人" width="100" align="center">
          <template #default="{ row }">{{ row.rater360Count }} 人</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" size="small">{{ row.statusName }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="总得分" width="100">
          <template #default="{ row }">
            <span v-if="row.totalScore != null">{{ row.totalScore.toFixed(2) }}</span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="等级说明" width="110">
          <template #default="{ row }">{{ row.bandName || '—' }}</template>
        </el-table-column>
        <el-table-column prop="createTime" label="发起时间" width="170" />
        <el-table-column label="操作" width="300" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="openDetail(row)">详情</el-button>
            <!--
              催办：进行中可催全部未交者；已完成只剩自评可补交（口径 #13 延伸，2026-12-29），
              也要给 HR 一个催的入口 —— selfPending 为真且已完成时按钮才出现。
            -->
            <el-button
              v-if="row.status === 0 || (row.status === 2 && row.selfPending)"
              link
              type="primary"
              @click.stop="doRemind(row)"
            >催办</el-button>
            <el-button
              v-if="canRetry(row)"
              link
              type="primary"
              @click.stop="doRetry(row)"
            >重算</el-button>
            <el-button
              v-if="row.status === 0 || row.status === 2"
              link
              type="danger"
              @click.stop="openVoid(row)"
            >撤回</el-button>
            <!--
              重新发起（2026-11-25）：只对已撤回的任务出现，跳到发起页并把原配置带过去 ——
              不是在这里一键重发。撤回多半是因为「名单/岗位选错了」，那正是要人再看一眼的场景：
              原样照发会绕开人员预检，也绕不开人复核。
            -->
            <el-button
              v-if="row.status === 4"
              link
              type="primary"
              @click.stop="doRelaunch(row)"
            >重新发起</el-button>
            <el-button
              v-if="row.status === 3 || row.status === 4"
              link
              type="danger"
              @click.stop="doDelete(row)"
            >删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-empty v-if="!loading && !items.length" description="暂无测评任务" />

      <div v-if="total > 0" class="pager">
        <el-pagination
          v-model:current-page="query.page"
          :page-size="query.size"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="load"
        />
      </div>
    </el-card>

    <!-- 撤回对话框：原因会外发给已提交的评价人 -->
    <el-dialog v-model="voidDialog.visible" title="撤回测评" width="560px" :close-on-click-modal="false">
      <div v-if="voidDialog.task" class="void-body">
        <el-alert type="warning" :closable="false" show-icon class="void-alert">
          <template #title>撤回不可撤销</template>
          <div class="alert-body">
            <p>本次撤回将：</p>
            <ul>
              <li>作废 <b>{{ voidDialog.task.raterTotal }}</b> 位评价人中已提交的评价</li>
              <li>被测人 <b>{{ voidDialog.task.targetName }}</b> 的得分退回「未评价」状态</li>
              <li>该测评页上已写的评价意见（上级 / 360 评语）一并删除</li>
              <li>旧评价链接立即失效，已提交的评价人会收到通知</li>
            </ul>
          </div>
        </el-alert>

        <el-form label-position="top">
          <el-form-item label="撤回原因（必填，5–200 字）" required>
            <el-input
              v-model="voidDialog.reason"
              type="textarea"
              :rows="3"
              maxlength="200"
              show-word-limit
              placeholder="例如：360 测评人漏选财务部王强，需重新发起"
            />
          </el-form-item>
        </el-form>
        <p class="void-warn">
          ⚠ 该原因将随通知消息发送给已提交评价的
          <b>{{ voidDialog.task.submittedCount }}</b> 人，请使用客观、中性的表述。
        </p>

        <el-checkbox v-if="voidDialog.task.status === 2" v-model="voidDialog.force">
          该任务已完成并已算出分数，我确认要撤回
        </el-checkbox>
      </div>
      <template #footer>
        <el-button @click="voidDialog.visible = false">取消</el-button>
        <el-button type="danger" :loading="voidDialog.submitting" @click="submitVoid">确认撤回</el-button>
      </template>
    </el-dialog>

    <!--
      单人作废重评对话框（2026-12-05）：入口在评价人进度表的行上，进来就带着人。
      原因会外发给本人，和整单撤回同一套要求。已完成任务要额外警告总得分会被清空 ——
      那不是「悄悄少一个人」的重算，而是先退回评价中，等他重新提交才重新出分。
    -->
    <el-dialog v-model="raterVoid.visible" title="作废重评" width="560px" :close-on-click-modal="false">
      <div v-if="raterVoid.rater" class="void-body">
        <el-alert type="warning" :closable="false" show-icon class="void-alert">
          <template #title>只作废这一位评价人的评价</template>
          <div class="alert-body">
            <p>本次操作将：</p>
            <ul>
              <li>删除 <b>{{ raterVoid.rater.raterName }}</b>（{{ raterVoid.rater.raterTypeName }}）已提交的评级与评语</li>
              <li>该人的旧评价链接立即失效，系统生成新链接并通知本人重新评价</li>
              <li><b>其他已提交的评价不受影响</b></li>
              <li v-if="detail?.data?.task.status === 2">
                该任务已完成：总得分与等级说明将清空，任务退回「评价中」，
                待本人重新提交后自动重新计算得分
              </li>
            </ul>
          </div>
        </el-alert>

        <el-form label-position="top">
          <el-form-item label="作废原因（必填，5–200 字）" required>
            <el-input
              v-model="raterVoid.reason"
              type="textarea"
              :rows="3"
              maxlength="200"
              show-word-limit
              placeholder="例如：360 评级与实际表现明显不符，需重新评价"
            />
          </el-form-item>
        </el-form>
        <p class="void-warn">
          ⚠ 该原因将随通知消息发送给本人，请使用客观、中性的表述。
        </p>
      </div>
      <template #footer>
        <el-button @click="raterVoid.visible = false">取消</el-button>
        <el-button type="danger" :loading="raterVoid.submitting" @click="submitRaterVoid">确认作废</el-button>
      </template>
    </el-dialog>

    <!--
      删除评价人对话框（2026-12-05）：人选错了，从名单里彻底拿掉。与重评的本质
      区别是目的——重评是「评错了重来」，删除是「这个人不该评」。行物理删除、
      静默不发通知（选错的人本就不该收到测评消息），无需填原因。
      已提交的也允许删：他的评级随行清掉，报告结论作废退回评价中。
    -->
    <el-dialog v-model="raterDelete.visible" title="删除评价人" width="520px" :close-on-click-modal="false" class="rater-op-dialog">
      <el-alert v-if="raterDelete.rater" type="warning" :closable="false" show-icon class="void-alert">
        <template #title>把这位评价人从任务中删除</template>
        <div class="alert-body">
          <p>本次操作将：</p>
          <ul>
            <li>把 <b>{{ raterDelete.rater.raterName }}</b>（{{ raterDelete.rater.raterTypeName }}）从评价名单中<b>彻底移除</b>，其评价链接立即失效</li>
            <li v-if="raterDelete.rater.status === 1">删除他已提交的评级与评语</li>
            <li>进度分母随之少一人，其余评价人不受影响</li>
            <li v-if="detail?.data?.task.status === 2">
              该任务已完成：总得分与等级说明将清空，任务退回「评价中」
            </li>
            <li><b>不发送任何通知</b>给该评价人</li>
          </ul>
        </div>
      </el-alert>
      <template #footer>
        <el-button @click="raterDelete.visible = false">取消</el-button>
        <el-button type="danger" :loading="raterDelete.submitting" @click="submitRaterDelete">确认删除</el-button>
      </template>
    </el-dialog>

    <!--
      补加 360 测评人对话框（2026-12-05）：发起时漏选了人。搜人用同一套自动补全组件，
      能力项来自任务岗位的 360 项清单（getPaPost，与发起页同源）——
      指派语义与发起时一致：一个人一条链接，勾几项评几项。
    -->
    <el-dialog v-model="raterAdd.visible" title="添加 360 测评人" width="560px" :close-on-click-modal="false" class="rater-op-dialog">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="评价人" required>
          <ResourceAutocomplete
            v-model="raterAdd.resourceId"
            placeholder="搜索姓名选择 360 测评人"
            reset-on-select
            style="width: 100%"
            @change="(_id, res) => { raterAdd.resourceName = res?.lastname ?? '' }"
          />
        </el-form-item>
        <el-form-item label="指派能力项（至少选 1 项）" required>
          <div v-if="raterAdd.itemsLoading" class="add-rater-hint">能力项加载中…</div>
          <div v-else-if="raterAdd.itemOptions.length === 0" class="add-rater-hint">
            该岗位没有需要 360 评价的能力项，无法添加 360 测评人
          </div>
          <template v-else>
            <!--
              全选复选框（2026-12-30）：勾上=全部指派，取消=清空，与发起页按人视图同款。
              状态从 itemIds 反推，部分勾选显示半选态。
            -->
            <el-checkbox
              class="add-rater-check-all"
              :model-value="raterAdd.itemIds.length === raterAdd.itemOptions.length"
              :indeterminate="raterAdd.itemIds.length > 0 && raterAdd.itemIds.length < raterAdd.itemOptions.length"
              @change="toggleAllRaterAddItems"
            >全选</el-checkbox>
            <el-checkbox-group v-model="raterAdd.itemIds">
              <div class="add-rater-items">
                <el-checkbox
                  v-for="it in raterAdd.itemOptions"
                  :key="it.itemId"
                  :value="it.itemId"
                  class="add-rater-item"
                >
                  {{ it.categoryName ? `【${it.categoryName}】` : '' }}{{ it.itemName }}
                  <span v-if="it.raterText" class="add-rater-ratertext">（{{ it.raterText }}）</span>
                </el-checkbox>
              </div>
            </el-checkbox-group>
          </template>
        </el-form-item>
      </el-form>
      <el-alert type="info" :closable="false" show-icon class="void-alert">
        <template #title>添加后会发生什么</template>
        <div class="alert-body">
          <ul>
            <li>该评价人将收到<b>邀请消息</b>（含专属评价链接），勾了几项就评几项</li>
            <li>任务进度分母加一人，待其提交后参与重算</li>
            <li v-if="detail?.data?.task.status === 2">
              该任务已完成：总得分与等级说明将清空，任务退回「评价中」，
              待其提交后自动重新计算得分
            </li>
          </ul>
        </div>
      </el-alert>
      <template #footer>
        <el-button @click="raterAdd.visible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="raterAdd.submitting"
          :disabled="!raterAdd.resourceId || raterAdd.itemIds.length === 0"
          @click="submitRaterAdd"
        >确认添加</el-button>
      </template>
    </el-dialog>

    <!-- 详情抽屉 -->
    <el-drawer v-model="detail.visible" title="任务详情" size="900px">
      <div v-if="detail.data" class="detail-body">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="被测人">{{ detail.data.task.targetName }}</el-descriptions-item>
          <el-descriptions-item label="部门">{{ detail.data.task.deptName || '—' }}</el-descriptions-item>
          <el-descriptions-item label="岗位">{{ detail.data.task.postName || '—' }}</el-descriptions-item>
          <el-descriptions-item label="年度">{{ detail.data.task.year }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="statusTagType(detail.data.task.status)" size="small">
              {{ detail.data.task.statusName }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="能力项">{{ detail.data.task.itemCount }} 项</el-descriptions-item>
          <el-descriptions-item label="360 测评人">{{ detail.data.task.rater360Count }} 人</el-descriptions-item>
          <el-descriptions-item label="总得分">
            {{ detail.data.task.totalScore != null ? detail.data.task.totalScore.toFixed(2) : '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="等级说明">{{ detail.data.task.bandName || '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.task.remark" label="备注" :span="2">
            {{ detail.data.task.remark }}
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.data.task.voidReason" label="撤回原因" :span="2">
            {{ detail.data.task.voidReason }}
          </el-descriptions-item>
        </el-descriptions>

        <h3 class="detail-title">
          评价人进度
          <!--
            补加 360 测评人（2026-12-05）：发起时漏选了人。只对 360 开放 —— 自评/上级
            是任务固定角色。进行中/已完成都可加；已完成会清结论退回评价中，弹窗里说明。
          -->
          <el-button
            v-if="detail.data.task.status === 0 || detail.data.task.status === 2"
            size="small"
            type="primary"
            link
            @click="openRaterAdd"
          >+ 添加 360 测评人</el-button>
        </h3>
        <el-table :data="detail.data.raters" border size="small">
          <el-table-column prop="raterTypeName" label="角色" width="90" />
          <el-table-column prop="raterName" label="评价人" width="90" />
          <!--
            待评项数（2026-11-23）：360 按项指派后，同一个人只评分到他名下的那几项。
            不写这一列，HR 看到「4 个 360 测评人」会以为人人在评全套。
          -->
          <el-table-column label="待评项数" width="85" align="right">
            <template #default="{ row }">
              {{ row.itemCount == null ? '全部项' : `${row.itemCount} 项` }}
            </template>
          </el-table-column>
          <el-table-column label="状态" width="85">
            <template #default="{ row }">
              <el-tag :type="raterTagType(row.status)" size="small">{{ row.statusName }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="已填草稿" width="80" align="center">
            <template #default="{ row }">{{ row.hasDraft ? '有' : '—' }}</template>
          </el-table-column>
          <el-table-column prop="submitTime" label="提交时间" width="150">
            <template #default="{ row }">{{ row.submitTime || '—' }}</template>
          </el-table-column>
          <el-table-column label="催办" width="70">
            <template #default="{ row }">{{ row.remindCount || 0 }} 次</template>
          </el-table-column>
          <!--
            行级操作（2026-12-05）：重评 = 评错了，作废后让本人重来；删除 = 人选错了，
            从名单里拿掉（仅 360 —— 自评/上级是任务固定角色，2026-12-05 收紧）。
            fixed=right —— 明细列多，抽屉窄时会出横向滚动条，操作列钉在右缘保证按钮
            永远可见，不用拉滚动条找。重评只对已提交的行出现；已作废行两个按钮都不给。
          -->
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button
                v-if="row.status === 1"
                link
                type="danger"
                @click="openRaterVoid(row)"
              >重评</el-button>
              <el-button
                v-if="row.raterType === 'RATER360' && row.status !== 3"
                link
                type="danger"
                @click="openRaterDelete(row)"
              >删除</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="detail.data.task.status === 4" class="detail-actions">
          <el-button size="small" @click="doResendNotice">补发撤回通知</el-button>
          <span class="muted">撤回时通知失败的，可在此补发；已发过的会跳过。</span>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  addPaRater,
  deletePaRater,
  deletePaTask,
  getPaPost,
  getPaTaskDetail,
  listPaTasks,
  remindPaTask,
  resendPaVoidNotice,
  retryPaTask,
  voidPaRater,
  voidPaTask,
} from '@/api/paTask'
import { listPeriods } from '@/api/assessPeriod'
import { deptTreeProps, useDepartmentTree } from '@/composables/useDepartmentTree'
import ResourceAutocomplete from '@/components/ResourceAutocomplete.vue'
import type { PaRater360ItemBrief, PaTaskDetail, PaTaskItem } from '@/types/paTask'
import type { PeriodItem } from '@/types/common'

const STATUS_OPTIONS = [
  { value: 0, label: '进行中' },
  { value: 2, label: '已完成' },
  // 「已取消」自 2026-11-14 起不再产生（取消功能已移除），保留此项只为查看存量数据
  { value: 3, label: '已取消' },
  { value: 4, label: '已撤回' },
]

const router = useRouter()
const { treeData: deptTree, load: loadDeptTree } = useDepartmentTree()
const periods = ref<PeriodItem[]>([])
const items = ref<PaTaskItem[]>([])
const total = ref(0)
const loading = ref(false)

const query = reactive({
  page: 1,
  size: 20,
  year: null as number | null,
  status: null as number | null,
  departmentId: null as number | null,
  keyword: '',
  /** 被测人精确过滤（自动补全点选，2026-12-29）；undefined=不过滤（组件 v-model 的清空值就是 undefined） */
  resourceId: undefined as number | undefined,
})

const voidDialog = reactive({
  visible: false,
  submitting: false,
  reason: '',
  force: false,
  task: null as PaTaskItem | null,
})

const detail = reactive({
  visible: false,
  data: null as PaTaskDetail | null,
})

const raterVoid = reactive({
  visible: false,
  submitting: false,
  reason: '',
  rater: null as PaTaskDetail['raters'][number] | null,
})

const raterDelete = reactive({
  visible: false,
  submitting: false,
  rater: null as PaTaskDetail['raters'][number] | null,
})

const raterAdd = reactive({
  visible: false,
  submitting: false,
  itemsLoading: false,
  /** ResourceAutocomplete 的 v-model 语义是 undefined（未选），不用 null */
  resourceId: undefined as number | undefined,
  /** 选中人的姓名（change 事件带回），二次确认弹窗要用 */
  resourceName: '',
  /** 该岗位可指派的 360 能力项（来自发起页同一接口） */
  itemOptions: [] as PaRater360ItemBrief[],
  itemIds: [] as number[],
})

/**
 * 补加弹窗的「全选」（2026-12-30）：勾上=全部指派，取消=清空，与发起页按人视图同款。
 * @change 带目标态（true/false），不用自己反推。
 */
const toggleAllRaterAddItems = (checked: boolean | string | number) => {
  raterAdd.itemIds = checked ? raterAdd.itemOptions.map(it => it.itemId) : []
}

const statusTagType = (status: number): 'primary' | 'success' | 'warning' | 'info' | 'danger' => {
  switch (status) {
    case 0: return 'primary'
    case 2: return 'success'
    case 3: return 'info'
    case 4: return 'danger'
    default: return 'info'
  }
}

/** 评价人状态：0 待评 / 1 已提交 / 3 已作废 */
const raterTagType = (status: number): 'primary' | 'success' | 'info' => {
  if (status === 1) return 'success'
  if (status === 3) return 'info'
  return 'primary'
}

const load = async () => {
  loading.value = true
  try {
    const page = await listPaTasks({
      page: query.page,
      size: query.size,
      year: query.year,
      status: query.status,
      departmentId: query.departmentId,
      keyword: query.keyword || null,
      resourceId: query.resourceId,
    })
    items.value = page.items
    total.value = page.total
  } catch {
    ElMessage.error('加载任务列表失败')
  } finally {
    loading.value = false
  }
}

/**
 * 筛选一律「改完就查」（2026-11-14），不再需要查询按钮。
 * 下拉是离散选择，一个动作只产生一次变化，直接查；
 * 文字输入要防抖，否则每敲一个字就发一次请求。
 * （被测人换自动补全后本页已无文字输入，防抖逻辑随之删除，2026-12-29）
 */

/**
 * 被测人自动补全：选中或清空都立即查（与页面「条件变更即查」的口径一致）。
 * 值是具体人（resourceId 精确过滤），不存在逐字输入，不用防抖。
 */
const onResourceFilterChange = () => {
  reload()
}

const reload = () => {
  query.page = 1
  load()
}

/** 重置：条件先清完再查一次，不能让每个 @change 各发一次请求 */
const reset = () => {
  query.year = null
  query.status = null
  query.departmentId = null
  query.keyword = ''
  query.resourceId = undefined
  reload()
}

const openDetail = async (row: PaTaskItem) => {
  try {
    detail.data = await getPaTaskDetail(row.taskId)
    detail.visible = true
  } catch {
    ElMessage.error('加载任务详情失败')
  }
}

/**
 * 重算的显示条件：必须全员提交（未提交前算分会得到不完整的分数）。
 * 「全员」不含自评 —— 自评不参与算分（口径 #4），但后端 pending 计数里仍含
 * 未交的自评人，所以这里按「除自评外都交了」判断，与实际能不能算分保持一致。
 */
const canRetry = (row: PaTaskItem): boolean => {
  if (row.status !== 0 && row.status !== 2) return false
  if (row.raterTotal <= 0) return false
  const unsent = row.raterTotal - row.submittedCount
  return unsent <= (row.selfPending ? 1 : 0)
}

const doRemind = async (row: PaTaskItem) => {
  const pending = Math.max(0, (row.raterTotal ?? 0) - (row.submittedCount ?? 0))
  if (pending === 0) {
    ElMessage.info('所有评价人均已提交，无需催办')
    return
  }
  // 已完成任务此时待评的必然只有自评（口径 #13：自评不阻断出分），
  // 弹窗文案按补交语境说，别让操作人误以为还能催出总分变化。
  const isDone = row.status === 2
  try {
    await ElMessageBox.confirm(
      `将向 ${pending} 位未提交的评价人发送${isDone ? '自评补交' : '催办'}提醒。\n\n` +
      '· 消息通过泛微 OA 发送，通常 1 分钟内送达\n' +
      '· 已提交的评价人不会收到\n' +
      (isDone
        ? '· 任务已出分，自评补交只更新报告中的自评结果，不改变总得分\n'
        : '') +
      '· 可重复催办，评价人不会因此丢失已填内容',
      '确认催办',
      { type: 'info', confirmButtonText: '确认催办', cancelButtonText: '再想想' }
    )
  } catch {
    return
  }
  try {
    const r = await remindPaTask(row.taskId)
    // 有人被跳过的说明由后端拼进 message（含姓名与原因），此时用 warning 而不是 success
    if (r.pushedCount < r.pendingRaterCount) {
      ElMessage.warning(r.message)
    } else {
      ElMessage.success(r.message)
    }
    load()
  } catch {
    // 错误提示由请求拦截器统一处理
  }
}

const doRetry = async (row: PaTaskItem) => {
  // 进行中的任务点重算会自动结项，代价比已完成的大，提示语要分开
  const hint = row.status === 0
    ? '\n\n⚠️ 该任务当前为「进行中」，重算后会自动标记为「已完成」，\n   评价人将无法再提交。'
    : ''
  try {
    await ElMessageBox.confirm(
      `将按当前评级重新计算 ${row.targetName ?? '该人员'} 的总得分，覆盖现有分数。${hint}`,
      '确认重新计算',
      { type: 'warning', confirmButtonText: '确认重算', cancelButtonText: '再想想' }
    )
  } catch {
    return
  }
  try {
    const r = await retryPaTask(row.taskId)
    ElMessage.success(r.totalScore != null ? `已重新计算，总得分 ${r.totalScore.toFixed(2)}` : '已重新计算')
    load()
  } catch {
    // 统一提示
  }
}

/**
 * 删除已作废的任务。
 * 任务与评价人删除（评价链接随之失效）；测评页只在没有其它任务引用时一并删除，
 * 被引用则保留 —— 那张「人+年」的页面是共享的。弹窗里把这点讲明白，
 * 免得用户以为报告页一定还在。
 */
const doDelete = async (row: PaTaskItem) => {
  try {
    await ElMessageBox.confirm(
      `确定删除 ${row.targetName ?? '该人员'} ${row.year} 年度这条「${row.statusName}」任务吗？\n\n` +
      '· 任务记录与评价链接将被删除，无法恢复\n' +
      '· 没有其它任务引用的测评页（含报告）将一并删除\n' +
      '· 被其它任务引用的测评页会保留',
      '确认删除任务',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '再想想' }
    )
  } catch {
    return
  }
  try {
    const res = await deletePaTask(row.taskId)
    ElMessage.success(res.sheetKept ? '任务已删除，测评页被其它任务引用，已保留' : '任务及其测评报告已删除')
    load()
  } catch {
    // 统一提示
  }
}

/**
 * 重新发起：跳到发起页并把原任务号带过去，由发起页去读预填数据。
 *
 * <p><b>为什么不在这一页弹表单</b>：发起要选年度、搜人、选岗位、逐项配 360 测评人，
 * 与发起页是同一套东西。在这里再实现一份，两处的必填规则与部门校验迟早不一致 ——
 * 而这里的错会直接发出一份算不出分的任务。跳过去还顺带让人看见预检结果。</p>
 */
const doRelaunch = (row: PaTaskItem) => {
  router.push({ path: '/pa/assess-tasks', query: { fromTask: String(row.taskId) } })
}

const openVoid = (row: PaTaskItem) => {
  voidDialog.task = row
  voidDialog.reason = ''
  voidDialog.force = false
  voidDialog.visible = true
}

/** 行上点进来：这个人就是本次要作废的对象，弹窗里不再选人 */
const openRaterVoid = (rater: PaTaskDetail['raters'][number]) => {
  raterVoid.rater = rater
  raterVoid.reason = ''
  raterVoid.visible = true
}

const openRaterDelete = (rater: PaTaskDetail['raters'][number]) => {
  raterDelete.rater = rater
  raterDelete.visible = true
}

/**
 * 打开补加弹窗：按任务岗位拉 360 能力项清单（与发起页同一接口）。
 * 项清单每次打开都重拉 —— 岗位模型中途可能被调整，缓存会让弹窗里勾的项
 * 和提交时指派的项对不上。
 */
const openRaterAdd = async () => {
  if (!detail.data) {
    return
  }
  raterAdd.resourceId = undefined
  raterAdd.resourceName = ''
  raterAdd.itemIds = []
  raterAdd.itemOptions = []
  raterAdd.visible = true
  raterAdd.itemsLoading = true
  try {
    const postId = detail.data.task.postId
    if (!postId) {
      throw new Error('missing postId')
    }
    const post = await getPaPost(postId)
    raterAdd.itemOptions = post.rater360Items ?? []
  } catch {
    ElMessage.error('加载岗位能力项失败，请关闭后重试')
  } finally {
    raterAdd.itemsLoading = false
  }
}

const submitRaterAdd = async () => {
  if (!detail.data || !raterAdd.resourceId) {
    return
  }
  if (raterAdd.itemIds.length === 0) {
    ElMessage.warning('请至少勾选 1 个能力项')
    return
  }
  // 二次确认：弹窗里的说明是静态的，这层提示带人选的人与项数，点完才发现选错就晚了
  const addName = raterAdd.resourceName || '所选人员'
  try {
    await ElMessageBox.confirm(
      `将为 ${addName} 指派 ${raterAdd.itemIds.length} 个能力项，并向其发送邀请消息。\n\n` +
      '· 勾了几项就评几项，邀请含专属评价链接\n' +
      '· 任务进度分母加一人\n' +
      (detail.data.task.status === 2
        ? '· ⚠️ 该任务已完成：报告总得分将清空，任务退回「评价中」\n'
        : '') +
      '· 如选错了人，可在添加后用「删除」移除',
      '确认添加 360 测评人',
      { type: 'info', confirmButtonText: '确认添加', cancelButtonText: '再想想' }
    )
  } catch {
    return
  }
  raterAdd.submitting = true
  try {
    const r = await addPaRater(detail.data.task.taskId, {
      resourceId: raterAdd.resourceId,
      itemIds: [...raterAdd.itemIds],
    })
    raterAdd.visible = false
    // 与发起同一套「让操作人看到发生了什么」：通知失败必须明说
    if (!r.noticeWritten) {
      ElMessage.warning(r.noticeError || '已添加，但邀请发送失败，请手工转达评价链接')
    } else if (r.noticeError) {
      ElMessage.warning(`已添加并通知本人。${r.noticeError}`)
    } else {
      ElMessage.success('已添加 360 测评人，评价链接已通知本人')
    }
    detail.data = await getPaTaskDetail(detail.data.task.taskId)
    load()
  } catch {
    // 统一提示
  } finally {
    raterAdd.submitting = false
  }
}

const submitRaterDelete = async () => {
  if (!detail.data || !raterDelete.rater) {
    return
  }
  // 二次确认：删除是物理删除、不可恢复，弹窗里的说明读不完就该再拦一道
  try {
    await ElMessageBox.confirm(
      `确定删除 ${raterDelete.rater.raterName}（${raterDelete.rater.raterTypeName}）吗？\n\n` +
      '· 其评价链接立即失效，且无法恢复\n' +
      (raterDelete.rater.status === 1 ? '· 他已提交的评级与评语将一并删除\n' : '') +
      (detail.data.task.status === 2
        ? '· ⚠️ 该任务已完成：报告总得分将清空，任务退回「评价中」\n'
        : '') +
      '· 不会向其发送任何通知',
      '确认删除评价人',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '再想想' }
    )
  } catch {
    return
  }
  raterDelete.submitting = true
  try {
    const r = await deletePaRater(detail.data.task.taskId, raterDelete.rater.raterId)
    raterDelete.visible = false
    // 静默操作没有通知环节要确认；唯一要交代的是「已完成任务被拉回评价中」
    if (r.taskStatusBefore === 2) {
      ElMessage.warning('已删除该评价人，报告总得分已清空，任务退回评价中')
    } else {
      ElMessage.success('已删除该评价人')
    }
    // 详情（这行要从表里消失）与列表（进度/得分列要变）都要重拉
    detail.data = await getPaTaskDetail(detail.data.task.taskId)
    load()
  } catch {
    // 统一提示
  } finally {
    raterDelete.submitting = false
  }
}

const submitRaterVoid = async () => {
  if (!detail.data || !raterVoid.rater) {
    return
  }
  const reason = raterVoid.reason.trim()
  if (reason.length < 5 || reason.length > 200) {
    ElMessage.warning('作废原因需 5–200 字')
    return
  }
  raterVoid.submitting = true
  try {
    const r = await voidPaRater(detail.data.task.taskId, raterVoid.rater.raterId, { reason })
    raterVoid.visible = false
    // 与整单撤回同一套「让操作人看到发生了什么」：通知失败必须明说，不能静默
    if (!r.noticeWritten) {
      ElMessage.warning(r.noticeError || '作废成功，但通知发送失败，请手工转达新评价链接')
    } else if (r.noticeError) {
      ElMessage.warning(`已作废并通知本人。${r.noticeError}`)
    } else {
      ElMessage.success('已作废该评价人的评价，新评价链接已通知本人重新评价')
    }
    // 详情（这行状态要变回待评）与列表（进度/得分列要变）都要重拉
    detail.data = await getPaTaskDetail(detail.data.task.taskId)
    load()
  } catch {
    // 统一提示
  } finally {
    raterVoid.submitting = false
  }
}

const submitVoid = async () => {
  if (!voidDialog.task) {
    return
  }
  const reason = voidDialog.reason.trim()
  if (reason.length < 5 || reason.length > 200) {
    ElMessage.warning('撤回原因需 5–200 字')
    return
  }
  if (voidDialog.task.status === 2 && !voidDialog.force) {
    ElMessage.warning('该任务已完成，请勾选确认后再撤回')
    return
  }
  voidDialog.submitting = true
  try {
    const r = await voidPaTask(voidDialog.task.taskId, {
      reason,
      force: voidDialog.force,
    })
    voidDialog.visible = false
    // 让操作人看到「撤回了什么」，不静默
    const cleared: string[] = []
    if (r.voidedRatingCount > 0) cleared.push(`评级 ${r.voidedRatingCount} 条`)
    if (r.voidedCommentCount > 0) cleared.push(`评语 ${r.voidedCommentCount} 条`)
    const clearedText = cleared.length > 0 ? `，并清除${cleared.join('、')}` : ''
    if (!r.noticeWritten) {
      // 通知失败必须让操作人知道，不能静默
      ElMessage.warning(r.noticeError || '撤回成功，但通知发送失败，请在详情页补发')
    } else if (r.noticeError) {
      // 有通知发全了、也有人因为算不出所属维度被跳过：不能说「都已收到」
      ElMessage.warning(`已撤回${clearedText}，${r.notifiedRaterCount} 位已收到通知。${r.noticeError}`)
    } else {
      ElMessage.success(`已撤回${clearedText}，${r.notifiedRaterCount} 位评价人已收到通知`)
    }
    load()
  } catch {
    // 统一提示
  } finally {
    voidDialog.submitting = false
  }
}

const doResendNotice = async () => {
  if (!detail.data) {
    return
  }
  try {
    const r = await resendPaVoidNotice(detail.data.task.taskId)
    if (r.noticeWritten) {
      ElMessage.success(`补发完成，${r.notifiedRaterCount} 人已通知`)
    } else {
      ElMessage.warning(r.noticeError || '补发未写入新消息（可能此前已发过）')
    }
  } catch {
    // 统一提示
  }
}

onMounted(async () => {
  try {
    periods.value = await listPeriods()
  } catch {
    periods.value = []
  }
  loadDeptTree()
  load()
})
</script>

<style scoped>
.task-manage-page {
  padding: 0;
}

.page-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.filter-card {
  margin-bottom: 16px;
}

.progress-text {
  font-size: 13px;
  color: #4e5969;
}

.progress-bar {
  margin-top: 4px;
}

/* 自评未交只是提示，不用红色：它不阻断出分 */
.self-pending {
  margin-top: 2px;
  font-size: 12px;
  color: #e6a23c;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.muted {
  color: #86909c;
  font-size: 13px;
}

.void-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.void-alert {
  align-items: flex-start;
}

.alert-body ul {
  margin: 6px 0 0;
  padding-left: 18px;
  font-size: 13px;
}

.void-warn {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: #e6a23c;
}

.detail-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.detail-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.detail-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}

/* 补加弹窗的全选复选框（2026-12-30）：和能力项清单之间留一点空隙 */
.add-rater-check-all {
  display: block;
  margin-bottom: 8px;
}
</style>

<!-- 非 scoped：el-dialog 默认 teleport 到 body，scoped 样式够不着它 -->
<style>
.rater-op-dialog .el-dialog__body {
  height: 420px;
  overflow-y: auto;
}
</style>
