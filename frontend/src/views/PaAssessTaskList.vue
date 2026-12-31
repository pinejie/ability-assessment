<template>
  <div class="assess-task-page">
    <div class="page-header">
      <div>
        <h1 class="page-title">发起测评</h1>
        <p class="page-description">
          选择年度、被测人与岗位，直接上级按 OA 组织关系自动带出并锁定；所选岗位的能力模型里配了
          「360 测评人」这一评级主体时，还需要指定 360 测评人。
          被测人只能选已配置岗位部门的人，岗位也随之限定在该部门内。
          系统会生成自评、直接上级、360 三条独立链接，并通过泛微消息推送。
          评价人名单发起后不可追加或替换；名单选错只能撤回后重新发起。
        </p>
      </div>
      <!-- 本页不占菜单，靠「测评任务发起」页的按钮进来，回程也得给一个，否则只能浏览器后退 -->
      <el-button @click="router.push('/pa/assess-task-manage')">返回任务列表</el-button>
    </div>

    <el-card class="form-card">
      <!--
        重新发起（2026-11-25）：从「测评任务发起」列表的已撤回行点进来时，
        把原任务的年度/被测人/岗位/360 名单带出来。这里给一条横幅说明此刻在做什么，
        否则用户看到一份填好的表单，会分不清「这是新发起」还是「在重发那条撤回的」。
      -->
      <el-alert
        v-if="relaunchTaskId"
        class="relaunch-alert"
        type="info"
        :closable="false"
        show-icon
        :title="`正在按任务 #${relaunchTaskId} 重新发起`"
        :description="relaunchDescription"
      >
        <ul v-if="relaunchWarnings.length" class="relaunch-warnings">
          <li v-for="(w, i) in relaunchWarnings" :key="i">{{ w }}</li>
        </ul>
      </el-alert>

      <el-form :model="form" label-width="120px" :disabled="creating">
        <el-form-item label="年度" required>
          <el-select v-model="form.year" placeholder="选择年度" style="width: 220px" @change="onYearChange">
            <el-option v-for="p in openPeriods" :key="p.id" :label="`${p.year} 年度`" :value="p.year" />
          </el-select>
          <span v-if="!openPeriods.length" class="form-hint">当前维度没有进行中的年度，请先在「年度设置」中新增</span>
        </el-form-item>

        <el-form-item label="被测人" required>
          <el-select
            v-model="form.resourceId"
            filterable
            remote
            reserve-keyword
            :remote-method="searchResources"
            :loading="resourceLoading"
            :disabled="!form.year"
            :placeholder="form.year ? resourcePlaceholder : '请先选择年度'"
            no-data-text="没有匹配的人员，换个姓名或拼音试试"
            style="width: 320px"
            @change="onTargetChange"
          >
            <el-option
              v-for="r in resourceOptions"
              :key="r.id"
              :label="formatPerson(r)"
              :value="r.id"
            />
            <!--
              remote 模式下 Element Plus 不展开空的候选面板（useSelect 的 dropdownMenuVisible
              要求 !isRemoteSearchEmpty 或存在 #empty 插槽）。不给这个插槽，点开下拉什么都不会出现，
              用户以为控件坏了；给了才会显示「输入姓名搜索」这类引导。
            -->
            <template #empty>
              <div class="select-empty-hint">{{ resourceEmptyText }}</div>
            </template>
          </el-select>
          <span v-if="hasGenericPost && scopeDeptIds == null" class="form-hint">
            有「全公司通用」岗位，任何部门的人都能发起
          </span>
          <span v-else-if="hasGenericPost" class="form-hint">
            有「全公司通用」岗位，本维度授权分部的人都能发起
          </span>
          <span v-else-if="targetDeptIds.length" class="form-hint">
            只列「已配置岗位」部门的人（共 {{ targetDeptIds.length }} 个部门）
          </span>
          <span v-else-if="postListLoaded && postDeptIds.length" class="form-hint form-hint-warn">
            现有岗位所在的部门都不在本维度授权的分部内，请先在「岗位管理」为本分部的部门建岗位
          </span>
          <span v-else-if="postListLoaded" class="form-hint form-hint-warn">
            当前维度还没有启用中的岗位，请先到「岗位管理」新增
          </span>
        </el-form-item>

        <!--
          不加 required（2026-11-14）：星号的意思是「请你填」，而这一栏是系统按 OA 组织关系带出的，
          用户填不了。它确实卡流程（缺了就没有上级评级），但这个信息由下面的橙色提示
          和按钮侧的「没有直接上级无法发起」来传达，红色星号给不了。
        -->
        <el-form-item label="直接上级">
          <!--
            上级只做展示，不渲染成输入框：readonly 的 input 仍能聚焦并出现文本光标，看起来像坏了；
            而语义上它确实不可改 —— 取值唯一来源是 HrmResource.managerid，后端 create 也会忽略前端传上来的 leader。
          -->
          <div class="leader-readonly">
            <span v-if="leaderDisplay" class="leader-name">{{ leaderDisplay }}</span>
            <span v-else class="leader-empty">{{ leaderLoading ? '正在读取…' : '选择被测人后自动带出' }}</span>
          </div>
          <span class="form-hint">取自泛微组织关系，不可修改</span>
          <span v-if="leader && !leader.leaderResourceId" class="form-hint form-hint-warn">
            请先在泛微补齐该人员的直接上级
          </span>
        </el-form-item>

        <!--
          岗位在此当场选定（2026-11-21 增补）：原先要先到「人员岗位映射」页把人和岗位配一遍，
          那张表只服务于「发起」这一个动作，多一道手续还得单独维护。现在选完就能看到
          「按哪套尺子评、几项、要不要选 360」。
        -->
        <el-form-item label="岗位" required>
          <el-select
            v-model="form.postId"
            filterable
            :loading="postListLoading"
            :disabled="!form.year || !form.resourceId"
            :placeholder="postPlaceholder"
            no-data-text="当前维度还没有启用中的岗位，请先到「岗位管理」新增"
            style="width: 420px"
            @change="onPostChange"
          >
            <el-option
              v-for="p in postChoices"
              :key="p.id"
              :label="p.departmentName ? `${p.departmentName} / ${p.postName}` : `${p.postName}（全公司通用）`"
              :value="p.id"
            />
          </el-select>
          <template v-if="post && post.postId">
            <span class="form-hint">共 {{ post.itemCount }} 个能力项</span>
            <span class="form-hint">权重合计 {{ post.weightTotal }}%</span>
          </template>
          <span v-else-if="postLoading" class="form-hint">正在读取…</span>
        </el-form-item>

        <!--
          逐项选人（2026-11-23）：原先一批 360 测评人要评岗位里全部 360 项。
          实际业务里不同能力项该问的人不一样（「数据分析」问数据组、「客户沟通」问对接的客户部门），
          所以改成一项一组人。

          表格上方不再留「批量套用」栏（2026-11-24 撤）：一行一项、每行自己选人已经是主路径，
          再挂一个批次框反而要人多判断一次「这框里的算不算已选」，且批量落下去之后
          到底有没有逐项改过、哪些没改，界面上看不出来。
        -->
        <el-form-item label="360 测评人">
          <div class="rater360-block">
            <template v-if="rater360Required">
              <!--
                选法切换（2026-12-30）：按项 / 按人。只切视图不动数据，
                底层始终是 rater360Rows（项 → 人），提交与草稿不受视图影响。
              -->
              <div class="rater360-mode-bar">
                <el-radio-group v-model="raterMode" size="small">
                  <el-radio-button value="byItem">按能力项选人</el-radio-button>
                  <el-radio-button value="byRater">先选人再勾项</el-radio-button>
                </el-radio-group>
              </div>

              <!--
                按人视图（2026-12-30）：一行一位测评人，勾他要评的能力项。
                测评人搜索与按项视图共用同一套 searchPeople / knownPeople / formatPerson；
                分管领导/下属由岗位带出的推荐人（suggestedResourceIds）自动进名单并勾好项。
              -->
              <el-table
                v-if="raterMode === 'byRater'"
                :data="raterPersonRows"
                size="small"
                border
                class="rater360-table"
              >
                <el-table-column label="测评人" min-width="200">
                  <template #default="{ row }">
                    <span class="rater-person-name">{{ personLabel(row.resourceId) }}</span>
                    <el-tag
                      v-if="row.autoSource"
                      size="small"
                      type="warning"
                      class="rater-source-tag"
                    >{{ raterSourceLabel(row.autoSource) }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column label="评价的能力项" min-width="380">
                  <template #default="{ row }">
                    <el-checkbox-group
                      v-model="row.itemIds"
                      class="rater-item-checks"
                      @change="onPersonItemsChange(row)"
                    >
                      <!--
                        悬浮显示类别 + 评价主体（2026-12-30 业务方要求）：按项视图里这两样
                        是独立列，按人视图只有项名，悬浮提示补回——「类别｜评价主体」一行看全
                        （岗位模型原文，如「内部客户360」），缺的标「未填写」。
                      -->
                      <el-tooltip
                        v-for="item in rater360Rows"
                        :key="item.itemId"
                        :content="itemRaterTip(item)"
                        placement="top"
                      >
                        <el-checkbox
                          :value="item.itemId"
                          class="rater-item-check"
                        >{{ item.itemName }}</el-checkbox>
                      </el-tooltip>
                    </el-checkbox-group>
                  </template>
                </el-table-column>
                <el-table-column label="操作" width="110" align="center">
                  <template #default="{ row }">
                    <div class="rater-row-actions">
                      <!--
                        全选复选框（2026-12-30 业务方定稿）：勾上=全选，取消=全不选，
                        部分勾选显示半选态。状态从 itemIds 反推，点击走 toggleAllItems。
                        字号与「移除」统一为 12px（样式在 .rater-row-actions 上）。
                      -->
                      <el-checkbox
                        class="rater-row-select-all"
                        :model-value="row.itemIds.length === rater360Rows.length"
                        :indeterminate="row.itemIds.length > 0 && row.itemIds.length < rater360Rows.length"
                        @change="toggleAllItems(row)"
                      >全选</el-checkbox>
                      <!--
                        移除（2026-12-30 业务方定稿）：只对弹窗手动添加的人显示（row.manual），
                        系统带出的分管领导/下属这行根本没有移除按钮。点击带确认弹窗。
                      -->
                      <el-button
                        v-if="row.manual"
                        link
                        type="danger"
                        size="small"
                        @click="removePersonRow(row)"
                      >移除</el-button>
                    </div>
                  </template>
                </el-table-column>
              </el-table>

              <el-table v-else :data="rater360Rows" size="small" border class="rater360-table">
                <el-table-column prop="categoryName" label="类别" width="140">
                  <template #default="{ row }">{{ row.categoryName || '—' }}</template>
                </el-table-column>
                <el-table-column prop="itemName" label="能力项" min-width="180" />
                <!--
                  评价主体（2026-11-24 取代「权重」列）：这一项该问谁，来自岗位模型里
                  「评价主体」那一列的原文 —— 「内部客户360」和「跨部门360」不是一回事，
                  页面必须照抄原文。原文为空（手工新增/老数据）显示「—」，不按
                  rater_leader/rater_360 反推：反推出来的「360 测评人」看着像原文，其实是系统编的。
                -->
                <el-table-column label="评价主体" width="200" show-overflow-tooltip>
                  <template #default="{ row }">
                    {{ row.raterText || '—' }}
                    <!--
                      特殊来源徽标（2026-12-29）：这行的测评人是系统按组织关系带出来的
                      （分管领导=部门矩阵、下属=直接下属），HR 一眼知道预填的依据。
                    -->
                    <el-tag
                      v-if="raterSourceLabel(row.raterSource)"
                      size="small"
                      type="warning"
                      class="rater-source-tag"
                    >{{ raterSourceLabel(row.raterSource) }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column label="测评人" min-width="420">
                  <template #default="{ row }">
                    <!--
                      选中即从候选里消失（2026-12 业务方要求）：候选只列「还没选的人」，
                      点一次只做加法，不会再因为误点一下把已经选好的人取消掉。要再加人重新输入搜索，
                      删人走标签上的 ×。见 optionsForRow 上的说明。
                    -->
                    <el-select
                      v-model="row.resourceIds"
                      :ref="(el: any) => setRaterRef(row, el)"
                      multiple
                      filterable
                      remote
                      :reserve-keyword="false"
                      :remote-method="searchRaters"
                      :loading="raterLoading"
                      :disabled="!form.year"
                      :placeholder="`为「${row.itemName}」选择测评人`"
                      :no-data-text="raterEmptyText"
                      @change="onRaterChange(row)"
                      style="width: 100%"
                    >
                      <el-option
                        v-for="r in optionsForRow(row)"
                        :key="r.id"
                        :label="formatPerson(r)"
                        :value="r.id"
                      />
                      <!--
                        标签文字由这里出：已选的人不在候选列表里，el-select 找不到对应的 el-option
                        取名字，不接管就会显示成裸工号。姓名从 knownPeople 里取（搜到过的人都在里面）。
                      -->
                      <template #label="{ label, value }">
                        {{ personLabel(value, label) }}
                      </template>
                      <template #empty>
                        <div class="select-empty-hint">{{ raterEmptyText }}</div>
                      </template>
                    </el-select>
                  </template>
                </el-table-column>
              </el-table>

              <div class="rater360-summary">
                <!--
                  汇总与提示按当前视图分别出：两种视图看的是同一份数据，
                  但 HR 关心的缺口不一样——按项看「哪项还没人评」，按人看「还没选人」。
                -->
                <template v-if="raterMode === 'byItem'">
                  <span class="form-hint">
                    共 {{ rater360Rows.length }} 个能力项需要 360 评价，
                    当前已给 {{ filledItemCount }} 项选了人，涉及 {{ distinctRaterCount }} 位测评人
                  </span>
                  <span v-if="missingItemNames.length" class="form-hint form-hint-warn">
                    还有 {{ missingItemNames.length }} 项没选人：{{ missingItemNames.join('、') }}
                  </span>
                </template>
                <template v-else>
                  <!--
                    添加测评人（2026-12-30）：按人视图的入口改为弹窗（业务方要求与任务详情页
                    的「添加 360 测评人」同款）——搜人 + 勾能力项 + 确认，一步到位。
                  -->
                  <div class="rater-add-bar">
                    <el-button type="primary" plain size="small" :disabled="!form.year" @click="openRaterAddDialog">
                      ＋ 添加测评人
                    </el-button>
                    <span class="form-hint">
                      共 {{ raterPersonRows.length }} 位测评人，涉及 {{ distinctRaterCount }} 个能力项
                    </span>
                  </div>
                  <span v-if="!raterPersonRows.length" class="form-hint form-hint-warn">
                    还没有测评人：点「添加测评人」新增，或切回「按能力项选人」逐项挑选
                  </span>
                </template>
                <!--
                  草稿状态条（2026-12-26）：改动即自动暂存，误关页面不丢。
                  文案三态与人才发展填写页同款（保存中 / 已自动暂存 HH:mm / 未保存会重试）。
                -->
                <span v-if="draftStateText" class="draft-state" :class="{ 'draft-state-fail': draftFailed }">
                  {{ draftStateText }}
                </span>
              </div>
            </template>
            <span v-else class="rater360-empty-hint">
              所选岗位没有需要 360 评价的能力项，可直接发起
            </span>
          </div>
        </el-form-item>

        <!--
          备注输入框 2026-11-24 撤：手工发起时几乎没人填，填了也只有点开「任务详情」才看得到
          （任务列表页不显示这一列），占一行表单反而让人多判断一次。
          后端字段与展示全部保留 —— 导入能力模型后自动重发任务时，后端会自己写一条
          「能力模型导入后自动重新发起（原任务 #N）」，那是 HR 分辨前后任务的唯一线索，
          删字段会把这条链路一起废掉。要填备注的场景以后走任务详情页补。
        -->

        <el-form-item>
          <el-button type="primary" :loading="creating" :disabled="!canSubmit" @click="submit">
            发起测评
          </el-button>
          <!-- 重新发起时按钮文案要说清楚这次发的是新的一条，不是把旧任务复活 -->
          <span v-if="relaunchTaskId" class="form-hint">
            将新建一条任务，原任务 #{{ relaunchTaskId }} 保持「已撤回」
          </span>
          <span v-if="leader && !leader.leaderResourceId" class="form-hint form-hint-warn">
            没有直接上级无法发起
          </span>
          <span v-else-if="post && !post.postId" class="form-hint form-hint-warn">
            {{ post.message || '请选择岗位' }}
          </span>
          <span v-else-if="rater360Required && missingItemNames.length" class="form-hint form-hint-warn">
            还有 {{ missingItemNames.length }} 个 360 能力项没选测评人
          </span>
        </el-form-item>
      </el-form>

      <!-- 人员预检：把「登不进系统」的人一次性列清楚，避免改一个报一个 -->
      <el-alert
        v-if="precheck && !precheck.ok"
        class="precheck-alert"
        type="error"
        :closable="false"
        show-icon
        title="以下人员无法登录系统，不能参与本次测评"
      >
        <el-table :data="precheck.problems" size="small" border class="precheck-table">
          <el-table-column prop="name" label="姓名" width="120" />
          <el-table-column prop="role" label="角色" width="120" />
          <el-table-column prop="message" label="原因" />
        </el-table>
        <p class="precheck-hint">
          评价链接按「登录人必须是评价人本人」校验，登不进系统的人拿到链接也提交不了。
          请先在泛微中补齐 OA 登录名或调整人员状态，改完后重新预检。
        </p>
      </el-alert>
    </el-card>

    <!-- 发起结果：每人一条专属链接（手工验证用；正式使用走消息推送） -->
    <el-card v-if="result" class="result-card">
      <template #header>
        <div class="result-head">
          <span>
            任务已发起（任务号 {{ result.taskId }}，能力项 {{ result.itemCount }} 个，
            360 测评人 {{ result.rater360Count }} 位）
          </span>
          <el-button link type="primary" @click="copyAll">复制全部链接</el-button>
        </div>
      </template>
      <el-table :data="result.raters" border>
        <el-table-column label="角色" width="120">
          <template #default="{ row }">{{ RATER_TYPE_NAMES[row.raterType] || row.raterType }}</template>
        </el-table-column>
        <el-table-column prop="raterName" label="评价人" width="140" />
        <el-table-column label="待评项数" width="110" align="right">
          <template #default="{ row }">{{ row.itemCount == null ? '全部项' : `${row.itemCount} 项` }}</template>
        </el-table-column>
        <el-table-column label="消息" width="110">
          <template #default="{ row }">
            <el-tag v-if="skippedOf(row.raterResourceId)" type="danger" size="small">未发送</el-tag>
            <el-tag v-else type="success" size="small">已推送</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="专属链接">
          <template #default="{ row }">
            <el-input :model-value="fillUrl(row.accessToken)" readonly>
              <template #append>
                <el-button @click="copyOne(row.accessToken)">复制</el-button>
              </template>
            </el-input>
          </template>
        </el-table-column>
      </el-table>
      <!--
        直接上级被合并的说明（2026-12-29）：360 名单里勾了上级时，发起侧自动把他的项
        并进上级评价链接。用 info 级而不是 toast —— HR 需要知道「少了一位 360 是正常的」。
      -->
      <el-alert
        v-if="result.leaderMergedNotice"
        class="result-warning"
        type="info"
        :closable="false"
        show-icon
        :title="result.leaderMergedNotice"
      />
      <!--
        漏发说明单独一块、放在链接表格下面而不是只弹一条 toast：
        toast 会消失，而「这几个人没收到消息，得手工转达」是需要当场处理的事，
        用户往往还要照着这份名单去复制链接。
      -->
      <el-alert
        v-if="result.noticeError"
        class="result-warning"
        type="warning"
        :closable="false"
        show-icon
        title="有评价人没收到消息"
      >
        <div class="result-warning-body">{{ result.noticeError }}</div>
        <div v-if="skippedNames" class="result-warning-names">未发送：{{ skippedNames }}</div>
      </el-alert>
      <p class="result-hint">
        链接只对该评价人登录账号有效（服务端校验登录人 == 评价人），转发给别人也提交不了。
        消息按评价人本人所属维度推送 —— 跨维度的人会走他自己那套系统。
        未发送的评价人请复制链接手工转达。
      </p>
      <div class="result-actions">
        <el-button type="primary" @click="router.push('/pa/assess-task-manage')">查看任务进度</el-button>
        <el-button @click="startAnother">再发起一个</el-button>
      </div>
    </el-card>

    <!--
      添加测评人弹窗（2026-12-30，按人视图）：与任务详情页「添加 360 测评人」同款交互 ——
      搜人（ResourceAutocomplete）+ 勾能力项（带全选）+ 确认。确认即写回底层
      rater360Rows（项 → 人），表格与提交数据同步更新；不与任何后端接口交互，
      纯前端把「这个人评哪些项」一次填齐。
    -->
    <el-dialog
      v-model="raterAddDialog.visible"
      title="添加 360 测评人"
      width="560px"
      :close-on-click-modal="false"
      class="rater-op-dialog"
    >
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="评价人" required>
          <ResourceAutocomplete
            v-model="raterAddDialog.resourceId"
            placeholder="搜索姓名选择 360 测评人"
            reset-on-select
            style="width: 100%"
            @change="(_id, res) => { raterAddDialog.resourceName = res?.lastname ?? '' }"
          />
        </el-form-item>
        <el-form-item label="指派能力项（至少选 1 项）" required>
          <div v-if="!rater360Rows.length" class="add-rater-hint">该岗位没有需要 360 评价的能力项</div>
          <template v-else>
            <!-- 全选复选框：勾上=全部指派，取消=清空，与详情页补加弹窗同款 -->
            <el-checkbox
              class="add-rater-check-all"
              :model-value="raterAddDialog.itemIds.length === rater360Rows.length"
              :indeterminate="raterAddDialog.itemIds.length > 0 && raterAddDialog.itemIds.length < rater360Rows.length"
              @change="toggleAllRaterAddDialogItems"
            >全选</el-checkbox>
            <el-checkbox-group v-model="raterAddDialog.itemIds">
              <div class="add-rater-items">
                <el-checkbox
                  v-for="it in rater360Rows"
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
            <li>确认后该人员进入下方测评人名单，勾了几项就评几项</li>
            <li>发起后他将收到邀请消息（含专属评价链接），任务进度分母加一人</li>
          </ul>
        </div>
      </el-alert>
      <template #footer>
        <el-button @click="raterAddDialog.visible = false">取消</el-button>
        <el-button
          type="primary"
          :disabled="!raterAddDialog.resourceId || raterAddDialog.itemIds.length === 0"
          @click="confirmRaterAddDialog"
        >确认添加</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createPaTask,
  deletePaTaskDraft,
  getPaLeader,
  getPaPost,
  getPaRelaunchDraft,
  getPaTaskDraft,
  precheckPaTask,
  relaunchPaTask,
  savePaTaskDraft,
} from '@/api/paTask'
import { listPeriods } from '@/api/assessPeriod'
import { listPaPosts } from '@/api/paPost'
import { getCurrentDimensionScope } from '@/api/assessDimension'
import ResourceAutocomplete from '@/components/ResourceAutocomplete.vue'
import request from '@/utils/request'
import { getToken } from '@/utils/auth'
import { DIMENSION_STORAGE_KEY } from '@/utils/dimensionKey'
import type {
  PaLeaderInfo,
  PaPostInfo,
  PaPrecheckResult,
  PaRelaunchDraft,
  PaRelaunchPerson,
  PaTaskCreateResult,
  PaTaskDraftInfo,
  PaTaskDraftPayload,
} from '@/types/paTask'
import type { PaPostVO } from '@/types/paPost'
import type { PeriodItem } from '@/types/common'

interface ResourceOption {
  id: number
  lastname: string
  /** 泛微部门 ID：被测人必须与所选岗位同部门（后端 ERR_POST_DEPT_MISMATCH 兜底） */
  departmentId?: number
  departmentName?: string
  companyName?: string
}

const RATER_TYPE_NAMES: Record<string, string> = { SELF: '自评', LEADER: '直接上级', RATER360: '360 测评人' }

const router = useRouter()
const route = useRoute()

/**
 * 重新发起：从列表页带过来的原任务号（`?fromTask=123`）。
 *
 * <p>有它时页面在加载完之后去读预填数据，把原任务的年度/被测人/岗位/360 名单摆出来；
 * 没有它就是普通的「发起测评」，行为与从前完全一致。
 * 真正提交时走 `POST /{id}/relaunch`，让后端回填「旧任务被谁替代」。</p>
 */
const relaunchTaskId = ref<number | null>(null)
/** 原配置里带不出来的部分，后端用中文说明，原样展示 */
const relaunchWarnings = ref<string[]>([])
/** 原任务已被重新发起过时的新任务号 */
const relaunchReplacedBy = ref<number | null>(null)

const relaunchDescription = computed(() => {
  const base = '下面已按原任务填好，可直接发起；要改哪一项都可以改。'
  return relaunchReplacedBy.value
    ? `${base}注意：这条任务此前已经被重新发起过一次（新任务 #${relaunchReplacedBy.value}）。`
    : base
})

const periods = ref<PeriodItem[]>([])

/** 一个 360 能力项上的选人行（发起页表格的一行） */
interface Rater360Row {
  itemId: number
  itemName: string
  categoryName: string | null
  /** 评价主体说明原文（岗位模型里的写法）；没填为 null，页面显示「—」 */
  raterText: string | null
  /** 特殊 360 来源（sql/89）：0=无 1=分管领导 2=下属 3=两者，只用于徽标显示 */
  raterSource: number
  resourceIds: number[]
}

/** 来源徽标文案：标记不为 0 时显示在评价主体原文旁边 */
const raterSourceLabel = (source: number): string => {
  if (source === 1) return '分管领导'
  if (source === 2) return '下属'
  if (source === 3) return '分管领导+下属'
  return ''
}

/**
 * 按人视图能力项的悬浮提示（2026-12-30）：「类别：X｜评价主体：Y」单行格式（业务方定稿），
 * 缺的标「未填写」。类别与评价主体在按项视图是独立列，按人视图只有项名，靠这里补回上下文。
 */
const itemRaterTip = (item: Rater360Row): string => {
  const category = item.categoryName || '未填写'
  const raterText = item.raterText || '未填写'
  return `类别：${category}｜评价主体：${raterText}`
}

/**
 * 选人视图（2026-12-30）：byItem=按项选人（一行一项），byRater=按人选项（一行一人）。
 * 固定默认按项：行为可预期，老用户不用重新适应。只影响展示与录入方式，
 * 底层数据始终是 rater360Rows（项 → 人），提交/草稿/校验与视图无关。
 */
const raterMode = ref<'byItem' | 'byRater'>('byItem')

/**
 * 按人视图的一行：一位测评人 + 他要评的能力项。
 *
 * <p>勾选态不是独立数据：行的 itemIds 从底层 rater360Rows 反推
 * （「该项的 resourceIds 里有他」即勾上），勾/取消都写回 rater360Rows。
 * 提交、草稿、missingItemNames 全都读底层，按人视图只是它的另一种摆法。</p>
 */
interface RaterPersonRow {
  resourceId: number
  /** 系统推荐来源（分管领导/下属）：有值显示徽标 */
  autoSource: number
  /** 是否通过「添加测评人」弹窗手动加入：只有 manual 行才显示移除按钮 */
  manual: boolean
  itemIds: number[]
}

/**
 * 显式加入按人视图名单的人（2026-12-30），按加入顺序排。
 *
 * <p>为什么不能只靠「出现在某项 resourceIds 里」推导行：刚添加、还没勾任何项的人
 * 在数据里不存在，行会凭空消失，看起来像没加上。这份名单兜住零勾选的人；
 * 系统推荐人（分管领导/下属）由 syncAddedRaters 一并收进来，取消全部勾选后行也不丢。</p>
 */
const addedRaterIds = ref<number[]>([])

/**
 * 通过「添加测评人」弹窗手动加入的人（2026-12-30）。
 *
 * <p>与 addedRaterIds 分开记：addedRaterIds 是「所有出现在按人视图的人」
 * （含系统推荐），manualRaterIds 是「HR 自己加的」。移除按钮只认后者 ——
 * 系统带出的分管领导/下属不允许移除（业务方 2026-12-30 要求）。</p>
 */
const manualRaterIds = ref<number[]>([])

/** 把数据里出现（但不在显式名单里）的人收进名单，保持已有顺序 */
const syncAddedRaters = () => {
  rater360Rows.value.forEach(r => r.resourceIds.forEach(id => {
    if (!addedRaterIds.value.includes(id)) {
      addedRaterIds.value.push(id)
    }
  }))
}

/** 按人视图的行：显式名单 + 数据反推，人名来自 knownPeople（搜到过/带出过的人都在） */
const raterPersonRows = computed<RaterPersonRow[]>(() => {
  // 来源徽标：某人在带 raterSource 标记的项的 resourceIds 里，就带上那个标记
  const sourceOf = new Map<number, number>()
  for (const row of rater360Rows.value) {
    if (!row.raterSource) {
      continue
    }
    for (const id of row.resourceIds) {
      // 同一人可能是多项的推荐人（3=两者），取最大标记
      sourceOf.set(id, Math.max(sourceOf.get(id) ?? 0, row.raterSource))
    }
  }
  // 先显式名单（加入顺序），再补数据里有但名单没有的（理论不出现，防御一下）
  const ordered = [...addedRaterIds.value]
  rater360Rows.value.forEach(r => r.resourceIds.forEach(id => {
    if (!ordered.includes(id)) {
      ordered.push(id)
    }
  }))
  return ordered.map(resourceId => ({
    resourceId,
    autoSource: sourceOf.get(resourceId) ?? 0,
    manual: manualRaterIds.value.includes(resourceId),
    itemIds: rater360Rows.value.filter(r => r.resourceIds.includes(resourceId)).map(r => r.itemId),
  }))
})

/**
 * 按人视图勾项变化：把勾选态写回底层 rater360Rows。
 *
 * <p>el-checkbox-group 的 v-model 已把新勾选数组写进行对象，这里对每个能力项
 * 双向增删对应项的 resourceIds。走 push/splice 原地改 —— rater360Rows 的行对象
 * 被按项视图的下拉直接 v-model 绑定，重建数组会让那一侧的标签状态闪一下。</p>
 */
const onPersonItemsChange = (row: RaterPersonRow) => {
  for (const r of rater360Rows.value) {
    const has = r.resourceIds.includes(row.resourceId)
    const checked = row.itemIds.includes(r.itemId)
    if (has === checked) {
      continue
    }
    if (checked) {
      r.resourceIds.push(row.resourceId)
    } else {
      const idx = r.resourceIds.indexOf(row.resourceId)
      if (idx >= 0) r.resourceIds.splice(idx, 1)
    }
  }
}

/**
 * 行内「全选」复选框（2026-12-30 业务方定稿）：勾上=全选，取消=全不选，
 * 部分勾选显示半选态。状态由 :model-value 从 itemIds 反推，点击切满/清空。
 */
const toggleAllItems = (row: RaterPersonRow) => {
  const allChecked = row.itemIds.length === rater360Rows.value.length
  row.itemIds = allChecked ? [] : rater360Rows.value.map(r => r.itemId)
  onPersonItemsChange(row)
}

/**
 * 移除测评人（2026-12-30）：先弹确认框（业务方要求），确认后从名单和数据里一起删。
 * 与按项视图标签上的 × 同语义 —— 只是删「这次发起的名单」，不动任何任务数据。
 * 只允许移除手动添加的人（manual 行）；系统带出的按钮根本不渲染，这里再兜一道。
 */
const removePersonRow = async (row: RaterPersonRow) => {
  if (!row.manual) {
    ElMessage.warning('系统按组织关系带出的人员，不能移除')
    return
  }
  const name = personLabel(row.resourceId)
  const itemCount = row.itemIds.length
  try {
    await ElMessageBox.confirm(
      `确定移除测评人 ${name} 吗？${itemCount > 0 ? `他将从已勾的 ${itemCount} 个能力项中撤出，` : ''}不再参与本次 360 评价。`,
      '移除测评人',
      { confirmButtonText: '移除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return // 点了取消 / 关闭
  }
  const idx = addedRaterIds.value.indexOf(row.resourceId)
  if (idx >= 0) addedRaterIds.value.splice(idx, 1)
  const midx = manualRaterIds.value.indexOf(row.resourceId)
  if (midx >= 0) manualRaterIds.value.splice(midx, 1)
  for (const r of rater360Rows.value) {
    const at = r.resourceIds.indexOf(row.resourceId)
    if (at >= 0) r.resourceIds.splice(at, 1)
  }
}

/**
 * 按人视图的添加弹窗（2026-12-30，与任务详情页「添加 360 测评人」同款）：
 * 搜人 + 勾能力项 + 确认，一步把「这个人评哪些项」填齐。确认即写回底层
 * rater360Rows，表格与提交数据同步更新。纯前端操作，不碰任何后端接口。
 */
const raterAddDialog = reactive({
  visible: false,
  /** ResourceAutocomplete 的 v-model 语义是 undefined（未选） */
  resourceId: undefined as number | undefined,
  resourceName: '',
  itemIds: [] as number[],
})

const openRaterAddDialog = () => {
  raterAddDialog.resourceId = undefined
  raterAddDialog.resourceName = ''
  raterAddDialog.itemIds = []
  raterAddDialog.visible = true
}

/** 弹窗的全选复选框：勾上=全部指派，取消=清空（@change 直接带目标态） */
const toggleAllRaterAddDialogItems = (checked: boolean | string | number) => {
  raterAddDialog.itemIds = checked ? rater360Rows.value.map(r => r.itemId) : []
}

/**
 * 确认添加：两条拦截（2026-12-30 业务方要求）+ 写名单 + 写底层数据。
 * ① 直接上级不允许加：上级有专属评价链接（评全部项），混进 360 名单会被合并逻辑处理，容易糊涂；
 * ② 已在名单的人不允许重复添加。
 * 都拦在确认这一步且弹窗不关，让人重新选；通过后记入 manualRaterIds（可移除的凭据）。
 */
const confirmRaterAddDialog = () => {
  const resourceId = raterAddDialog.resourceId
  if (!resourceId) {
    return
  }
  if (leader.value?.leaderResourceId && resourceId === leader.value.leaderResourceId) {
    ElMessage.warning('直接上级不需要加入 360 测评人：系统会生成上级专属评价链接（评全部能力项）')
    return
  }
  if (addedRaterIds.value.includes(resourceId)) {
    ElMessage.warning('该人员已在测评人名单中，如需调整请直接在表格里勾改能力项')
    return
  }
  addedRaterIds.value.push(resourceId)
  manualRaterIds.value.push(resourceId)
  const checked = new Set(raterAddDialog.itemIds)
  for (const r of rater360Rows.value) {
    if (checked.has(r.itemId) && !r.resourceIds.includes(resourceId)) {
      r.resourceIds.push(resourceId)
    }
  }
  ElMessage.success(`已添加测评人，指派 ${raterAddDialog.itemIds.length} 个能力项`)
  raterAddDialog.visible = false
}

const form = reactive({
  year: null as number | null,
  resourceId: null as number | null,
  postId: null as number | null,
})

/** 逐项选人的结果：选完岗位后按岗位的 360 项铺开（2026-11-23） */
const rater360Rows = ref<Rater360Row[]>([])

const resourceOptions = ref<ResourceOption[]>([])
const raterOptions = ref<ResourceOption[]>([])
const resourceLoading = ref(false)
const raterLoading = ref(false)
/** 360 下拉当前的搜索词：空的时候不能显示「没有匹配的人员」——那还没搜过 */
const raterKeyword = ref('')

/** 直接上级：只读展示，取值来自被测人档案（OA 组织关系） */
const leader = ref<PaLeaderInfo | null>(null)
const leaderLoading = ref(false)

/** 可选岗位（当前维度启用中的），发起页当场选 */
const postOptions = ref<PaPostVO[]>([])
const postListLoading = ref(false)
const postListLoaded = ref(false)

/** 所选岗位的能力模型信息：决定「360 测评人」是否必填 */
const post = ref<PaPostInfo | null>(null)
const postLoading = ref(false)

const creating = ref(false)
const precheck = ref<PaPrecheckResult | null>(null)
const result = ref<PaTaskCreateResult | null>(null)

const openPeriods = computed(() => periods.value.filter(p => p.status === 0))

const leaderDisplay = computed(() => {
  const info = leader.value
  if (!info || !info.leaderResourceId) {
    return ''
  }
  return info.deptName ? `${info.leaderName}（${info.deptName}）` : info.leaderName || ''
})

/**
 * 「360 测评人」必填与否由岗位模型决定（口径 #9：前端必填、后端不硬拦）：
 * 岗位里一个配了 360 主体的能力项都没有时，选 360 是没有意义的多余动作。
 */
const rater360Required = computed(() => (post.value?.rater360ItemCount ?? 0) > 0)

/** 已经选了人的 360 项数 */
const filledItemCount = computed(() => rater360Rows.value.filter(r => r.resourceIds.length > 0).length)

/** 一个没选人的 360 项名：发起前必须清零，否则后端要按项校验、必然退回 */
const missingItemNames = computed(() =>
  rater360Rows.value.filter(r => r.resourceIds.length === 0).map(r => r.itemName)
)

/** 本次涉及多少位不同的测评人（同一人可评多项，只发一条链接） */
const distinctRaterCount = computed(() => {
  const set = new Set<number>()
  rater360Rows.value.forEach(r => r.resourceIds.forEach(id => set.add(id)))
  return set.size
})

/** 上级未带出时不允许发起：后端同样会拒，这里提前拦住，省一轮报错 */
const canSubmit = computed(() => {
  if (!form.year || !form.resourceId) {
    return false
  }
  if (!leader.value?.leaderResourceId) {
    return false
  }
  if (!form.postId) {
    return false
  }
  if (post.value && !post.value.postId) {
    return false
  }
  if (rater360Required.value && missingItemNames.value.length > 0) {
    return false
  }
  return true
})

/**
 * 被测人的候选范围 = 有启用岗位的部门（2026-11-22），存在通用岗位时放宽到维度授权全部部门。
 *
 * 发起一次测评，本质是「拿这套尺子评这个人」。只配了 A 部门的岗位时，
 * 从全量 2307 人里挑人只会挑出 B 部门的人，然后按 A 部门的模型算分 —— 报告上部门与岗位
 * 对不上，等级也没有业务含义。所以候选先按部门收窄，岗位下拉再跟着所选人的部门收窄。
 *
 * 但「全公司通用」岗位（sql/63）不属于任何部门，它的候选人范围就是维度授权的全部部门 ——
 * 否则一个通用岗位在「有岗位的部门」里一个都匹配不上，候选人被清空，通用岗位等于用不了。
 */
const postDeptIds = computed(() =>
  Array.from(new Set(
    postOptions.value
      .map(p => p.departmentId)
      // 全公司通用岗位的 departmentId 是 null（不绑定任何部门）：
      // 放进「可选人部门」集合只会让 filter 永远匹配不到人，把候选人清空。
      .filter((id): id is number => id != null),
  )),
)

/** 是否有启用中的通用岗位：有的话候选人不再按「有岗位的部门」收窄 */
const hasGenericPost = computed(() => postOptions.value.some(p => p.departmentId == null))

/**
 * 本维度授权的部门（来自「维度设置 → 授权分部」）。
 *
 * 一座岗位只要部门还留在维度里就还能用，但人选不能越出维度的组织范围 ——
 * 授权分部之外的部门里的人，本来就进不了这个维度，评了也看不到自己的报告。
 */
const scopeDeptIds = ref<number[] | null>(null)

/**
 * 被测人候选部门 = 有启用岗位的部门 ∩ 维度授权部门；
 * 存在全公司通用岗位时，不再按「有岗位的部门」收窄，直接用维度授权部门（不限则不限）。
 *
 * 取交集而不是只用授权部门：岗位是发起环节的必填项，人所在的部门没有岗位，
 * 选完人岗位下拉就是空的，等于走到死路；反过来只用岗位部门也不够 ——
 * 岗位是存量数据，可能是在维度收窄之前建到外分部去的，那正是一条越权入口。
 *
 * 通用岗位把「没岗位的部门」这条死路解开了：任何部门的人都能用通用岗位发起，
 * 所以候选人放宽到整个授权范围。没有通用岗位时行为与之前完全一致。
 */
const targetDeptIds = computed(() => {
  if (hasGenericPost.value) {
    // scopeDeptIds 为 null 表示本维度不限分部；这时也不能返回空数组（会被当成「没有部门」发出去）
    return scopeDeptIds.value ?? []
  }
  const postDepts = postDeptIds.value
  if (scopeDeptIds.value == null) {
    return postDepts
  }
  const allowed = new Set(scopeDeptIds.value)
  return postDepts.filter(id => allowed.has(id))
})

/** 所选被测人的部门（选人时从候选项里取，候选项会随搜索变化，必须存下来） */
const targetDeptId = ref<number | null>(null)

/**
 * 岗位候选：这个部门的岗位 + 全部通用岗位；没选人时不出（禁用）。
 *
 * 通用岗位排后面：同一个岗位名如果本部门也建了一份，用户多半想用的是本部门那份。
 */
const postChoices = computed(() => {
  if (targetDeptId.value == null) {
    return []
  }
  const own = postOptions.value.filter(p => p.departmentId === targetDeptId.value)
  const generic = postOptions.value.filter(p => p.departmentId == null)
  return [...own, ...generic]
})

const resourcePlaceholder = computed(() => {
  if (!postListLoaded.value) {
    return '正在读取岗位配置…'
  }
  // 有通用岗位时哪个部门的人都能发起，不再说「限已配置岗位的部门」
  if (hasGenericPost.value) {
    return scopeDeptIds.value == null ? '输入姓名搜索' : '输入姓名搜索（限本维度授权的分部）'
  }
  return targetDeptIds.value.length ? '输入姓名搜索（限已配置岗位的部门）' : '当前没有启用中的岗位，无法选人'
})

const postPlaceholder = computed(() => {
  if (!form.year) {
    return '请先选择年度'
  }
  if (!form.resourceId) {
    return '请先选择被测人'
  }
  if (postChoices.value.length) {
    return '选择该人员本次测评使用的岗位'
  }
  return hasGenericPost.value ? '当前没有启用中的岗位' : '该人员所在部门没有启用中的岗位'
})

const loadPeriods = async () => {
  periods.value = await listPeriods()
  if (form.year == null && openPeriods.value.length > 0) {
    form.year = openPeriods.value[0].year
  }
}

/** 岗位下拉：只取当前维度启用中的岗位，停用的不应再出现在发起页 */
const loadPosts = async () => {
  postListLoading.value = true
  try {
    postOptions.value = await listPaPosts()
  } catch {
    postOptions.value = []
  } finally {
    postListLoading.value = false
    postListLoaded.value = true
  }
}

const clearLeader = () => {
  leader.value = null
}

/**
 * 清空逐项选人的结果。
 *
 * <p>不保留「上次给谁选过」是刻意的：换岗位后能力项 ID 全变了，
 * 留着上一套的行只会让人以为选过、实际提交的是空。
 * 按人视图的显式名单（addedRaterIds）跟着清 —— 它兜的就是这套行。</p>
 */
const resetRater360 = () => {
  rater360Rows.value = []
  addedRaterIds.value = []
  manualRaterIds.value = []
}

const onYearChange = () => {
  form.resourceId = null
  form.postId = null
  resetRater360()
  resourceOptions.value = []
  targetDeptId.value = null
  clearLeader()
  post.value = null
}

/**
 * 换人要把岗位与 360 名单一起清掉。岗位是「这次评谁、按哪套尺子」的一部分，
 * 留着上一个人的岗位，很容易在下一个人身上直接点「发起测评」而没注意岗位没换 ——
 * 评错尺子的代价远大于重新选一次下拉。
 *
 * 部门也要一起换：岗位候选按部门收窄，上一个人的部门留着会让下拉列出别人部门的岗位。
 */
const onTargetChange = async (resourceId: number | null) => {
  clearLeader()
  post.value = null
  // 换被测人时岗位还没选，不会触发 onPostChange；但推荐人依赖被测人（分管领导/下属按他算），
  // 先选岗位后换人的顺序里岗位要重新拉 —— 置空前记住旧岗位（岗位候选会随部门收窄，
  // 新部门下旧岗位不在候选里时这条重拉结果会被丢弃，行为与旧版一致）
  const previousPostId = form.postId
  form.postId = null
  resetRater360()
  targetDeptId.value = resourceOptions.value.find(r => r.id === resourceId)?.departmentId ?? null
  if (previousPostId
      && postChoices.value.some(p => p.id === previousPostId)) {
    form.postId = previousPostId
    await onPostChange(previousPostId)
  }
  if (!resourceId) {
    return
  }
  leaderLoading.value = true
  try {
    leader.value = await getPaLeader(resourceId)
  } catch {
    clearLeader()
  } finally {
    leaderLoading.value = false
  }
}

/**
 * 选了岗位才去取能力模型：决定「360 测评人」是否必填、权重合计够不够 100%。
 *
 * <p>拿到岗位的 360 项后按项铺开表格（2026-11-23）：每项一行、各自选人。
 * 换岗位必须重铺，项 ID 变了，旧行留着会提交到不存在的项上。</p>
 */
const onPostChange = async (postId: number | null) => {
  resetRater360()
  post.value = null
  if (!postId) {
    return
  }
  postLoading.value = true
  try {
    // 带上被测人：分管领导/下属类 360 项要按他的部门矩阵和下属关系算推荐人（2026-12-29）
    post.value = await getPaPost(postId, form.resourceId ?? undefined)
  } catch {
    post.value = null
  } finally {
    postLoading.value = false
  }
  // 推荐人先记进 knownPeople：remote 下拉只渲染当次搜索结果，不记的话
  // 预填进去的 id 在标签上会退化成裸工号（与「套用到全部项」的坑同源）
  for (const item of post.value?.rater360Items ?? []) {
    const ids = item.suggestedResourceIds ?? []
    const names = item.suggestedNames ?? []
    ids.forEach((id, i) => {
      if (!knownPeople.value.has(id)) {
        knownPeople.value.set(id, { id, lastname: names[i] ?? String(id) })
      }
    })
  }
  rater360Rows.value = (post.value?.rater360Items ?? []).map(item => ({
    itemId: item.itemId,
    itemName: item.itemName,
    categoryName: item.categoryName,
    raterText: item.raterText ?? null,
    raterSource: item.raterSource ?? 0,
    resourceIds: [...(item.suggestedResourceIds ?? [])],
  }))
}

/**
 * 人员搜索：复用 /search/resources（支持姓名与拼音，已带部门名与公司名）。
 *
 * 被测人只搜「有启用岗位的部门 ∩ 维度授权部门」（departmentIds，2026-11-22 起，
 * 2026-11-23 加上授权范围）——发起测评是「用这个部门的尺子评这个部门的人」，
 * 候选不该越过岗位配置的范围，更不该越过维度的组织范围。
 * 360 测评人不传部门：跨部门互评本来就是 360 的语义，收窄反而把有用的评价人挡在外面。
 *
 * 空关键词一律清空列表、不发请求：两个下拉都是「输入才出人」。
 * （原先把「选完一个自动清空搜索词」也当成搜索信号补一页默认名单，
 * 那页人跟本次测评无关，纯噪音，2026-11-23 一并去掉。）
 */

/**
 * 搜到过的人（id → 候选行），只用于「套用到全部项」之后把名字显示出来。
 *
 * <p>Element Plus 的 remote 下拉只渲染当次搜索结果；一次套用会往十几行里写入一批
 * 从未在该行下拉里出现过的 id，Vue 拿不到对应 option，标签就会退化成裸 ID。
 * 所以把搜到过的人记下来，渲染时把这几个补进该行的候选。</p>
 */
const knownPeople = ref(new Map<number, ResourceOption>())

const rememberPeople = (list: ResourceOption[]) => {
  list.forEach(r => knownPeople.value.set(r.id, r))
}

const searchPeople = async (
  keyword: string,
  target: typeof resourceOptions,
  loading: typeof resourceLoading,
  options: { departmentIds?: number[] } = {}
) => {
  const kw = keyword?.trim() ?? ''
  if (!kw) {
    target.value = []
    return
  }
  loading.value = true
  try {
    const params: Record<string, string | number> = {
      keyword: kw,
      pageNum: 1,
      pageSize: 30,
    }
    // 数组按 Spring 的 List<Long> 绑定格式传（逗号分隔），axios 默认序列化成 a[]=1&a[]=2 收不到
    if (options.departmentIds?.length) {
      params.departmentIds = options.departmentIds.join(',')
    }
    const page = await request.get<{
      list: {
        id: number
        lastname: string
        departmentid?: number
        departmentName?: string
        companyName?: string
      }[]
    }>('/search/resources', { params })
    target.value = page.list.map(r => ({
      id: r.id,
      lastname: r.lastname,
      departmentId: r.departmentid || undefined,
      departmentName: r.departmentName || undefined,
      companyName: r.companyName || undefined,
    }))
    // 搜到过就记住：remote 下拉只渲染当次结果，跨行套用时要靠这份缓存把名字显示出来
    rememberPeople(target.value)
  } catch {
    target.value = []
  } finally {
    loading.value = false
  }
}

/**
 * 下拉里的人员展示：姓名（公司·部门）。同名的人靠括号部分区分，公司必须有 ——
 * 光看部门不够，「财务部」「销售部」这类名字在多家子公司都存在。两者都缺时退回纯姓名。
 */
const formatPerson = (r: ResourceOption) => {
  const org = [r.companyName, r.departmentName].filter(Boolean).join('·')
  return org ? `${r.lastname}（${org}）` : r.lastname
}

const searchResources = (kw: string) =>
  searchPeople(kw, resourceOptions, resourceLoading, { departmentIds: targetDeptIds.value })

/**
 * 360 测评人不传部门、也不传 allowEmpty：跨部门互评本就是 360 的语义，
 * 而预拉一页「按姓名排序的前 30 人」跟本次测评毫无关系，纯噪音 ——
 * 和测评报告的搜索框一样，输入姓名/拼音才出人。
 */
const searchRaters = (kw: string) => {
  raterKeyword.value = kw?.trim() ?? ''
  searchPeople(kw, raterOptions, raterLoading)
}

/**
 * 某一行的候选：当次搜索结果里**本行还没选**的人。
 *
 * <p>业务方 2026-12 的反馈：多选下拉里点一下选中、再点一下取消，选人时手一抖就把刚选好的人
 * 点没了，跟单选（选完列表就收起）的手感对不上。改成「选中即从候选消失、点一次只做加法」，
 * 要再加人重新输入搜索 —— 和上下文里的单选框、维度管理页的人员框同一套手感。</p>
 *
 * <p>代价与配套：已选的人不再是 el-option，el-select 也就无法据此取标签文字，标签会退化成
 * 裸工号。所以模板里必须用 #label 插槽 + personLabel 自己出文字，姓名来自 knownPeople
 * （searchPeople 搜到人时记进去）。这两处是一套的，去掉任一处标签就变成数字。</p>
 */
const optionsForRow = (row: Rater360Row): ResourceOption[] =>
  raterOptions.value.filter(r => !row.resourceIds.includes(r.id))

/** 候选人名：优先用记住的姓名，其次用 option 的 label，都没有才退回工号 */
const personLabel = (id: number, fallback?: string) => {
  const person = knownPeople.value.get(id)
  return person ? formatPerson(person) : fallback || String(id)
}

/**
 * 选中一人后立刻把下拉收起（2026-12-11 业务方要求，对齐 IDP 责任人框的手感）：
 * 多选模式下选完人搜索词被自动清空，空面板会挂着「输入姓名或拼音搜索」提示不消失，
 * 看着像没选上。收起后要再加人就重新点输入框搜 —— select 实例按行记在 Map 里。
 */
const raterSelectRefs = new Map<number, { blur: () => void; focus: () => void }>()
const setRaterRef = (row: Rater360Row, el: unknown) => {
  if (el) raterSelectRefs.set(row.itemId, el as { blur: () => void; focus: () => void })
  else raterSelectRefs.delete(row.itemId)
}
const onRaterChange = (row: Rater360Row) => {
  raterSelectRefs.get(row.itemId)?.blur()
  raterKeyword.value = ''
  raterOptions.value = []
  // 连续选人（2026-12-29）：收面板后把光标还回输入框。focus 只聚焦不展开下拉，
  // 用户直接打字就会触发 remote 搜索弹候选，不用再拿鼠标点一次输入框。
  // blur 内部同步改 DOM，nextTick 等 DOM 稳定后 focus 才不会被同一帧的更新吞掉。
  nextTick(() => raterSelectRefs.get(row.itemId)?.focus())
}

/**
 * 下拉空面板的话分三种，别说错：
 * 1. 还没搜过 —— 教他怎么开始；
 * 2. 搜到了但候选被本行过滤光（搜到的人本来就都选过了）—— 别说「没有匹配」误导人；
 * 3. 真的搜不到 —— 换个词。
 *
 * 不需要按行算：能走到空面板，就说明这一行的候选已经空了；第 2 种的条件只看搜索有没有命中。
 */
// ================================================================ 发起草稿（2026-12-26）

/**
 * 「改一下存一下」：与人才发展填写页同一套体验（签名比对 + 500ms 防抖 + 失败提示）。
 *
 * <p>什么时候存：年度/被测人/岗位/任何一行 360 选人变化后 500ms。payload 里带姓名，
 * 恢复时标签不用反查。</p>
 *
 * <p>什么时候不存：页面还没加载完（弹恢复确认前）、重新发起预填（?fromTask=）
 * 与发起成功之后（草稿使命结束，服务端已删）。恢复与预填过程本身是一连串赋值，
 * 中间态存进去会把半成品当草稿 —— 用 suppressWatch 压住整段流程。</p>
 */
const draftSaving = ref(false)
const draftFailed = ref(false)
/** 上次保存成功时间（HH:mm），回显「已自动暂存 14:32」；空 = 还没存过 */
const draftSavedAt = ref('')
let draftTimer: number | undefined
let lastSavedSig = ''
let suppressWatch = true

const draftPayload = (): PaTaskDraftPayload | null => {
  // 门槛：至少选到「被测人」才值得存。只有年度的空壳不算草稿——
  // 进页时 loadPeriods 自动选年度会触发 watch，没有这道门槛就会把用户
  // 填到一半的真草稿整份覆盖成空壳（2026-12-26 实测踩过：第二次进页
  // GET 到的是 resourceId:0 的空草稿，恢复弹窗变成了摆设）。
  if (!form.year || !form.resourceId) {
    return null
  }
  const target = knownPeople.value.get(form.resourceId ?? -1)
  return {
    year: form.year,
    resourceId: form.resourceId ?? 0,
    resourceName: target?.lastname ?? String(form.resourceId ?? ''),
    // 部门必须进快照：恢复时 onTargetChange 靠它定岗位候选范围（候选项随搜索变化，
    // 不存的话恢复构造的 ResourceOption 缺 departmentId → postChoices 恒空 → 岗位/360 全丢）
    departmentId: target?.departmentId,
    departmentName: target?.departmentName,
    postId: form.postId ?? 0,
    items: rater360Rows.value.map(row => ({
      itemId: row.itemId,
      raters: row.resourceIds.map(id => [id, knownPeople.value.get(id)?.lastname ?? String(id)] as [number, string]),
    })),
  }
}

const draftSigOf = (p: PaTaskDraftPayload) => JSON.stringify(p)

const scheduleDraftSave = () => {
  if (suppressWatch || !form.year) {
    return
  }
  if (draftTimer !== undefined) {
    window.clearTimeout(draftTimer)
  }
  draftTimer = window.setTimeout(() => {
    draftTimer = undefined
    void saveDraftNow()
  }, 500)
}

const saveDraftNow = async () => {
  const payload = draftPayload()
  if (!payload) {
    return
  }
  const sig = draftSigOf(payload)
  if (sig === lastSavedSig) {
    return
  }
  draftSaving.value = true
  try {
    await savePaTaskDraft({ year: payload.year, payloadJson: sig })
    lastSavedSig = sig
    draftFailed.value = false
    // 「已问过」标记不需要在这清：它按内容签名比对，内容真的变了自然比不中，
    // 内容没变（进页自动选年度那笔冗余保存）就该继续沉默
    const now = new Date()
    draftSavedAt.value = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`
  } catch {
    // 静默：下一笔改动会再试。别为每笔保存失败弹消息打断选人。
    draftFailed.value = true
  } finally {
    draftSaving.value = false
  }
}

const onDraftChange = () => scheduleDraftSave()

watch(() => [form.year, form.resourceId, form.postId], onDraftChange)
watch(() => rater360Rows.value.map(r => r.resourceIds.join(',')), onDraftChange)

/**
 * 按人视图名单自动同步（2026-12-30）：底层「项 → 人」数据任何时候变化，
 * 都把出现的人收进 addedRaterIds。覆盖全部来源 —— 选岗位预填推荐人（分管领导/下属）、
 * 草稿恢复、重新发起预填、按项模式里改选，切到「先选人」时名单都已是最新。
 *
 * <p>之前只在 onPostChange 里手动调一次 syncAddedRaters，草稿恢复/预填路径
 * 会漏（用户实测切过去名单是空的）。挂 watch 后删掉手动调用，一条路径管全部。</p>
 */
watch(
  () => rater360Rows.value.map(r => r.resourceIds.join(',')),
  () => syncAddedRaters()
)

/** 草稿状态条文案：与 IDP 填写页同款三态 */
const draftStateText = computed(() => {
  if (!form.year) {
    return ''
  }
  if (draftSaving.value) {
    return '保存中…'
  }
  if (draftFailed.value) {
    return '草稿暂未保存，改动后会自动重试'
  }
  return draftSavedAt.value ? `已自动暂存 ${draftSavedAt.value}` : ''
})

const clearDraftUi = () => {
  suppressWatch = true
  if (draftTimer !== undefined) {
    window.clearTimeout(draftTimer)
    draftTimer = undefined
  }
  lastSavedSig = ''
  draftSavedAt.value = ''
  draftFailed.value = false
}

/**
 * 点「丢弃，重新开始」：删服务端草稿 + 清本地状态（删失败也照清 —— 孤儿草稿进页还能再删）。
 * 清完必须放开监听，否则本会话自动暂存永久失效（2026-12-26 review：ESC 关弹窗走这里，
 * suppressWatch 卡死在 true，用户填什么都不存、状态条也不出现，关页全丢）。
 */
const discardDraft = async () => {
  clearDraftUi()
  suppressWatch = false
  draftPromptedSigSet('') // 草稿没了，下次出现新草稿必须再问
  try {
    await deletePaTaskDraft()
  } catch {
    /* 幂等接口，失败多半是网络抖动；本地已清，下次保存会覆盖 */
  }
}

/**
 * 恢复草稿：按快照把年度/人员/岗位/360 逐项名单摆回页面。
 *
 * <p>流程与 loadRelaunchDraft 同构：人名先进 knownPeople（remote 下拉只渲染当次搜索结果，
 * 不塞的话标签显示裸工号）→ 年度 → 被测人（走 onTargetChange 带出上级/定部门）→
 * 岗位（走 onPostChange 重铺 360 行）→ 按项回填名单。</p>
 *
 * <p>快照里的人/岗位/能力项在这期间可能被改动过（离职、停用、模型调整）：
 * 能对上的原样恢复，对不上的静默略过 —— 页面上空着的行自己看得见，发起校验兜底。</p>
 */
const applyDraft = async (info: PaTaskDraftInfo) => {
  // 整段恢复是一连串赋值 + 网络往返（onTargetChange/onPostChange），期间任何中间态
  // 都不能当成用户改动存出去 —— 否则 500ms 防抖在恢复中途触发，半成品会覆盖服务端完整草稿。
  // 结尾（或异常时）统一放开。丢弃路径走 discardDraft，它自己会放开。
  suppressWatch = true
  let restoredCount = 0
  let payload: PaTaskDraftPayload
  try {
    payload = JSON.parse(info.payloadJson) as PaTaskDraftPayload
  } catch {
    ElMessage.warning('草稿内容已失效（无法解析），请重新发起')
    await discardDraft()
    return
  }

  // 人名全部先记下：被测人 + 每项的测评人。
  // 被测人必须带 departmentId（快照 2026-12-26 起存）：onTargetChange 从候选项取部门定岗位候选，
  // 缺了它 postChoices 恒空、岗位守卫恒假，岗位和 360 名单就全都恢复不回来。
  // 旧草稿（无部门字段）由下方 onTargetChange 后按 postChoices 判定，岗位对不上会静默略过。
  if (payload.resourceName) {
    knownPeople.value.set(payload.resourceId, {
      id: payload.resourceId,
      lastname: payload.resourceName,
      departmentId: payload.departmentId,
      departmentName: payload.departmentName,
    })
  }
  for (const item of payload.items ?? []) {
    for (const [id, name] of item.raters ?? []) {
      if (!knownPeople.value.has(id)) {
        knownPeople.value.set(id, { id, lastname: name })
      }
    }
  }

  // 年度：草稿过期服务端已拦（返回 null 才会走到这），但快照内部还是再核对一次
  if (!openPeriods.value.some(p => p.year === payload.year)) {
    ElMessage.warning('草稿的年度已关闭，已按新表单开始')
    await discardDraft()
    return
  }
  try {
    form.year = payload.year

    // 被测人：候选列表先塞人再赋值，走一遍 onTargetChange（带出上级、定部门）
    const target = knownPeople.value.get(payload.resourceId)
    if (payload.resourceId && target) {
      resourceOptions.value = [target]
      form.resourceId = payload.resourceId
      await onTargetChange(payload.resourceId)
    }

    // 岗位：onPostChange 会按岗位重铺 360 行（清空名单），必须等它跑完再填人。
    // 岗位恢复不了（旧草稿缺部门 / 岗位停用 / 被测人换部门）时点明，别让用户以为全恢复了
    if (payload.postId && postChoices.value.some(p => p.id === payload.postId)) {
      form.postId = payload.postId
      await onPostChange(payload.postId)
    } else if (payload.postId) {
      ElMessage.warning('草稿里的岗位已不在当前可选范围，请重新选择岗位（360 名单需重选）')
    }

    // 按项回填：项已不在页面上的（模型改过）略过
    const byItem = new Map((payload.items ?? []).map(i => [i.itemId, i]))
    let restored = 0
    rater360Rows.value = rater360Rows.value.map(row => {
      const hit = byItem.get(row.itemId)
      if (!hit?.raters?.length) {
        return row
      }
      restored += 1
      return { ...row, resourceIds: hit.raters.map(([id]) => id) }
    })
    restoredCount = restored

    lastSavedSig = draftSigOf(payload)
    draftSavedAt.value = info.updateTime ? info.updateTime.slice(11, 16) : ''
  } finally {
    // 无论中途成功/异常，恢复结束都要放开监听 —— 卡死在 true 等于自动暂存永久失效
    suppressWatch = false
    scheduleDraftSave()
    if (restoredCount > 0) {
      ElMessage.success(`已恢复草稿：${restoredCount} 个能力项的测评人已填回`)
    }
  }
}

/**
 * 「已问过」标记：上次弹窗时<b>草稿内容的签名</b>。
 *
 * <p>两个坑都踩过（2026-12-26）：
 * ① 不能记 updateTime——进页 loadPeriods 自动选年度会触发自动保存，服务端时间被刷，
 *    拿旧时间当标记永远比不中；
 * ② 不能放组件实例变量——{@code <script setup>} 里的 let 每次进页（组件重建）都归零，
 *    标记形同虚设。所以最终形态是「内容签名 + sessionStorage」：
 *    同一标签页内内容没变就不再问（跨整页刷新也生效），内容变了/换了标签页再问。</p>
 */
const DRAFT_PROMPTED_KEY = 'pa-task-draft-prompted-sig'
const draftPromptedSigGet = (): string => {
  try {
    return sessionStorage.getItem(DRAFT_PROMPTED_KEY) ?? ''
  } catch {
    return ''
  }
}
const draftPromptedSigSet = (sig: string) => {
  try {
    sessionStorage.setItem(DRAFT_PROMPTED_KEY, sig)
  } catch {
    /* 隐私模式等 sessionStorage 不可用：标记失效，退化为每次都问——只是吵，不丢数据 */
  }
}
const draftPromptedSigOf = (info: PaTaskDraftInfo) => {
  try {
    return draftSigOf(JSON.parse(info.payloadJson) as PaTaskDraftPayload)
  } catch {
    return `raw:${info.payloadJson.slice(0, 64)}`
  }
}

/** 从 ElMessageBox 的 reject 里区分点的是「取消」还是右上角 ×/ESC/遮罩 */
const ElMessageBoxActionOf = (e: unknown): 'cancel' | 'close' | 'unknown' => {
  const msg = e instanceof Error ? e.message : String(e)
  if (msg.includes('cancel')) {
    return 'cancel'
  }
  if (msg.includes('close')) {
    return 'close'
  }
  return 'unknown'
}

/**
 * 进页检测草稿：有就弹「恢复 / 丢弃」。重新发起（?fromTask=）不弹 —— 预填优先，
 * 但那份草稿也不删：用户预填发完，草稿自然被 create 清掉；没发成回来还能继续。
 *
 * <p><b>问过就不再追问</b>（2026-12-26 二次反馈）：关掉弹窗（ESC/×/遮罩）或点了
 * 「丢弃」之后，本次会话内不再弹——每进一次问一遍比丢草稿更烦。
 * 关闭 ≠ 丢弃：草稿原样保留，下次用户想接着填时，改动一落（自动暂存跑起来）
 * 就把「已问」标记清掉，之后再进页又会问一次。</p>
 */
const checkDraft = async () => {
  // （重新发起 ?fromTask= 在 onMounted 已分流，不会进这里）
  suppressWatch = true
  let info: PaTaskDraftInfo | null = null
  try {
    info = await getPaTaskDraft()
  } catch {
    // 草稿接口挂了不影响发起：放行页面，后续改动照常自动存
  }
  suppressWatch = false
  if (!info) {
    return
  }
  // 这份草稿刚刚问过（关闭/丢弃后反复进页不该每次都弹）：
  // 内容没变（同年度同保存时间）就跳过，安静进页
  if (draftPromptedSigGet() && draftPromptedSigGet() === draftPromptedSigOf(info)) {
    return
  }
  // 损坏草稿（历史格式变更/手工改库）不能让进页流程挂掉：弹窗里按 0 项展示，
  // 用户可以走「丢弃」清掉；applyDraft 里还有更细的解析保护兜底
  let filled = 0
  try {
    filled = (JSON.parse(info.payloadJson) as PaTaskDraftPayload)?.items
      ?.filter(i => i.raters?.length)?.length ?? 0
  } catch {
    filled = 0
  }
  const savedTime = info.updateTime ? info.updateTime.slice(11, 16) : ''
  let action: 'restore' | 'discard' | 'dismiss'
  try {
    await ElMessageBox.confirm(
      `检测到 ${info.year} 年度的未完成发起草稿（${filled} 个能力项已选人${savedTime ? `，上次保存 ${savedTime}` : ''}）。` +
      '恢复后接着上次继续；丢弃则清空重来；暂时不处理可关闭，草稿会保留。',
      '发现未完成草稿',
      {
        confirmButtonText: '恢复草稿',
        cancelButtonText: '丢弃，重新开始',
        distinguishCancelAndClose: true,
        type: 'info',
      },
    )
    action = 'restore'
  } catch (e) {
    // distinguishCancelAndClose 后 cancel（丢弃）与 close（ESC/×/遮罩）分得开：
    // 只有明确点了「丢弃」才删草稿；关掉只是这次不问，草稿留着
    action = ElMessageBoxActionOf(e) === 'cancel' ? 'discard' : 'dismiss'
  }

  if (action === 'restore') {
    await applyDraft(info)
    return
  }
  if (action === 'discard') {
    await discardDraft()
    return
  }
  // dismiss：草稿保留、本次会话不再弹。哪个草稿问过了记签名——
  // 用户改动后自动暂存落库，签名变了，下次进页值得再问一次
  draftPromptedSigSet(draftPromptedSigOf(info))
}

const raterEmptyText = computed(() => {
  if (!raterKeyword.value) {
    return '输入姓名或拼音搜索'
  }
  return raterOptions.value.length > 0
    ? '搜到的人都已加入，换个姓名继续搜'
    : '没有匹配的人员，换个姓名或拼音试试'
})

/** 被测人下拉同理：没搜过时不该说「没有匹配的人员」 */
const resourceEmptyText = computed(() =>
  targetDeptIds.value.length ? '输入姓名或拼音搜索' : '当前维度没有可选的部门，无法选人'
)

const fillUrl = (token: string) => `${window.location.origin}/pa/assess-fill/${token}`

const copyOne = async (token: string) => {
  try {
    await navigator.clipboard.writeText(fillUrl(token))
    ElMessage.success('链接已复制')
  } catch {
    ElMessage.warning('浏览器不允许自动复制，请手动选中链接复制')
  }
}

/**
 * 某个评价人是否没收到消息。
 *
 * 后端按「收件人本人所属维度」分流推送，算不出维度的人不推（B 方案）。
 * 表格里逐行标出来，是因为操作人接下来就要照着这份表格复制链接去手工转达。
 */
const skippedOf = (raterResourceId: number | null | undefined) => {
  if (!result.value?.skipped || raterResourceId == null) {
    return null
  }
  return result.value.skipped.find(s => s.receiverId === raterResourceId) ?? null
}

/** 未发送名单的一句话，放在告警块里（toast 会消失，名单要留在页面上） */
const skippedNames = computed(() =>
  result.value?.skipped?.length
    ? result.value.skipped.map(s => s.name).join('、')
    : ''
)

const copyAll = async () => {
  if (!result.value) {
    return
  }
  const text = result.value.raters
    .map(r => `${RATER_TYPE_NAMES[r.raterType] || r.raterType} ${r.raterName || ''}：${fillUrl(r.accessToken)}`)
    .join('\n')
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('全部链接已复制')
  } catch {
    ElMessage.warning('浏览器不允许自动复制，请逐条复制')
  }
}

const submit = async () => {
  if (!form.year) {
    ElMessage.warning('请选择年度')
    return
  }
  if (!form.resourceId) {
    ElMessage.warning('请选择被测人')
    return
  }
  if (!leader.value?.leaderResourceId) {
    ElMessage.warning(leader.value?.message || '该人员没有直接上级，无法发起')
    return
  }
  if (!form.postId) {
    ElMessage.warning('请选择岗位')
    return
  }
  if (post.value && !post.value.postId) {
    ElMessage.warning(post.value.message || '所选岗位不可用，请重新选择')
    return
  }
  // 前端先拦一道：后端同样会拒（40308），但让用户在这里看到原因，不用等一次失败请求。
  // 通用岗位没有部门（departmentId 为 null），部门一致性与它无关，跳过（sql/63）。
  if (post.value?.departmentId != null && targetDeptId.value != null
      && post.value.departmentId !== targetDeptId.value) {
    ElMessage.warning('被测人与所选岗位不属于同一部门，请重新选择岗位')
    return
  }
  if (rater360Required.value && missingItemNames.value.length > 0) {
    ElMessage.warning(
      `还有 ${missingItemNames.value.length} 个能力项没选测评人：${missingItemNames.value.join('、')}`
    )
    return
  }
  creating.value = true
  try {
    const items = rater360ItemsPayload()
    // 一人可评多项，预检只问「这些人能不能登录」，与项无关 —— 传去重后的扁平名单。
    // （GET 的查询串也传不了嵌套对象，后端 PrecheckRequest 因此只收 List<Long>。）
    const allRaterIds = Array.from(new Set(items.flatMap(i => i.resourceIds)))

    // 先预检：一次列出全部登不进系统的人。有问题就停下来让 HR 改，
    // 不把「注定发死链」的任务发出去。
    precheck.value = await precheckPaTask({
      year: form.year,
      resourceId: form.resourceId,
      rater360ResourceIds: allRaterIds,
    })
    if (!precheck.value.ok) {
      ElMessage.error('有人员无法登录系统，请按下方清单处理后重试')
      return
    }

    const payload = {
      year: form.year,
      resourceId: form.resourceId,
      postId: form.postId,
      rater360Items: items,
      // 不传 remark：发起页已撤掉输入框（2026-11-24），后端收到 null 就不写。
      // 自动重发那条备注由后端自己写，与这里无关。
    }
    // 重新发起走 /{id}/relaunch：它复用同一套 create 校验，另外回填「旧任务被谁替代」，
    // 列表上才看得出前后两条是一回事（否则旧行状态 4、新行状态 0，像两条无关的任务）。
    const taskId = relaunchTaskId.value
    result.value = taskId
      ? await relaunchPaTask(taskId, payload)
      : await createPaTask(payload)
    // 有评价人没收到消息时不能只说「任务已发起」—— 那会让人以为全都通知到了。
    // 明细留在结果卡片的告警块里，这里只负责别让成功提示盖过问题。
    if (result.value?.skipped?.length) {
      ElMessage.warning(`任务已发起，但有 ${result.value.skipped.length} 位评价人没收到消息，详见下方`)
    } else {
      ElMessage.success(
        allRaterIds.length
          ? `任务已发起，${allRaterIds.length} 位 360 测评人分别收到自己的链接`
          : '任务已发起'
      )
    }
    // 发出去之后这条横幅就没意义了：再说「按任务 #N 重新发起」会让人以为又要发一次
    relaunchTaskId.value = null
    relaunchWarnings.value = []
    relaunchReplacedBy.value = null
    // 草稿使命结束：服务端 create 里已删，这里把「已自动暂存」状态一并清掉；
    // 放开监听——「再发起一个」接着填的下一份要能正常自动暂存
    clearDraftUi()
    suppressWatch = false
    // 地址上的 fromTask 也要抹掉：留着它，刷新一下又会按原任务重新预填一遍，
    // 而那条任务此刻已经重新发起过了，看起来就像「没发成功」
    if (route.query.fromTask) {
      void router.replace({ path: '/pa/assess-tasks' })
    }
  } finally {
    creating.value = false
  }
}

/** 提交载荷：只带选了人的项，空行不上送（后端对没选人的项另有提示） */
const rater360ItemsPayload = () =>
  rater360Rows.value
    .filter(r => r.resourceIds.length > 0)
    .map(r => ({ itemId: r.itemId, resourceIds: [...r.resourceIds] }))

/** 再发起一个：只清掉本次发起的结果，年度保留（同一批人通常在同一年度里连续发起） */
const startAnother = () => {
  result.value = null
  precheck.value = null
  form.resourceId = null
  form.postId = null
  resourceOptions.value = []
  raterOptions.value = []
  targetDeptId.value = null
  clearLeader()
  post.value = null
  resetRater360()
}

/**
 * 拉本维度授权的部门，用于把被测人候选收窄到维度的组织范围内。
 * 失败时保持 null（= 不额外收窄），仍按「有岗位的部门」走 —— 这只是收紧一道口子，
 * 拉不到不该让人发不了测评。真正的越权拦截在后端。
 */
const loadScope = async () => {
  try {
    const scope = await getCurrentDimensionScope()
    scopeDeptIds.value = scope.restricted ? scope.departmentIds : null
  } catch {
    scopeDeptIds.value = null
  }
}

/**
 * 重新发起：把原任务当初的配置回填到表单（2026-11-25）。
 *
 * <p><b>回填顺序不能乱</b>：先年度 → 再被测人（会带出上级、定下部门）→ 再岗位
 * （岗位候选正是按部门收窄的）→ 最后逐项 360。反过来做，中途每一个 on*Change
 * 都会把刚填好的值清掉（这是那几处「换人清岗位」的保护逻辑在起作用，
 * 不该为了回填去改它）。</p>
 *
 * <p><b>带不出来的不猜</b>：年度已关闭 / 岗位已停用时后端不回这两个值，
 * 这里就留空让人重选 —— 猜一个值填上去，用户会以为原样重发成功。</p>
 */
const loadRelaunchDraft = async (taskId: number) => {
  let draft: PaRelaunchDraft
  try {
    draft = await getPaRelaunchDraft(taskId)
  } catch {
    // 接口层已弹过提示（跨维度 / 非已撤回 / 不存在），这里把参数抹掉，
    // 免得用户刷新后还挂着一个读不出来的 fromTask
    void router.replace({ path: '/pa/assess-tasks' })
    return
  }
  relaunchTaskId.value = taskId
  relaunchWarnings.value = draft.warnings ?? []
  relaunchReplacedBy.value = draft.replacedByTaskId ?? null

  // 人名缓存：remote 下拉只渲染当次搜索结果，预填进来的人不在结果里，
  // 不塞进 knownPeople 的话标签会显示成裸数字
  const rememberDraftPeople = (people: PaRelaunchPerson[] | null | undefined) => {
    (people ?? []).forEach(p => {
      if (!p.name) {
        return
      }
      knownPeople.value.set(p.resourceId, {
        id: p.resourceId,
        lastname: p.name,
        departmentId: p.departmentId ?? undefined,
        departmentName: p.departmentName ?? undefined,
        companyName: p.companyName ?? undefined,
      })
    })
  }
  rememberDraftPeople([draft.target].filter((p): p is PaRelaunchPerson => p != null))
  rememberDraftPeople(draft.rater360People)

  // ① 年度：后端只在不关闭时给值
  if (draft.year != null) {
    form.year = draft.year
  }

  // ② 被测人：先把候选塞进去，再赋值并走一遍 onTargetChange（带出上级、定下部门）
  if (draft.target) {
    const target: ResourceOption = {
      id: draft.target.resourceId,
      lastname: draft.target.name ?? draft.targetName ?? String(draft.resourceId),
      departmentId: draft.target.departmentId ?? undefined,
      departmentName: draft.target.departmentName ?? undefined,
      companyName: draft.target.companyName ?? undefined,
    }
    resourceOptions.value = [target]
    form.resourceId = target.id
    await onTargetChange(target.id)
  }

  // ③ 岗位：停用/删除的岗位后端不给值，这里就不选
  if (draft.postId != null) {
    // 用 postChoices（页面真正列出来的候选）判断，而不是 postOptions：
    // 岗位还在、但被测人所属部门已经变了时，它不会出现在这个部门的候选里，
    // 直接赋上去下拉只会显示一个裸 ID，提交也会被后端以「岗位与部门不一致」拒绝。
    if (!postChoices.value.some(p => p.id === draft.postId)) {
      relaunchWarnings.value = [
        ...relaunchWarnings.value,
        `原任务的岗位「${draft.postName ?? draft.postId}」已不在可选范围（岗位已停用，或被测人现在所属部门与该岗位的部门不一致），请重新选择`,
      ]
    } else {
      form.postId = draft.postId
      // onPostChange 会按岗位重铺 360 行（并清空名单），所以必须等它跑完再填人
      await onPostChange(draft.postId)
    }
  }

  // ④ 逐项 360：按项 ID 把人填回对应的行；项已经不在页面上的不再处理（后端已说明）
  const byItem = new Map((draft.rater360Items ?? []).map(i => [i.itemId, i]))
  rater360Rows.value = rater360Rows.value.map(row => {
    const hit = byItem.get(row.itemId)
    return hit ? { ...row, resourceIds: hit.people.map(p => p.resourceId) } : row
  })
  if (draft.legacyAllItems && draft.rater360People.length > 0) {
    // 老口径（这批人评全部 360 项）：每一项都勾上同一批人，与当时的行为一致
    const everyone = draft.rater360People.map(p => p.resourceId)
    rater360Rows.value = rater360Rows.value.map(row => ({ ...row, resourceIds: [...everyone] }))
  }
  if (draft.rater360Items?.length) {
    // 预填之后把搜索词清掉：留着上一轮的词会让下拉显示「没有匹配的人员」
    raterKeyword.value = ''
  }
}

onMounted(async () => {
  // 整个初始化（含 loadPeriods 自动选年度）都压住自动保存：
  // 「进页面」不是用户改动，不值得发一笔冗余保存去刷草稿的 updateTime
  suppressWatch = true
  try {
    await Promise.all([loadPeriods(), loadPosts(), loadScope()])
    // 预填要等年度/岗位/授权范围都就绪：岗位候选按部门过滤、人员候选按授权收窄，
    // 提前塞进去的值会被随后的加载覆盖掉。
    const fromTask = Number(route.query.fromTask)
    if (Number.isFinite(fromTask) && fromTask > 0) {
      await loadRelaunchDraft(fromTask)
      return
    }
    // 重新发起的预填也是「一连串赋值」，结束前同样不该把中间态存成草稿
    await checkDraft()
  } finally {
    suppressWatch = false
  }
})

onBeforeUnmount(() => {
  if (draftTimer !== undefined) {
    window.clearTimeout(draftTimer)
    draftTimer = undefined
  }
  // 关页冲刷：防抖窗口内（≤500ms）的最后一批改动不等下一笔了，直接用 fetch keepalive
  // 发出去（关页后异步请求会被浏览器砍，keepalive 是唯一可靠的通道）。
  // 载荷与 saveDraftNow 同源（draftPayload → sig），失败静默 —— 别在关页时弹任何东西。
  if (!suppressWatch && form.year) {
    const payload = draftPayload()
    if (payload) {
      const sig = draftSigOf(payload)
      if (sig !== lastSavedSig) {
        try {
          const token = getToken()
          const dimensionId = localStorage.getItem(DIMENSION_STORAGE_KEY)
          const base = import.meta.env.VITE_API_BASE_URL
          if (token && dimensionId && base) {
            void fetch(`${base}/pa/assess-tasks/draft`, {
              method: 'POST',
              keepalive: true,
              headers: {
                'Content-Type': 'application/json',
                Authorization: `Bearer ${token}`,
                'X-Dimension-Id': dimensionId,
              },
              body: JSON.stringify({ year: payload.year, payloadJson: sig }),
            })
          }
        } catch {
          /* keepalive 失败就丢：下一笔改动会正常走 axios 全量覆盖 */
        }
      }
    }
  }
})
</script>

<style scoped>
.assess-task-page {
  padding: 0;
}

.form-card {
  margin-bottom: 16px;
}

.form-hint {
  margin-left: 12px;
  font-size: 13px;
  color: #86909c;
}

/*
  只读展示位：与输入框同高、同宽，但不带边框和背景，避免「看着能点」。
  再禁掉选中，点上去连文本光标和选区都不会出现 —— 让它一眼就是「信息」而不是「控件」。
*/
.leader-readonly {
  display: inline-flex;
  align-items: center;
  min-width: 320px;
  min-height: 32px;
  font-size: 14px;
  line-height: 1.4;
  user-select: none;
  cursor: default;
}

.leader-name {
  color: #1d2129;
  font-weight: 500;
}

.leader-empty {
  color: #a8adb5;
}

.form-hint-warn {
  color: #e6a23c;
}

/* 远程搜索下拉的空面板提示：和 el-select 自带的 no-data 保持同样的观感 */
.select-empty-hint {
  padding: 10px 0;
  font-size: 14px;
  color: #909399;
  text-align: center;
}

.result-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.result-hint {
  margin-top: 12px;
  font-size: 13px;
  color: #86909c;
}

.result-warning {
  margin-top: 12px;
}

.result-warning-body {
  font-size: 13px;
  line-height: 1.6;
}

.result-warning-names {
  margin-top: 6px;
  font-size: 13px;
  font-weight: 600;
}

.result-actions {
  margin-top: 16px;
  display: flex;
  gap: 12px;
}

.precheck-alert {
  margin-top: 8px;
}

.precheck-table {
  margin-top: 8px;
}

.precheck-hint {
  margin: 10px 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: #86909c;
}

/* 逐项选人（2026-11-23）：一表一行一项，每行自己选人；2026-12-30 加按人视图共用此块 */
.rater360-block {
  width: 100%;
  max-width: 1000px;
}

/* 选法切换条：紧贴表格上方，和表格左对齐 */
.rater360-mode-bar {
  margin-bottom: 8px;
}

/* 按人视图：一行一人 */
.rater-person-name {
  font-weight: 500;
}

/*
  勾项区（2026-12-30 打磨）：能力项做成小圆角「标签式」复选框——选中即蓝底，
  未选淡灰描边。固定三列网格（业务方要求，表格感）：列宽均分、行距一致。
*/
.rater-item-checks {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 6px 10px;
}

.rater-item-checks .rater-item-check {
  margin-right: 0;
  height: auto;
}

/* 标签式复选框：把 Element Plus 的勾选框缩成胶囊，文字即按钮 */
.rater-item-checks .rater-item-check.el-checkbox {
  padding: 0;
  margin-right: 0;
}

.rater-item-checks .rater-item-check :deep(.el-checkbox__input) {
  display: none;
}

.rater-item-checks .rater-item-check :deep(.el-checkbox__label) {
  font-size: 12px;
  line-height: 1;
  padding: 5px 10px;
  border: 1px solid var(--el-border-color, #dcdfe6);
  border-radius: 4px;
  color: #4e5969;
  background: #fff;
  transition: all 0.15s;
  user-select: none;
}

.rater-item-checks .rater-item-check:hover :deep(.el-checkbox__label) {
  border-color: var(--el-color-primary, #409eff);
  color: var(--el-color-primary, #409eff);
}

.rater-item-checks .rater-item-check.is-checked :deep(.el-checkbox__label) {
  background: var(--el-color-primary-light-9, #ecf5ff);
  border-color: var(--el-color-primary, #409eff);
  color: var(--el-color-primary, #409eff);
  font-weight: 500;
}

/* 操作列：全选与移除纵向排列；字号统一 12px（业务方要求两者一致） */
.rater-row-actions {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  font-size: 12px;
}

.rater-row-actions :deep(.el-checkbox__label) {
  font-size: 12px;
}

.rater-row-actions :deep(.el-button) {
  font-size: 12px;
}

/* 添加测评人栏：按钮 + 计数说明同一行 */
.rater-add-bar {
  display: flex;
  align-items: center;
  gap: 12px;
}

.rater360-table {
  width: 100%;
}

.rater360-summary {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-top: 8px;
}

/* 这两处的 form-hint 是整块说明，不是跟在输入框后面，去掉左边距 */
.rater360-summary .form-hint {
  margin-left: 0;
}

/* 草稿状态条：小字灰绿，失败转橙。别用大红——「没存上」不是要人立刻处理的错误 */
.draft-state {
  margin-left: 0;
  font-size: 12px;
  color: #4fae7d;
}

.draft-state-fail {
  color: #e6a23c;
}

.rater360-empty-hint {
  font-size: 13px;
  color: #86909c;
}

/* 特殊 360 来源徽标（2026-12-29）：紧贴评价主体原文右侧 */
.rater-source-tag {
  margin-left: 4px;
}

/* 重新发起横幅（2026-11-25）：横幅本身说明「此刻在做什么」，带不出来的项列在下面 */
.relaunch-alert {
  margin-bottom: 18px;
}

.relaunch-warnings {
  margin: 6px 0 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.7;
}
</style>

<!-- 非 scoped：添加测评人弹窗 teleport 到 body，scoped 样式够不着它（详情页同款做法） -->
<style>
.rater-op-dialog .el-dialog__body {
  height: 420px;
  overflow-y: auto;
}
</style>
