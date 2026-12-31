<template>
  <div class="idp-progress">
    <!-- 图形进度条：发起 → 双方填写 → 合并生效 → 执行跟踪 → 计划结束（hideTrack 时整张图不显示） -->
    <ol v-if="!hideTrack" class="idp-progress-track">
      <li
        v-for="(node, i) in nodes"
        :key="node.key"
        class="idp-pg-node"
        :class="[
          `is-${node.state}`,
          {
            'is-current': node.state === 'current',
            'is-first': i === 0,
            'is-active': node.key === selected?.key,
            'is-clickable': clickable(node),
          },
        ]"
        @click="selectNode(node)"
      >
        <div class="idp-pg-head">
          <span class="idp-pg-dot" aria-hidden="true">
            <svg v-if="node.state === 'done'" viewBox="0 0 16 16" width="9" height="9" aria-hidden="true">
              <path
                d="M3 8.5 6.5 12 13 4.5"
                fill="none"
                stroke="currentColor"
                stroke-width="2.2"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </span>
          <span
            v-if="i < nodes.length - 1"
            class="idp-pg-line"
            :class="{ 'is-done': node.state === 'done' }"
            aria-hidden="true"
          />
        </div>
        <div class="idp-pg-label">{{ node.label }}</div>
        <div class="idp-pg-time">{{ node.time || (node.state === 'current' ? '进行中' : '') }}</div>
      </li>
    </ol>
    <p v-if="cancelled" class="idp-pg-cancel">该计划已作废，进度停在「{{ currentNodeLabel }}」。</p>

    <!-- 复盘区间虚线框：执行阶段常驻，不随节点点击切换 -->
    <template v-if="showPeriods">
      <div v-if="!hideTrack" class="idp-pg-drop" :class="status === 4 ? 'is-done' : 'is-current'" aria-hidden="true" />
      <!-- 复盘区间虚线框：整体下移，与箭头留出空隙 -->
      <div class="idp-pg-rail-box" :class="status === 4 ? 'is-done' : 'is-current'">
        <template v-if="densePeriods">
          <div class="idp-pg-rail">
          <span class="idp-pg-rail-line" aria-hidden="true" />
          <ol class="idp-pg-rail-dots">
            <li
              v-for="p in periodDots"
              :key="p.periodNo"
              class="idp-pg-rail-item"
              :class="[`is-${p.state}`, { 'is-selected': p.periodNo === shownPeriodNo }]"
              :title="p.title"
              @click="openPeriodInline(p.periodNo)"
            >
              <span class="idp-pg-rail-dot" aria-hidden="true">
                <svg v-if="p.state === 'done'" viewBox="0 0 16 16" width="8" height="8" aria-hidden="true">
                  <path
                    d="M3 8.5 6.5 12 13 4.5"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="2.6"
                    stroke-linecap="round"
                    stroke-linejoin="round"
                  />
                </svg>
              </span>
              <span class="idp-pg-rail-label">{{ p.label }}</span>
              <span v-if="p.state === 'overdue'" class="idp-pg-rail-flag">逾期</span>
              <!-- 具体内容当前展示的区间：区间下方红色箭头指向内容，便于分辨看的是哪一期 -->
              <span v-if="p.periodNo === shownPeriodNo" class="idp-pg-rail-arrow" aria-hidden="true" />
            </li>
          </ol>
          </div>
        </template>
        <template v-else>
        <!-- 区间数 > 12（按周最多 52）：细色带 + 只标当前 -->
        <div class="idp-pg-period-band" aria-hidden="true">
          <span
            v-for="p in periodDots"
            :key="p.periodNo"
            class="idp-pg-band-seg"
            :class="`is-${p.state}`"
          />
        </div>
        <p v-if="currentPeriod" class="idp-pg-rail-note">
          当前区间：{{ currentPeriod.label }}（{{ currentPeriod.start }} ~ {{ currentPeriod.end }}）· 已完成
          {{ doneCount }}/{{ periodDots.length }}
        </p>
        <p v-else class="idp-pg-rail-note">共 {{ periodDots.length }} 个区间，已完成 {{ doneCount }}</p>
        </template>
      </div>
    </template>
    <!-- 点节点看详情：tab1 阶段记录 / tab2 具体内容（默认阶段记录） -->
    <div class="idp-node-detail">
      <div class="idp-nd-tabs">
        <!-- 双方填写节点：具体内容拆成 本人稿/上级稿 两 tab（2026-12-30 用户定，版式对齐终稿） -->
        <template v-if="stageKey === 'fill'">
          <button type="button" class="idp-nd-tab is-content" :class="{ 'is-active': ndTab === 'self-draft' }" @click="ndTab = 'self-draft'">本人稿</button>
          <button type="button" class="idp-nd-tab is-content" :class="{ 'is-active': ndTab === 'leader-draft' }" @click="ndTab = 'leader-draft'">上级稿</button>
        </template>
        <button v-else type="button" class="idp-nd-tab is-content" :class="{ 'is-active': ndTab === 'content' }" @click="ndTab = 'content'">具体内容</button>
        <button v-if="stageKey === 'merge'" type="button" class="idp-nd-tab is-final" :class="{ 'is-active': ndTab === 'final' }" @click="ndTab = 'final'">终稿</button>
        <button type="button" class="idp-nd-tab is-log" :class="{ 'is-active': ndTab === 'logs' }" @click="ndTab = 'logs'">阶段记录</button>
      </div>
      <!-- tab1：该阶段的动态记录留痕 -->
      <template v-if="ndTab === 'logs'">
        <template v-for="log in selectedLogs" :key="log.id">
          <div class="idp-nd-item">
            <div class="idp-nd-head">
              <b class="idp-nd-action">{{ log.action }}</b>
              <span class="idp-nd-actor">{{ log.actorName || '系统' }}</span>
              <time class="idp-nd-time">{{ fmtTime(log.createTime) }}</time>
            </div>
            <p v-if="log.detail" class="idp-nd-detail">{{ log.detail }}</p>
          </div>
        </template>
        <p v-if="!selectedLogs.length" class="idp-nd-empty">该阶段暂无记录</p>
      </template>
      <!-- tab：终稿（合并生效节点）三态（2026-12-31 用户定）：
           status<2 → 提示「还没有到合并的时候」；
           status=2 待合并 → 仅上级看到可编辑合并表（两稿并排种子，就地增删改，一键合并生效），其他人提示；
           status>=3 → 所有人只读终稿（IdpPlanDetailTable）。移动端紧凑模式保持卡片只读 -->
      <template v-else-if="ndTab === 'final'">
        <template v-if="compact">
          <template v-if="detailBlocks.length">
            <div v-for="block in detailBlocks" :key="block.cat" class="idp-nd-cat">
              <h6 class="idp-nd-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h6>
              <div v-for="item in block.items" :key="item.itemName" class="idp-nd-merge-item">
                <p class="idp-nd-group-title">{{ item.itemName }}</p>
                <div class="idp-nd-merge-side idp-nd-merge-side-final">
                  <div v-for="(row, ri) in item.rows" :key="ri" class="idp-nd-rowcard" :class="{ 'is-dropped': row.adopted === 0 }">
                    <template v-if="row.adopted !== 0">
                      <p class="idp-nd-rowcard-content">{{ row.content }}</p>
                      <div class="idp-nd-rowcard-meta">
                        <span>衡量标准：{{ row.measure || '—' }}</span>
                        <span v-if="row.dueDate">完成时间：{{ row.dueDate }}</span>
                      </div>
                      <p class="idp-nd-rowcard-owners">
                        责任人：{{ ownersStr(row) }}
                        <span class="idp-nd-rowcard-status" :class="TASK_STATUS[row.status ?? 0]?.cls">{{ TASK_STATUS[row.status ?? 0]?.name }}</span>
                      </p>
                    </template>
                    <p v-else class="idp-nd-rowcard-dropped">不采用</p>
                  </div>
                </div>
              </div>
            </div>
          </template>
          <p v-else class="idp-nd-empty">{{ finalTabEmptyText }}</p>
        </template>
        <template v-else>
          <!-- 待合并 × 上级：可编辑合并表（无稿件列；721类型带+；操作列删除同类剩1不给删；四列就地编辑） -->
          <template v-if="finalTabLeaderEditing">
            <p v-if="mergeSaveHint" class="idp-nd-save-hint" :class="{ 'is-failed': !!mergeFailed.size }">{{ mergeSaveHint }}</p>
            <el-table
              :data="mergeEditRows"
              border
              stripe
              class="idp-nd-ft-table"
              :span-method="mergeEditSpanMethod"
              :cell-class-name="mergeEditCellClass"
            >
              <el-table-column label="能力项" width="110" class-name="col-mid">
                <template #default="{ row }">
                  <span class="idp-nd-item-name">{{ row.itemName }}</span>
                </template>
              </el-table-column>
              <el-table-column label="当前等级" width="100" class-name="col-mid">
                <template #default="{ row }">
                  <span class="idp-nd-level">{{ row.currentLevelName || '暂无' }}</span>
                </template>
              </el-table-column>
              <el-table-column label="目标等级" width="100" class-name="col-mid">
                <template #default="{ row }">
                  <span class="idp-nd-level is-target">{{ row.targetLevelName || '—' }}</span>
                </template>
              </el-table-column>
              <el-table-column label="721类型" width="130" class-name="col-mid">
                <template #default="{ row }">
                  <span class="idp-nd-cat" :class="`is-cat-${row.category}`">{{ CAT_NAMES[CAT_CHAR[row.category]] }}</span>
                  <span class="idp-nd-cat-ops">
                    <el-icon class="idp-nd-cat-add" title="加一条行动" @click="mergeAddRowAfter(row)"><Plus /></el-icon>
                  </span>
                </template>
              </el-table-column>
              <!-- 稿件列（2026-12-31 用户定）：标该行种子来自本人稿/上级稿，+ 加的行标「新增」；
                   仅待合并的上级编辑表有此列，合并后的只读终稿不显示 -->
              <el-table-column label="稿件" width="90" class-name="col-mid">
                <template #default="{ row }">
                  <span class="idp-nd-src" :class="`is-src-${row.source}`">{{ mergeSourceName(row.source) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="具体行动/学习内容" min-width="280">
                <template #default="{ row }">
                  <el-input
                    v-model="row.content"
                    type="textarea"
                    :autosize="{ minRows: 1, maxRows: 4 }"
                    maxlength="500"
                    placeholder="一条填一件事"
                  />
                </template>
              </el-table-column>
              <el-table-column label="衡量标准" min-width="180">
                <template #default="{ row }">
                  <el-input
                    v-model="row.measure"
                    type="textarea"
                    :autosize="{ minRows: 1, maxRows: 3 }"
                    maxlength="200"
                    placeholder="衡量标准"
                  />
                </template>
              </el-table-column>
              <el-table-column label="责任人" width="180" class-name="col-mid">
                <template #default="{ row }">
                  <IdpOwnerSearch v-model="row.owners" placeholder="姓名/拼音搜索" />
                </template>
              </el-table-column>
              <el-table-column label="计划完成时间" width="160" class-name="col-mid">
                <template #default="{ row }">
                  <el-date-picker
                    v-model="row.dueDate"
                    type="date"
                    value-format="YYYY-MM-DD"
                    :disabled-date="mergeDueDisabled"
                    placeholder="选择日期"
                    style="width: 100%"
                  />
                </template>
              </el-table-column>
              <el-table-column label="操作" width="90" class-name="col-mid">
                <template #default="{ row }">
                  <el-button
                    v-if="mergeSiblingCount(row) > 1"
                    link
                    type="danger"
                    size="small"
                    @click="mergeRemoveRow(row)"
                  >删除</el-button>
                </template>
              </el-table-column>
            </el-table>
            <div class="idp-nd-merge-actions">
              <el-button
                type="primary"
                :loading="mergeActing"
                @click="doMergeFromTab"
              >合并生效</el-button>
            </div>
          </template>
          <!-- 已合并：只读终稿（所有人一致） -->
          <template v-else-if="plan?.details?.length">
            <IdpPlanDetailTable
              :details="plan.details"
              :plan-items="plan.planItems"
              :show-status="false"
              :show-finish-date="false"
            />
          </template>
          <p v-else class="idp-nd-empty">{{ finalTabEmptyText }}</p>
        </template>
      </template>
      <!-- tab2：该阶段的具体内容 -->
      <template v-else-if="ndTab === 'self-draft' || ndTab === 'leader-draft'">
        <!-- 双方填写节点两 tab（2026-12-30 用户定）：自己那侧 = 填写页同款编辑表格（增/删/改 + 自动保存），
             对方那侧 = 终稿同款只读表格。compact 卡片式同规则 -->
        <template v-if="compact">
          <p v-if="fillTabCanEdit && editSaveHint" class="idp-nd-save-hint" :class="{ 'is-failed': !!fillFailed.size }">{{ editSaveHint }}</p>
          <template v-if="fillTabBlocks.length">
            <div v-for="block in fillTabBlocks" :key="block.cat" class="idp-nd-cat">
              <h6 class="idp-nd-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h6>
              <div v-for="item in block.items" :key="item.itemName" class="idp-nd-merge-item">
                <p class="idp-nd-group-title">
                  {{ item.itemName }}
                  <el-icon v-if="fillTabCanEdit" class="idp-nd-cat-add" title="加一条行动" @click="compactAddRow(block.cat, item.itemName)"><Plus /></el-icon>
                </p>
                <div class="idp-nd-merge-side idp-nd-merge-side-final">
                  <template v-if="item.rows.length">
                    <div v-for="(row, ri) in item.rows" :key="ri" class="idp-nd-rowcard">
                      <template v-if="fillTabCanEdit">
                        <el-input
                          v-model="compactCellOf(block.cat, item.itemName, ri)!.content"
                          type="textarea"
                          :autosize="{ minRows: 1, maxRows: 4 }"
                          maxlength="500"
                          placeholder="一条填一件事"
                          @change="compactSave(block.cat, item.itemName)"
                        />
                        <div class="idp-nd-rowcard-meta">
                          <el-input
                            v-model="compactCellOf(block.cat, item.itemName, ri)!.measure"
                            type="textarea"
                            :autosize="{ minRows: 1, maxRows: 3 }"
                            maxlength="200"
                            placeholder="衡量标准"
                            @change="compactSave(block.cat, item.itemName)"
                          />
                          <el-date-picker
                            v-model="compactCellOf(block.cat, item.itemName, ri)!.dueDate"
                            type="date"
                            value-format="YYYY-MM-DD"
                            :disabled-date="dueDisabled"
                            placeholder="选择日期"
                            style="width: 100%"
                            @change="compactSave(block.cat, item.itemName)"
                          />
                          <div class="idp-nd-rowcard-ops">
                            <IdpOwnerSearch
                              v-model="compactCellOf(block.cat, item.itemName, ri)!.owners"
                              placeholder="姓名/拼音搜索"
                              class="idp-nd-inline-owners"
                              @update:model-value="compactSave(block.cat, item.itemName)"
                            />
                            <el-button
                              v-if="compactSiblingCount(block.cat, item.itemName) > 1"
                              link type="danger" size="small"
                              @click="compactRemoveRow(block.cat, item.itemName, ri)"
                            >删除</el-button>
                          </div>
                        </div>
                      </template>
                      <template v-else>
                        <p class="idp-nd-rowcard-content">{{ row.content }}</p>
                        <div class="idp-nd-rowcard-meta">
                          <span>衡量标准：{{ row.measure || '—' }}</span>
                          <span v-if="row.dueDate">完成时间：{{ row.dueDate }}</span>
                        </div>
                        <p class="idp-nd-rowcard-owners">责任人：{{ ownersStr(row) }}</p>
                      </template>
                    </div>
                  </template>
                  <p v-else class="idp-nd-empty">{{ fillTabSlot ? '未填写' : '没选择' }}</p>
                </div>
              </div>
            </div>
          </template>
          <p v-else class="idp-nd-empty">{{ fillTabEmptyText }}</p>
        </template>
        <div v-else class="idp-nd-fill-cmp">
          <!-- 顶部提交信息：谁提交的、时间；自己侧带编辑提示 -->
          <p class="idp-nd-fill-cmp-meta">
            <span :class="fillTabSide === 'self' ? 'is-my' : 'is-leader'">
              <template v-if="fillTabSlot">{{ fillTabRoleName }}「{{ fillTabSlot.authorName }}」 · 提交于 {{ fmtTime(fillTabSlot.submitTime) }}</template>
              <template v-else>{{ fillTabRoleName }}（尚未提交）</template>
              <em v-if="fillTabCanEdit" class="idp-nd-edit-hint">可直接修改，自动保存</em>
            </span>
            <span v-if="editSaveHint" class="idp-nd-save-hint" :class="{ 'is-failed': !!fillFailed.size }">{{ editSaveHint }}</span>
          </p>
          <!-- 自己那侧：填写页同款编辑表格（固定网格 + 加行/删行 + 正常输入框，自动保存） -->
          <el-table
            v-if="fillTabCanEdit && fillEditRows.length"
            :data="fillEditRows"
            border
            stripe
            row-key="key"
            class="idp-nd-ft-table"
            :row-class-name="fillRowClass"
            :span-method="fillSpanMethod"
            :cell-class-name="fillCellClass"
          >
            <el-table-column label="能力项" width="110" fixed="left" class-name="col-mid">
              <template #default="{ row }">
                <span class="idp-nd-item-name">{{ row.itemName }}</span>
              </template>
            </el-table-column>
            <el-table-column label="当前等级" width="100" class-name="col-mid">
              <template #default="{ row }">
                <span class="idp-nd-level">{{ row.currentLevelName || '暂无' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="目标等级" width="100" class-name="col-mid">
              <template #default="{ row }">
                <span class="idp-nd-level is-target">{{ row.targetLevelName || '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="721类型" width="130" class-name="col-mid">
              <template #default="{ row }">
                <span class="idp-nd-cat" :class="`is-cat-${row.category}`">{{ CAT_NAMES[CAT_CHAR[row.category]] }}</span>
                <span class="idp-nd-cat-ops">
                  <el-icon class="idp-nd-cat-add" title="加一条行动" @click="fillAddRowAfter(row)"><Plus /></el-icon>
                </span>
              </template>
            </el-table-column>
            <el-table-column label="具体行动/学习内容" min-width="280">
              <template #default="{ row }">
                <el-input
                  v-model="row.content"
                  type="textarea"
                  :autosize="{ minRows: 1, maxRows: 4 }"
                  maxlength="500"
                  :class="{ 'is-missing': fillIsMissing(row, 'content') }"
                  placeholder="一条填一件事"
                  @change="fillScheduleSave(row.itemId)"
                />
              </template>
            </el-table-column>
            <el-table-column label="衡量标准" min-width="180" class-name="col-mid">
              <template #default="{ row }">
                <el-input
                  v-model="row.measure"
                  type="textarea"
                  :autosize="{ minRows: 1, maxRows: 4 }"
                  maxlength="200"
                  :class="{ 'is-missing': fillIsMissing(row, 'measure') }"
                  placeholder="衡量标准"
                  @change="fillScheduleSave(row.itemId)"
                />
              </template>
            </el-table-column>
            <el-table-column label="责任人" min-width="180" class-name="col-mid">
              <template #default="{ row }">
                <IdpOwnerSearch
                  v-model="row.owners"
                  placeholder="姓名/拼音搜索"
                  :class="{ 'is-missing': fillIsMissing(row, 'owners') }"
                  @update:model-value="fillScheduleSave(row.itemId)"
                />
              </template>
            </el-table-column>
            <el-table-column label="计划完成时间" width="160" class-name="col-mid">
              <template #default="{ row }">
                <el-date-picker
                  v-model="row.dueDate"
                  type="date"
                  value-format="YYYY-MM-DD"
                  :disabled-date="dueDisabled"
                  :class="{ 'is-missing': fillIsMissing(row, 'dueDate') }"
                  placeholder="选择日期"
                  style="width: 100%"
                  @change="fillScheduleSave(row.itemId)"
                />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="90" class-name="col-mid">
              <template #default="{ row }">
                <el-button
                  v-if="fillSiblingCount(row) > 1"
                  link
                  type="danger"
                  size="small"
                  @click="fillRemoveRow(row)"
                >删除</el-button>
              </template>
            </el-table-column>
          </el-table>
          <template v-else-if="!fillTabCanEdit">
            <!-- 对方那侧：终稿同款只读表格 -->
            <IdpPlanDetailTable
              v-if="fillTabRows.length"
              :details="fillTabRows"
              :plan-items="plan?.planItems"
              :show-status="false"
              :show-finish-date="false"
            />
            <p v-else class="idp-nd-empty">{{ fillTabEmptyText }}</p>
          </template>
        </div>
      </template>

      <!-- 绩效填报：第一部分内容（绩效目标 + 能力项） -->
      <template v-if="stageKey === 'part1'">
        <div class="idp-nd-card">
          <h4 class="idp-nd-card-title">第一部分 · 绩效目标与优先发展能力项</h4>
          <template v-if="hasPart1">
            <div class="idp-nd-section">
              <span class="idp-nd-section-label">绩效目标</span>
              <ol class="idp-nd-goals">
                <li v-for="(g, i) in plan?.goals" :key="i">{{ g.content }}</li>
              </ol>
            </div>
            <div class="idp-nd-section">
              <span class="idp-nd-section-label">优先发展能力项</span>
              <div v-for="it in plan?.planItems" :key="it.id" class="idp-nd-ability">
                <div class="idp-nd-ability-line">
                  <b>{{ it.itemName }}</b>
                  <span>当前 {{ it.currentLevelName || '暂无' }} → 目标 {{ it.targetLevelName || '—' }}</span>
                </div>
                <div v-if="it.barriers || it.supportNeeded || it.achieveWay || it.reviewNode" class="idp-nd-ability-ext">
                  <span v-if="it.barriers">障碍/挑战：{{ it.barriers }}</span>
                  <span v-if="it.supportNeeded">需要的支持：{{ it.supportNeeded }}</span>
                  <span v-if="it.achieveWay">衡量达成方式：{{ it.achieveWay }}</span>
                  <span v-if="it.reviewNode">回顾节点：{{ it.reviewNode }}</span>
                </div>
              </div>
            </div>
          </template>
          <p v-else class="idp-nd-empty">第一部分尚未填写</p>
        </div>
      </template>

      <!-- 发起：基本信息 -->
      <template v-if="stageKey === 'start'">
        <div class="idp-nd-card">
          <h4 class="idp-nd-card-title">发起信息</h4>
          <div class="idp-nd-facts">
            <span>周期类型：{{ periodTypeName }}</span>
            <span>周期：{{ plan?.periodStart }} ~ {{ plan?.periodEnd }}</span>
            <span>复盘策略：{{ strategyName }}</span>
            <span>区间数：{{ plan?.totalPeriodCount ?? '—' }}</span>
          </div>
          <p v-if="initRemark" class="idp-nd-remark">发起说明：{{ initRemark }}</p>
        </div>
      </template>

      <!-- 合并生效：固定三列（本人草稿 / 上级草稿 / 合并后计划），没草稿显示占位，布局不随人数变化；
           仅「具体内容」tab 激活时渲染（2026-12-31 修：原先只挂 stageKey，终稿/阶段记录 tab 下也渗出来） -->
      <template v-if="stageKey === 'merge' && ndTab === 'content'">
        <!-- 紧凑模式（移动端）：按 大类 → 能力项 分卡，卡内本人/上级/合并后三段对照，合并后用底色区分 -->
        <template v-if="compact">
          <div v-for="block in mergeCompactBlocks" :key="block.cat" class="idp-nd-cat">
            <h6 class="idp-nd-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h6>
            <div v-for="item in block.items" :key="item.itemName" class="idp-nd-merge-item">
              <p class="idp-nd-group-title">{{ item.itemName }}</p>
              <div class="idp-nd-merge-side">
                <p class="idp-nd-merge-side-label">本人填写（{{ mergeSlot(1)?.authorName ?? '本人' }}）</p>
                <template v-if="item.myRows.length">
                  <div v-for="(row, ri) in item.myRows" :key="ri" class="idp-nd-rowcard">
                    <p class="idp-nd-rowcard-content">{{ row.content }}</p>
                    <div class="idp-nd-rowcard-meta">
                      <span>衡量标准：{{ row.measure || '—' }}</span>
                      <span v-if="row.dueDate">完成时间：{{ row.dueDate }}</span>
                    </div>
                    <p class="idp-nd-rowcard-owners">责任人：{{ ownersStr(row) }}</p>
                  </div>
                </template>
                <p v-else class="idp-nd-empty">未填写</p>
              </div>
              <div class="idp-nd-merge-side">
                <p class="idp-nd-merge-side-label">上级填写（{{ mergeSlot(2)?.authorName ?? '上级' }}）</p>
                <template v-if="item.leaderRows.length">
                  <div v-for="(row, ri) in item.leaderRows" :key="ri" class="idp-nd-rowcard">
                    <p class="idp-nd-rowcard-content">{{ row.content }}</p>
                    <div class="idp-nd-rowcard-meta">
                      <span>衡量标准：{{ row.measure || '—' }}</span>
                      <span v-if="row.dueDate">完成时间：{{ row.dueDate }}</span>
                    </div>
                    <p class="idp-nd-rowcard-owners">责任人：{{ ownersStr(row) }}</p>
                  </div>
                </template>
                <p v-else class="idp-nd-empty">未填写</p>
              </div>
              <div class="idp-nd-merge-side idp-nd-merge-side-final">
                <p class="idp-nd-merge-side-label">合并后</p>
                <template v-if="item.mergedRows.length">
                  <div v-for="(row, ri) in item.mergedRows" :key="ri" class="idp-nd-rowcard" :class="{ 'is-dropped': row.adopted === 0 }">
                    <template v-if="row.adopted !== 0">
                      <p class="idp-nd-rowcard-content">{{ row.content }}</p>
                      <div class="idp-nd-rowcard-meta">
                        <span>衡量标准：{{ row.measure || '—' }}</span>
                        <span v-if="row.dueDate">完成时间：{{ row.dueDate }}</span>
                      </div>
                      <p class="idp-nd-rowcard-owners">
                        责任人：{{ ownersStr(row) }}
                        <span class="idp-nd-rowcard-status" :class="TASK_STATUS[row.status ?? 0]?.cls">{{ TASK_STATUS[row.status ?? 0]?.name }}</span>
                      </p>
                    </template>
                    <p v-else class="idp-nd-rowcard-dropped">不采用</p>
                  </div>
                </template>
                <p v-else class="idp-nd-empty">未合并</p>
              </div>
            </div>
          </div>
        </template>
        <div v-else class="idp-nd-fill-cmp">
          <!-- 顶部说明：本人/上级提交信息 + 合并时间（2026-12-21 用户定，版式对齐对比合并页） -->
          <p class="idp-nd-fill-cmp-meta">
            <span class="is-my">
              <template v-if="mergeSlot(1)">本人「{{ mergeSlot(1)!.authorName }}」 · 提交于 {{ fmtTime(mergeSlot(1)!.submitTime) }}</template>
              <template v-else>本人（尚未提交）</template>
            </span>
            <span class="is-leader">
              <template v-if="mergeSlot(2)">上级「{{ mergeSlot(2)!.authorName }}」 · 提交于 {{ fmtTime(mergeSlot(2)!.submitTime) }}</template>
              <template v-else>上级（尚未提交）</template>
            </span>
            <span v-if="plan?.mergedTime">合并于 {{ fmtTime(plan.mergedTime) }}</span>
          </p>
          <!-- 版式改版（2026-12-30 用户定）：填写页同款一行一条行动；只显示终稿，
               721类型与内容之间加「稿件」列标该行合并时来自本人稿/上级稿（四字段与草稿快照比对推断）；
               同能力项三列合并、721类型同类别合并、稿件同来源合并 -->
          <el-table
            v-if="mergeFinalRows.length"
            :data="mergeFinalRows"
            border
            stripe
            class="idp-nd-ft-table"
            :span-method="mergeFinalSpanMethod"
            :cell-class-name="mergeFinalCellClass"
          >
            <el-table-column label="能力项" width="110" class-name="col-mid">
              <template #default="{ row }">
                <span class="idp-nd-item-name">{{ row.itemName }}</span>
              </template>
            </el-table-column>
            <el-table-column label="当前等级" width="100" class-name="col-mid">
              <template #default="{ row }">
                <span class="idp-nd-level">{{ plan?.planItems?.find(p => p.itemId === row.itemId)?.currentLevelName || '暂无' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="目标等级" width="100" class-name="col-mid">
              <template #default="{ row }">
                <span class="idp-nd-level is-target">{{ plan?.planItems?.find(p => p.itemId === row.itemId)?.targetLevelName || '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="721类型" width="130" class-name="col-mid">
              <template #default="{ row }">
                <span class="idp-nd-cat" :class="`is-cat-${row.category}`">{{ CAT_NAMES[CAT_CHAR[row.category]] }}</span>
              </template>
            </el-table-column>
            <el-table-column label="稿件" width="90" class-name="col-mid">
              <template #default="{ row }">
                <span class="idp-nd-src" :class="`is-src-${row.__source}`">{{ sourceName(row.__source) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="具体行动/学习内容" min-width="280">
              <template #default="{ row }">
                <div class="idp-plan-wrap">{{ row.content || '—' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="衡量标准" min-width="180">
              <template #default="{ row }">
                <div class="idp-plan-wrap">{{ row.measure || '—' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="责任人" width="180" class-name="col-mid">
              <template #default="{ row }">
                <div class="idp-plan-wrap">{{ ownersStr(row) }}</div>
              </template>
            </el-table-column>
            <el-table-column label="计划完成时间" width="160" class-name="col-mid">
              <template #default="{ row }">
                <div class="idp-plan-wrap">{{ row.dueDate || '—' }}</div>
              </template>
            </el-table-column>
          </el-table>
          <p v-else class="idp-nd-empty">双方均未提交草稿，且尚未合并</p>
        </div>
      </template>

      <!-- 执行跟踪（2026-12-21 用户定，PC 改列表版式对齐复盘页）：
           能力项（同能力项合并）| 类别（彩色）| 具体行动/学习内容（带序号多行）| 完成情况 | 状态；
           已复盘区间全部只读；未复盘且本人可复盘 = 与复盘页一致的填写（复盘/状态/整体总结），就地提交；
           未复盘但不可复盘（上级/HR/非我的发展入口）= 只读展示当前任务集。手机端紧凑模式保持卡片 -->
      <template v-if="stageKey === 'track'">
        <template v-if="selectedReview">
          <div class="idp-nd-card">
            <h4 class="idp-nd-card-title">
              {{ selectedReview.periodNo === 0 ? '区间' : `区间${selectedReview.periodNo}` }}
              <span class="idp-nd-draft-time">{{ selectedReview.periodStart }} ~ {{ selectedReview.periodEnd }}</span>
              <span :class="periodCls(selectedReview)" class="idp-nd-track-state">{{ periodName(selectedReview) }}</span>
              <span class="idp-nd-draft-time">任务 {{ selectedReview.taskDone }}/{{ selectedReview.taskTotal }} 完成</span>
              <el-button
                v-if="!readonly && compact && selectedReview.canSelfReview"
                link type="primary"
                class="idp-nd-track-review-btn"
                @click="goReview(selectedReview)"
              >复盘</el-button>
              </h4>
            <!-- 手机端紧凑模式：保持卡片 -->
            <template v-if="compact">
              <div v-if="trackTasks(selectedReview).length" class="idp-nd-track-cards">
                <div v-for="t in trackTasks(selectedReview)" :key="t.taskId" class="idp-nd-track-card">
                  <div class="idp-nd-track-card-top">
                    <span class="idp-nd-track-item">{{ t.itemName }}</span>
                    <span class="idp-nd-track-status" :class="taskCls(t.status)">{{ taskName(t.status) }}</span>
                  </div>
                  <p class="idp-nd-track-content">{{ t.content }}</p>
                  <div class="idp-nd-track-meta">
                    <span>衡量标准：{{ t.measure || '—' }}</span>
                    <span>计划完成时间：{{ t.planDueDate || '—' }}</span>
                    <span>责任人：{{ t.owners?.length ? t.owners.join('、') : '—' }}</span>
                  </div>
                  <!-- 本人/责任人填写的复盘内容 -->
                  <div v-if="t.selfResult != null || t.selfComment" class="idp-nd-track-fill">
                    <span class="idp-nd-track-fill-tag">本人</span>
                    <b :class="t.selfResult === 1 ? 'is-green' : 'is-blue'">{{ t.selfResult === 1 ? '✓ 已完成' : '○ 进行中' }}</b>
                    <span v-if="t.selfComment">{{ t.selfComment }}</span>
                  </div>
                  <div v-for="c in respFills(selectedReview, t)" :key="c.reviewId" class="idp-nd-track-fill is-resp">
                    <span class="idp-nd-track-fill-tag is-resp">责任人</span>
                    <span>{{ c.name }}</span>
                    <span v-if="c.comment">{{ c.comment }}</span>
                  </div>
                </div>
              </div>
              <p v-else class="idp-nd-empty">本区间暂无任务</p>
              <!-- 本人复盘时填的整体总结（可选字段，留空不显示） -->
              <div v-if="selectedReview.selfReview?.content?.trim()" class="idp-nd-overall">
                <h5 class="idp-nd-overall-title">整体总结</h5>
                <p class="idp-nd-overall-text">{{ selectedReview.selfReview.content }}</p>
              </div>
            </template>

            <!-- PC：复盘页同款表格 -->
            <template v-else>
              <p v-if="trackRowEditable" class="idp-nd-track-tip">
                状态只填「完成 / 进行中」两态（默认进行中）；逾期与否由系统按计划完成日期自动判定。
              </p>
              <div v-if="trackFillLoading" class="idp-nd-empty">加载中…</div>
              <el-table
                v-else-if="trackTableRows.length"
                :data="trackTableRows"
                border
                stripe
                row-key="taskId"
                class="idp-nd-track-table"
                :class="{ 'is-hide-track': hideTrack }"
                :span-method="trackSpanMethod"
                :cell-class-name="trackCellClass"
              >
                <el-table-column label="能力项" width="110" class-name="col-mid">
                  <template #default="{ row }">
                    <span class="idp-nd-track-item-name">{{ row.itemName }}</span>
                  </template>
                </el-table-column>
                <el-table-column label="类别" width="120" class-name="col-mid">
                  <template #default="{ row }">
                    <span class="idp-nd-cmp-cat-tag" :class="`is-cat-${row.category}`">
                      {{ CAT_NAMES[CAT_CHAR[row.category]] }}
                    </span>
                  </template>
                </el-table-column>
                <el-table-column label="具体行动/学习内容" min-width="220">
                  <template #default="{ row }">
                    <span class="idp-nd-cmp-content-text">{{ row.content || '—' }}</span>
                  </template>
                </el-table-column>
                <el-table-column label="完成情况" min-width="320">
                  <template #default="{ row }">
                    <el-input
                      v-if="trackRowEditable"
                      v-model="trackRows[row.taskId].comment"
                      type="textarea"
                      :autosize="{ minRows: 1, maxRows: 4 }"
                      maxlength="500"
                      placeholder="复盘说明：进展 / 延期原因等"
                      :class="{ 'is-missing': trackIsMissing(row.taskId) }"
                      @input="clearTrackMissing(row.taskId)"
                    />
                    <div v-else class="idp-nd-cmp-view-measure">{{ row.comment || '—' }}</div>
                  </template>
                </el-table-column>
                <el-table-column label="状态" width="100" class-name="col-mid">
                  <template #default="{ row }">
                    <el-select
                      v-if="trackRowEditable"
                      v-model="trackRows[row.taskId].result"
                      style="width: 100px"
                      size="small"
                    >
                      <el-option label="进行中" :value="0" />
                      <el-option label="完成" :value="1" />
                    </el-select>
                    <span v-else class="idp-nd-track-status-text">{{ trackReadonlyStatus(row) }}</span>
                  </template>
                </el-table-column>
                <!-- 责任人评价列：「下属的计划/下属的复盘」页强制常显（无评价显「未评价」）；
                     其余页面仅该区间存在责任人评价内容时出现 -->
                <el-table-column v-if="trackHasResponsible || alwaysShowResponsible" label="责任人复盘确认" min-width="280">
                  <template #default="{ row }">
                    <template v-if="alwaysShowResponsible">
                      <div v-if="row.respComments?.length" class="idp-nd-track-resp-list is-line">
                        <div v-for="c in row.respComments" :key="c.reviewId" class="idp-nd-track-resp is-line">
                          <span class="idp-nd-track-resp-name">{{ c.name }}：</span>
                          <span class="idp-nd-track-resp-text">{{ c.comment }}</span>
                          <span class="idp-nd-track-resp-date">{{ c.date || '—' }}</span>
                        </div>
                      </div>
                      <span v-else class="idp-nd-track-resp-none">未确认</span>
                    </template>
                    <template v-else>
                      <div v-for="c in row.respComments ?? []" :key="c.reviewId" class="idp-nd-track-resp">
                        <span class="idp-nd-track-resp-name">{{ c.name }}</span>
                        <span class="idp-nd-track-resp-text">{{ c.comment }}</span>
                      </div>
                      <span v-if="!(row.respComments?.length)">—</span>
                    </template>
                  </template>
                </el-table-column>
              </el-table>
              <p v-else class="idp-nd-empty">本区间暂无任务</p>

              <!-- 整体总结：可复盘 = 和复盘页一样可填写；已复盘 = 只读展示 -->
              <div v-if="trackRowEditable" class="idp-nd-overall-edit">
                <span class="idp-nd-overall-label">整体总结（可选）</span>
                <el-input v-model="trackSummary" type="textarea" :rows="3" maxlength="500" />
                <div class="idp-nd-track-actions">
                  <el-button type="primary" :loading="trackSubmitting" @click="submitTrackReview">提交复盘</el-button>
                  <span class="idp-nd-track-note">
                    提交后总进度 +1/N；未完成任务保留在当前任务集，下个区间复盘继续跟进。
                  </span>
                </div>
              </div>
              <div v-else-if="selectedReview.selfReview?.content?.trim()" class="idp-nd-overall">
                <h5 class="idp-nd-overall-title">整体总结</h5>
                <p class="idp-nd-overall-text">{{ selectedReview.selfReview.content }}</p>
              </div>
            </template>
          </div>
        </template>
        <p v-else-if="!periodDots.length" class="idp-nd-empty">该计划没有复盘区间</p>
      </template>

      <!-- 计划结束（2026-12-17 改版）：计划结束=归档，节点下展示发展计划全貌——
           结束信息 → 合并后终稿（带最终状态）→ 各复盘节点的复盘情况（点区间跳执行跟踪细看） -->
      <template v-if="stageKey === 'end'">
        <!-- ① 结束信息 -->
        <div class="idp-nd-card">
          <h4 class="idp-nd-card-title">结束信息</h4>
          <div class="idp-nd-facts">
            <span>结束方式：{{ endTypeName }}</span>
            <span v-if="plan?.endReason">结束原因：{{ plan.endReason }}</span>
            <span v-if="plan?.finishTime">结束时间：{{ fmtTime(plan.finishTime) }}</span>
            <span v-if="showPeriods">复盘情况：已复盘 {{ doneCount }}/{{ periodDots.length }} 个区间</span>
          </div>
        </div>

        <!-- 各复盘节点的复盘情况：区间行点开就地展开该区间复盘内容（再点收起），不再跳节点 -->
        <template v-if="showPeriods">
          <div class="idp-nd-card">
            <h4 class="idp-nd-card-title">各复盘节点情况</h4>
            <template v-for="p in periodDots" :key="p.periodNo">
              <div class="idp-nd-end-period"
                   :class="{ 'is-clickable': p.state !== 'todo', 'is-open': isPeriodExpanded(p.periodNo) }"
                   @click="togglePeriodExpand(p.periodNo)">
                <b class="idp-nd-end-period-label">{{ p.label }}</b>
                <span class="idp-nd-end-period-dates">{{ p.start }} ~ {{ p.end }}</span>
                <span :class="endPeriodCls(p.state)" class="idp-nd-end-period-state">{{ endPeriodStateName(p.state) }}</span>
                <span class="idp-nd-end-period-summary">
                  {{ periodSummary(p) || '本人未提交总结' }}
                </span>
                <span v-if="p.state !== 'todo'" class="idp-nd-end-period-more">{{ isPeriodExpanded(p.periodNo) ? '收起 ˄' : '展开 ˅' }}</span>
              </div>
              <!-- 展开面板：与执行跟踪节点里该区间看到的一致（任务卡 + 整体总结） -->
              <div v-if="isPeriodExpanded(p.periodNo)" class="idp-nd-end-panel">
                <template v-if="expandedReview(p.periodNo)">
                  <div v-if="trackTasks(expandedReview(p.periodNo)!).length" class="idp-nd-track-cards">
                    <div v-for="t in trackTasks(expandedReview(p.periodNo)!)" :key="t.taskId" class="idp-nd-track-card">
                      <div class="idp-nd-track-card-top">
                        <span class="idp-nd-track-item">{{ t.itemName }}</span>
                        <span class="idp-nd-track-status" :class="taskCls(t.status)">{{ taskName(t.status) }}</span>
                      </div>
                      <p class="idp-nd-track-content">{{ t.content }}</p>
                      <div class="idp-nd-track-meta">
                        <span>衡量标准：{{ t.measure || '—' }}</span>
                        <span>计划完成时间：{{ t.planDueDate || '—' }}</span>
                        <span>责任人：{{ t.owners?.length ? t.owners.join('、') : '—' }}</span>
                      </div>
                      <div v-if="t.selfResult != null || t.selfComment" class="idp-nd-track-fill">
                        <span class="idp-nd-track-fill-tag">本人</span>
                        <b :class="t.selfResult === 1 ? 'is-green' : 'is-blue'">{{ t.selfResult === 1 ? '✓ 已完成' : '○ 进行中' }}</b>
                        <span v-if="t.selfComment">{{ t.selfComment }}</span>
                      </div>
                      <template v-if="alwaysShowResponsible">
                        <div v-for="c in respFills(expandedReview(p.periodNo)!, t)" :key="c.reviewId" class="idp-nd-track-fill is-resp is-eval-line">
                          <span class="idp-nd-track-fill-tag is-resp">责任人</span>
                          <span class="idp-nd-track-resp-inline"><span class="idp-nd-track-resp-name">{{ c.name }}：</span><span class="idp-nd-track-resp-text">{{ c.comment }}</span><span class="idp-nd-track-resp-date">{{ c.date || '—' }}</span></span>
                        </div>
                        <div v-if="!respFills(expandedReview(p.periodNo)!, t).length" class="idp-nd-track-fill is-resp">
                          <span class="idp-nd-track-fill-tag is-resp">责任人</span>
                          <span class="idp-nd-track-resp-none">未确认</span>
                        </div>
                      </template>
                      <template v-else>
                        <div v-for="c in respFills(expandedReview(p.periodNo)!, t)" :key="c.reviewId" class="idp-nd-track-fill is-resp">
                          <span class="idp-nd-track-fill-tag is-resp">责任人</span>
                          <span>{{ c.name }}</span>
                          <span v-if="c.comment">{{ c.comment }}</span>
                        </div>
                      </template>
                    </div>
                  </div>
                  <p v-else class="idp-nd-empty">本区间暂无任务</p>
                  <div v-if="expandedReview(p.periodNo)?.selfReview?.content?.trim()" class="idp-nd-overall">
                    <h5 class="idp-nd-overall-title">整体总结</h5>
                    <p class="idp-nd-overall-text">{{ expandedReview(p.periodNo)?.selfReview?.content }}</p>
                  </div>
                </template>
                <p v-else class="idp-nd-empty">该区间暂无复盘数据</p>
              </div>
            </template>
          </div>
        </template>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 进度监控（F7 改版）：图形进度条 + 点节点看详情。
 * 进度条 5 节点按计划状态推算当前位置；各节点时间取 uf_idp_log 中该阶段首次发生记录。
 * 点击已到达节点展示该阶段动态记录，未到达节点不可点；复盘区间虚线框在执行阶段常驻。
 * 作废计划：进度条仍完整展示（走到哪一步停在哪），红点置尾。
 */
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import IdpPlanDetailTable from '@/components/idp/IdpPlanDetailTable.vue'
import IdpOwnerSearch, { type IdpOwnerPicked } from '@/components/idp/IdpOwnerSearch.vue'
import { useUserStore } from '@/stores/user'
import { getIdpReviewFill, getIdpReviews, mergeIdpPlan, saveIdpDraftItem, submitIdpReview } from '@/api/idp'
import type { IdpCategory, IdpDetailRow, IdpDraftCacheItemRequest, IdpDraftItemRequest, IdpLogRow, IdpOwnerRef, IdpPeriodReviews, IdpPeriodRow, IdpPlanDetail, IdpReviewFillView, IdpTrackTaskRow } from '@/types/idp'

const emit = defineEmits<{ reviewed: []; 'draft-saved': [] }>()

const props = defineProps<{
  logs: IdpLogRow[] | null | undefined
  status: number
  /** 复盘策略：1 按月 / 2 按周 / 3 自定义 */
  strategy?: number
  /** 区间列表（详情接口下发，含状态/任务统计） */
  periods?: IdpPeriodRow[] | null
  /** 计划详情（节点内容展示用：基本信息/第一部分/明细/结束信息） */
  plan?: IdpPlanDetail | null
  /** 复盘数据（接口 14，状态 ≥3 才拉）：执行跟踪节点按区间展示内容 */
  reviews?: IdpPeriodReviews[] | null
  /** 紧凑卡片模式（移动端详情页）：草稿/明细不用表格，一条记录一块卡片纵向堆叠 */
  compact?: boolean
  /** 「我的发展」个人链路：跳复盘时带回 ?bare=1 免菜单 + ?maskSelf=1 脱敏（2026-12-19 补链） */
  bare?: boolean
  maskSelf?: boolean
  /** 隐藏顶部一级进度图（六节点进度条 + 指向时间轨的竖线箭头）；「我的复盘」页用，其余照旧 */
  hideTrack?: boolean
  /** 只读（「下属的计划」页用）：不出现任何操作入口（就地复盘、复盘按钮）。
   *  2026-12-30 语义收窄：只关「流程操作」；双方填写节点自己一侧的内容仍可就地编辑 */
  readonly?: boolean
  /** 责任人复盘确认列强制常显（「下属的计划/下属的复盘」页用）：无确认显「未确认」，
   *  有确认按【确认人 / 确认内容 / 确认日期】逐条分块展示（多人确认可见） */
  alwaysShowResponsible?: boolean
}>()

type NodeState = 'done' | 'current' | 'todo' | 'cancelled'
interface Node {
  key: string
  label: string
  state: NodeState
  time: string
}

/** 日志动作 → 节点归属（取该动作首次出现时间） */
const ACTION_AT: Record<string, string[]> = {
  start: ['发起'],
  part1: ['提交第一部分'],
  fill: ['提交草稿', '待合并', '撤回草稿'],
  merge: ['合并', '驳回'],
  track: ['催办', '区间复盘', '责任人评价'],
  end: ['计划结束', '手动提前结束'],
}

/** 状态（IdpPlanServiceImpl）：0 草稿 1 双方填写 2 待合并 3 执行中 4 已结束 5 已作废 */
const CURRENT_IDX: Record<number, number> = {
  0: 1,
  1: 2,
  2: 3,
  3: 4,
  4: 5,
}

const cancelled = computed(() => props.status === 5)

const fmtTime = (s?: string) => (s ? s.replace('T', ' ').slice(0, 16) : '')

const ownersStr = (row: { owners?: IdpOwnerRef[] | null }) =>
  row.owners?.map(o => o.name).join('、') || '—'

/** 某节点首次发生时间（logs 按写入顺序，倒着找最早的） */
const firstAt = (keys: string[]) => {
  if (!props.logs?.length) return ''
  for (const log of props.logs) {
    if (keys.includes(log.action)) return fmtTime(log.createTime)
  }
  return ''
}

const nodes = computed<Node[]>(() => {
  const labels = ['发起', '绩效填报', '双方填写', '合并生效', '执行跟踪', '计划结束']
  const stageKeys = ['start', 'part1', 'fill', 'merge', 'track', 'end']
  const currentIdx = CURRENT_IDX[props.status] ?? 1
  return labels.map((label, i) => {
    const keys = ACTION_AT[stageKeys[i]] ?? []
    let state: NodeState
    if (cancelled.value) {
      // 作废：已发生时间的节点标 done，之后全部 cancelled（红）
      state = keys.length && firstAt(keys) ? 'done' : 'cancelled'
      if (i > 0 && state === 'done' && !firstAt(keys)) state = 'cancelled'
    } else {
      state = i < currentIdx ? 'done' : i === currentIdx ? 'current' : 'todo'
    }
    return { key: label, label, state, time: firstAt(keys) }
  })
})

/** 作废时给说明文案用的「停在哪一步」 */
const currentNodeLabel = computed(() => {
  const last = [...nodes.value].reverse().find((n) => n.state === 'done')
  return last?.label ?? '发起'
})

/* —— 点节点看详情 —— */

/** 节点是否已到达（可点击）：done/current 都算；作废计划里已发生时间的节点也算 */
const clickable = (node: Node) =>
  cancelled.value ? node.state === 'done' : node.state === 'done' || node.state === 'current'

/** 默认选中当前节点；切换计划后重置 */
const selectedKey = ref('')
/** 详情区 tab：content 具体内容（默认）/ self-draft 本人稿 + leader-draft 上级稿（双方填写节点）/ final 终稿（仅合并生效显示，且该节点默认停在终稿）/ logs 阶段记录 */
const ndTab = ref<'logs' | 'content' | 'self-draft' | 'leader-draft' | 'final'>('content')
/** 节点选中后详情区默认停的 tab：合并生效默认看终稿，双方填写默认看本人稿，其余默认具体内容 */
const defaultTabFor = (key: string) => (key === '合并生效' ? 'final' : key === '双方填写' ? 'self-draft' : 'content') as 'content' | 'final' | 'self-draft'
watch(
  () => props.logs,
  () => {
    selectedKey.value = ''
    ndTab.value = 'self-draft'
  },
)
const selected = computed(
  () => nodes.value.find((n) => n.key === selectedKey.value) ?? nodes.value.find((n) => n.state === 'current') ?? nodes.value[0],
)
const selectNode = (node: Node) => {
  if (!clickable(node)) return
  selectedKey.value = node.key
  ndTab.value = defaultTabFor(node.key)
}
/** 未点节点、默认落在当前节点时，同样按节点给默认 tab（合并生效→终稿，双方填写→本人稿） */
watch(
  () => selected.value?.key,
  (key) => {
    ndTab.value = defaultTabFor(key ?? '')
  },
  { immediate: true },
)
/** 当前选中节点（非执行跟踪）的动态记录 */
const LABEL_KEY: Record<string, string> = {
  发起: 'start',
  绩效填报: 'part1',
  双方填写: 'fill',
  合并生效: 'merge',
  执行跟踪: 'track',
  计划结束: 'end',
}
const selectedLogs = computed(() => {
  if (!selected.value) return []
  const keys = ACTION_AT[LABEL_KEY[selected.value.key]] ?? []
  return (props.logs ?? []).filter((log) => keys.includes(log.action))
})

/** 当前选中节点对应的阶段 key（start/fill/merge/track/end） */
const stageKey = computed(() => LABEL_KEY[selected.value?.key ?? ''] ?? '')

/* —— 节点内容展示（数据全部来自详情接口，不改后端） —— */

const PERIOD_TYPE_NAMES: Record<number, string> = { 1: '年度', 2: '季度', 3: '自定义' }
const STRATEGY_NAMES: Record<number, string> = { 1: '按月', 2: '按周', 3: '自定义区间' }
const END_TYPE_NAMES: Record<number, string> = { 1: '周期到', 2: '提前完成', 3: '手动结束', 4: '离职终止' }

const CAT_NAMES: Record<string, string> = { A: '在岗历练', B: '他人辅导', C: '课堂学习' }
/** 明细行状态（与详情页一致）：0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成 */
const TASK_STATUS: Record<number, { name: string; cls: string }> = {
  0: { name: '进行中', cls: 'is-blue' },
  1: { name: '已完成', cls: 'is-green' },
  2: { name: '已逾期', cls: 'is-orange' },
  3: { name: '逾期完成', cls: 'is-ink' },
}

const plan = computed(() => props.plan ?? null)

/**
 * 双方填写节点就地编辑（2026-12-30 用户定「修改就是内容可编辑，不是按钮」）：
 * 合并前（状态 1/2）登录人是本人或上级时，自己那一侧的内容直接可编辑，
 * 改动防抖自动保存（saveIdpDraftItem 写回正式草稿快照，改完即对合并页生效）。
 * readonly（下属的计划页）只关流程操作，自己一侧照样可改——这正是上级改自己内容的入口。
 */
const EDITABLE_STATUS = new Set([1, 2])
const myRole = computed<1 | 2 | null>(() => {
  if (!props.plan || !EDITABLE_STATUS.has(props.status)) return null
  const uid = userStore.user?.resourceId
  if (uid === props.plan.resourceId) return 1
  if (uid === props.plan.leaderResourceId) return 2
  return null
})
/** 某侧是否可就地编辑：该侧 = 登录人 + 该侧已提交（有快照才有内容可改） */
const canEditOwn = (role: number) => myRole.value === role && !!mergeSlot(role as 1 | 2)

/* —— 双方填写节点 · 本人稿/上级稿 tab · 填写页同款编辑（2026-12-30 用户定「跟填报页面一样」） —— */

/** 编辑表格行：与填写页 IdpFillTable.EditRow 同构 */
interface FillEditRow {
  key: number
  itemId: number
  itemName: string
  currentLevelName?: string
  targetLevelName?: string
  category: 1 | 2 | 3
  content: string
  measure: string
  dueDate?: string
  owners: IdpOwnerPicked[]
}

/** 编辑态行（自己那侧 tab 渲染）：drafts 变化时重建 */
const fillEditRows = ref<FillEditRow[]>([])
const fillSaving = reactive(new Set<number>())
const fillFailed = reactive(new Set<number>())
const fillMissing = ref<Set<number>>(new Set())
const fillSaveTimers = new Map<number, number>()
let fillKeySeq = 1
let fillSaveStopped = false

/** 完成时间只能在计划周期内选（与填写页同口径） */
const dueDisabled = (d: Date) => {
  const s = plan.value?.periodStart
  const e = plan.value?.periodEnd
  if (!s || !e) return false
  const day = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
  return day < s || day > e
}

/** 草稿快照 + 计划能力项 → 固定网格行（同填写页 hydrate：每个能力项 × 三类至少一行）。
 *  2026-12-30 三次修：watch 必须在 userStore（1673）/groupByCat（1440）声明之后注册——
 *  immediate 首跑同步求值 fillTabCanEdit→myRole→userStore、draftCards→groupByCat，
 *  任一引用点声明在 watch 之后即踩 TDZ，抛错被 Vue 吞掉 → fillEditRows 永远空 → 表格空白 */
const rebuildFillRows = () => {
  const role = fillTabRole.value
  const d = plan.value?.drafts?.find(x => x.authorRole === role)
  if (!fillTabCanEdit.value) {
    fillEditRows.value = []
    return
  }
  const toRow = (
    pi: { itemId: number; itemName: string; currentLevelName?: string; targetLevelName?: string },
    cat: 1 | 2 | 3,
    hit?: IdpDetailRow,
  ): FillEditRow => ({
    key: fillKeySeq++,
    itemId: pi.itemId,
    itemName: pi.itemName,
    currentLevelName: pi.currentLevelName,
    targetLevelName: pi.targetLevelName,
    category: cat,
    content: (hit?.content ?? '').trim(),
    measure: hit?.measure ?? '',
    dueDate: hit?.dueDate,
    owners: (hit?.owners ?? []).map(o => ({ resourceId: o.resourceId, name: o.name })),
  })
  const out: FillEditRow[] = []
  for (const pi of plan.value?.planItems ?? []) {
    for (const cat of [1, 2, 3] as const) {
      const hits = (d?.items ?? []).filter(it => it.itemId === pi.itemId && Number(it.category) === cat)
      if (!hits.length) {
        out.push(toRow(pi, cat))
        continue
      }
      for (const hit of hits) out.push(toRow(pi, cat, hit))
    }
  }
  // 草稿里独有的历史手填项追加在末尾防丢
  for (const it of d?.items ?? []) {
    if (out.some(r => r.itemId === it.itemId && r.category === Number(it.category))) continue
    let pi = (plan.value?.planItems ?? []).find(p => p.itemId === it.itemId)
    if (!pi) {
      pi = { id: -fillKeySeq++, sort: 999, itemId: it.itemId, itemName: it.itemName, targetLevelName: it.targetLevelName }
    }
    out.push(toRow(pi, Number(it.category) as 1 | 2 | 3, it))
  }
  fillEditRows.value = out
}

/** 同能力项连续段（能力项/当前等级/目标等级三列合并） */
const fillItemSpans = computed(() => {
  const spans = new Map<number, [number, number]>()
  const list = fillEditRows.value
  let i = 0
  while (i < list.length) {
    const itemId = list[i].itemId
    let j = i + 1
    while (j < list.length && list[j].itemId === itemId) j++
    spans.set(itemId, [i, j - i])
    i = j
  }
  return spans
})

/** 同能力项同类别连续段（721类型列合并 + 加行落位） */
const fillCatSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = fillEditRows.value
  let i = 0
  while (i < list.length) {
    const key = `${list[i].itemId}|${list[i].category}`
    let j = i + 1
    while (j < list.length && `${list[j].itemId}|${list[j].category}` === key) j++
    spans.set(key, [i, j - i])
    i = j
  }
  return spans
})

/** 类别块首行（块边界稍深分隔线） */
const fillRowCatSpans = computed(() => {
  const map = new Map<number, boolean>()
  for (const [, [start]] of fillCatSpans.value) map.set(fillEditRows.value[start].key, true)
  return map
})

/** 一行四项是否填全 */
const fillRowComplete = (row: FillEditRow) =>
  !!row.content.trim() && !!row.measure.trim() && !!row.dueDate && row.owners.length > 0

const fillRowClass = ({ row }: { row: FillEditRow }) => {
  const cls: string[] = []
  if (fillMissing.value.has(row.key) && !fillRowComplete(row)) cls.push('is-missing-row')
  if (fillRowCatSpans.value.get(row.key)) cls.push('is-cat-block-start')
  return cls.join(' ')
}

const fillCellClass = ({ columnIndex }: { columnIndex: number }) => (columnIndex < 4 ? 'col-plain' : '')

/** 合并单元格：能力项(0/1/2)按同能力项合并，721类型(3)按同能力项+同类别合并 */
const fillSpanMethod = ({ rowIndex, columnIndex }: { rowIndex: number; columnIndex: number }) => {
  const row = fillEditRows.value[rowIndex]
  if (!row) return [1, 1]
  if (columnIndex === 3) {
    const span = fillCatSpans.value.get(`${row.itemId}|${row.category}`)
    if (!span) return [1, 1]
    const [start, count] = span
    return rowIndex === start ? [count, 1] : [0, 0]
  }
  if (columnIndex !== 0 && columnIndex !== 1 && columnIndex !== 2) return [1, 1]
  const span = fillItemSpans.value.get(row.itemId)
  if (!span) return [1, 1]
  const [start, count] = span
  return rowIndex === start ? [count, 1] : [0, 0]
}

const fillIsMissing = (row: FillEditRow, field: 'content' | 'measure' | 'dueDate' | 'owners') => {
  if (!fillMissing.value.has(row.key)) return false
  if (field === 'owners') return row.owners.length === 0
  if (field === 'dueDate') return !row.dueDate
  return !row[field].trim()
}

/** 同能力项同类别的行数（删到 1 行不给删，与填写页同规则） */
const fillSiblingCount = (row: FillEditRow) =>
  fillEditRows.value.filter(r => r.itemId === row.itemId && r.category === row.category).length

/** 加行：该行下方插同能力项同类别空行 */
const fillAddRowAfter = (row: FillEditRow) => {
  const idx = fillEditRows.value.findIndex(r => r.key === row.key)
  if (idx < 0) return
  fillEditRows.value.splice(idx + 1, 0, {
    key: fillKeySeq++,
    itemId: row.itemId,
    itemName: row.itemName,
    currentLevelName: row.currentLevelName,
    targetLevelName: row.targetLevelName,
    category: row.category,
    content: '',
    measure: '',
    dueDate: undefined,
    owners: [],
  })
  fillScheduleSave(row.itemId)
}

const fillRemoveRow = (row: FillEditRow) => {
  if (fillSiblingCount(row) <= 1) return
  const itemId = row.itemId
  fillEditRows.value = fillEditRows.value.filter(r => r.key !== row.key)
  fillScheduleSave(itemId)
}

/** 一个能力项的行数据 → save-item 接口入参（按能力项覆盖，三类别一起送） */
const fillGroupItems = (itemId: number): IdpDraftCacheItemRequest[] =>
  fillEditRows.value.filter(r => r.itemId === itemId).map(r => ({
    category: r.category as IdpCategory,
    content: r.content.trim(),
    measure: r.measure.trim(),
    dueDate: r.dueDate || undefined,
    ownerIds: r.owners.map(o => o.resourceId),
  }))

const fillScheduleSave = (itemId: number, delay = 600) => {
  if (fillSaveStopped) return
  const old = fillSaveTimers.get(itemId)
  if (old !== undefined) window.clearTimeout(old)
  fillSaveTimers.set(itemId, window.setTimeout(() => {
    fillSaveTimers.delete(itemId)
    void fillSaveItemNow(itemId)
  }, delay))
}

const fillSaveItemNow = async (itemId: number): Promise<void> => {
  if (fillSaveStopped || !props.plan) return
  if (fillSaving.has(itemId)) {
    fillScheduleSave(itemId, 300)
    return
  }
  const items = fillGroupItems(itemId)
  if (!items.length) return
  fillSaving.add(itemId)
  try {
    await saveIdpDraftItem(props.plan.id, { itemId, items })
    fillFailed.delete(itemId)
    emit('draft-saved')
  } catch {
    fillFailed.add(itemId)
  } finally {
    fillSaving.delete(itemId)
  }
}

/** 保存状态提示 */
const editSaveHint = computed(() => {
  if (fillSaving.size) return '保存中…'
  if (fillFailed.size) return '有改动未保存，改后会自动重试'
  return ''
})

onBeforeUnmount(() => {
  fillSaveStopped = true
  for (const t of fillSaveTimers.values()) window.clearTimeout(t)
})
const periodTypeName = computed(() => PERIOD_TYPE_NAMES[Number(plan.value?.periodType)] ?? '—')
const strategyName = computed(() => STRATEGY_NAMES[Number(plan.value?.reviewStrategy)] ?? '—')
const endTypeName = computed(() => END_TYPE_NAMES[Number(plan.value?.endType)] ?? '—')

/** 发起说明：detail.remark 是「发起」日志整条留痕，尾部「说明=xxx」才是说明本身 */
const initRemark = computed(() => {
  const s = plan.value?.remark
  if (!s) return ''
  const idx = s.indexOf('说明=')
  return idx < 0 ? '' : s.slice(idx + '说明='.length)
})

const hasPart1 = computed(() => !!(plan.value?.goals?.length || plan.value?.planItems?.length))

/** 双方草稿（双方填写节点）：每人一张卡，明细按 A/B/C 分组（同合并明细口径） */
const draftCards = computed(() =>
  (plan.value?.drafts ?? []).map((d) => ({
    authorRole: d.authorRole,
    authorName: d.authorName,
    submitTime: d.submitTime,
    blocks: groupByCat(d.items),
  })),
)

/** 合并生效节点按角色取草稿槽位：列位固定为 本人=1、上级=2，不随提交顺序变化 */
const mergeSlot = (role: 1 | 2) => draftCards.value.find((d) => d.authorRole === role)

/* —— 双方填写节点 · 本人稿/上级稿两 tab（2026-12-30 用户定，版式对齐终稿） —— */

/** 当前 tab 对应的草稿侧：self-draft = 本人(1)，leader-draft = 上级(2) */
const fillTabSide = computed<'self' | 'leader'>(() => (ndTab.value === 'leader-draft' ? 'leader' : 'self'))
const fillTabRole = computed<1 | 2>(() => (fillTabSide.value === 'self' ? 1 : 2))
/** 当前 tab 的草稿槽位（没提交为 undefined） */
const fillTabSlot = computed(() => mergeSlot(fillTabRole.value))
const fillTabRoleName = computed(() => (fillTabRole.value === 1 ? '本人' : '上级'))
/** 自己那一侧的 tab 才可就地编辑（规则不变：本人改本人稿、上级改上级稿，合并前） */
const fillTabCanEdit = computed(() => canEditOwn(fillTabRole.value))
/** 当前 tab 该侧草稿的明细行（只读展示 + 编辑副本落点都是它），带原下标 __idx 供编辑 cellKey 定位 */
const fillTabRows = computed<(IdpDetailRow & { __idx: number })[]>(() => {
  const d = plan.value?.drafts?.find(x => x.authorRole === fillTabRole.value)
  return (d?.items ?? []).map((r, i) => ({ ...r, __idx: i }))
})
const fillTabEmptyText = computed(() => (fillTabSlot.value ? '该侧没有填写内容' : '尚未提交'))

/** compact 卡片块（对齐终稿 compact：大类 → 能力项 → 行卡），只取当前 tab 该侧 */
const fillTabBlocks = computed(() => (fillTabSlot.value?.blocks ?? []))

/* —— compact（移动端）自己侧就地编辑：以「大类|能力项」块为单位的行副本 —— */

/** compact 编辑副本：key = `${cat}|${itemName}` → 行数组（与 fillTabBlocks 同构的本地副本） */
const compactEdits = ref(new Map<string, { content: string; measure: string; dueDate?: string; owners: IdpOwnerPicked[] }[]>())
const compactSaveTimers = new Map<string, number>()

/** compact 编辑副本随草稿变化作废重建（非 immediate，无首跑时序问题；源含 fillTabRole——切 tab 副本也作废） */
watch(() => [props.plan?.id, props.plan?.drafts?.map(d => `${d.authorRole}:${d.submitTime}`).join(','), fillTabRole.value],
  () => {
    compactEdits.value = new Map()
    for (const t of compactSaveTimers.values()) window.clearTimeout(t)
    compactSaveTimers.clear()
  })

/** 取 compact 块内某行的可编辑副本（无则从行落副本） */
const compactCellOf = (cat: string, itemName: string, ri: number) => {
  const key = `${cat}|${itemName}`
  let cells = compactEdits.value.get(key)
  if (!cells) {
    const item = fillTabBlocks.value.find(b => b.cat === cat)?.items.find(i => i.itemName === itemName)
    cells = (item?.rows ?? []).map(r => ({
      content: r.content ?? '',
      measure: r.measure ?? '',
      dueDate: r.dueDate,
      owners: (r.owners ?? []).map(o => ({ resourceId: o.resourceId, name: o.name })),
    }))
    compactEdits.value.set(key, cells)
  }
  return cells[ri]
}

/** compact 块内行数（删到 1 行不给删） */
const compactSiblingCount = (cat: string, itemName: string) =>
  compactCellOf(cat, itemName, 0) ? compactEdits.value.get(`${cat}|${itemName}`)!.length : 0

const compactSave = (cat: string, itemName: string, delay = 600) => {
  if (fillSaveStopped) return
  const key = `${cat}|${itemName}`
  const old = compactSaveTimers.get(key)
  if (old !== undefined) window.clearTimeout(old)
  compactSaveTimers.set(key, window.setTimeout(() => {
    compactSaveTimers.delete(key)
    void compactSaveNow(cat, itemName)
  }, delay))
}

/** compact 块保存：整块行送 save-item（能力项定位沿用 itemName → planItemId） */
const compactSaveNow = async (cat: string, itemName: string) => {
  if (fillSaveStopped || !props.plan) return
  const cells = compactEdits.value.get(`${cat}|${itemName}`)
  if (!cells?.length) return
  const itemId = (plan.value?.planItems ?? []).find(p => p.itemName === itemName)?.itemId
  if (!itemId) return
  const items: IdpDraftCacheItemRequest[] = cells.map(c => ({
    category: catNoOf(cat) as IdpCategory,
    content: c.content.trim(),
    measure: c.measure.trim(),
    dueDate: c.dueDate || undefined,
    ownerIds: c.owners.map(o => o.resourceId),
  }))
  try {
    await saveIdpDraftItem(props.plan.id, { itemId, items })
    emit('draft-saved')
  } catch {
    ElMessage.error('保存失败，请重试')
  }
}

const compactAddRow = (cat: string, itemName: string) => {
  const cells = compactCellOf(cat, itemName, 0)
  if (!cells) return
  compactEdits.value.get(`${cat}|${itemName}`)!.push({ content: '', measure: '', dueDate: undefined, owners: [] })
  compactSave(cat, itemName)
}

const compactRemoveRow = (cat: string, itemName: string, ri: number) => {
  const key = `${cat}|${itemName}`
  const cells = compactEdits.value.get(key)
  if (!cells || cells.length <= 1) return
  cells.splice(ri, 1)
  compactSave(cat, itemName)
}

onBeforeUnmount(() => {
  for (const t of compactSaveTimers.values()) window.clearTimeout(t)
})

/** 明细行按培养类别 → 能力项分组（与 detailBlocks 同构） */
const groupByCat = (rows: IdpDetailRow[]) => {
  const CAT_OF: Record<number, string> = { 1: 'A', 2: 'B', 3: 'C' }
  const blocks: { cat: string; items: { itemName: string; rows: IdpDetailRow[] }[] }[] = (
    ['A', 'B', 'C'] as const
  ).map((cat) => ({ cat, items: [] }))
  const indexOf = new Map(blocks.map((b, i) => [b.cat, i]))
  for (const d of rows) {
    const cat = CAT_OF[Number(d.category)] ?? 'A'
    const block = blocks[indexOf.get(cat)!]
    const key = d.itemName || '未命名'
    let item = block.items.find((i) => i.itemName === key)
    if (!item) {
      item = { itemName: key, rows: [] }
      block.items.push(item)
    }
    item.rows.push(d)
  }
  return blocks.filter((b) => b.items.length > 0)
}

/** 合并后的计划明细，按 A/B/C 分组（同详情页 catBlocks 口径） */
const detailBlocks = computed(() => groupByCat(plan.value?.details ?? []))

/** 大类字母 → 数字（就地编辑 cellKey/接口入参用） */
const catNoOf = (cat: string) => ({ A: 1, B: 2, C: 3 })[cat] ?? 1

/**
 * 合并生效节点三方全集对齐（PC 三列 / 移动单卡共用）：大类（A/B/C 固定全列）×
 * 能力项（第一部分选定序全集，草稿/终稿独有的历史手填项追加在末尾防丢行）。
 * 各方没填就是空数组——模板显「没选择」/「未合并」，不采用行由 adopted=0 标「不采用」。
 * 排序与填写页/合并页一致（planItems 选定序）。
 */
const mergeAlignedBlocks = computed(() => {
  const myBlocks = mergeSlot(1)?.blocks ?? []
  const leaderBlocks = mergeSlot(2)?.blocks ?? []
  const mergedBlocks = detailBlocks.value
  // 能力项全集：先第一部分选定序，草稿/终稿独有的（历史手填）追加防丢
  const orderOf = new Map<string, number>()
  ;(plan.value?.planItems ?? []).forEach((p, i) => orderOf.set(p.itemName, i))
  const names = [...new Set<string>([
    ...(plan.value?.planItems ?? []).map((p) => p.itemName),
    ...myBlocks.flatMap((b) => b.items.map((i) => i.itemName)),
    ...leaderBlocks.flatMap((b) => b.items.map((i) => i.itemName)),
    ...mergedBlocks.flatMap((b) => b.items.map((i) => i.itemName)),
  ])].sort((a, b) => (orderOf.get(a) ?? 1e9) - (orderOf.get(b) ?? 1e9))
  if (!names.length) return []
  // A/B/C 三块固定全列：某人某大类没填任何行，块内格子显「没选择」
  return (['A', 'B', 'C'] as const).map((cat) => {
    const my = myBlocks.find((b) => b.cat === cat)
    const leader = leaderBlocks.find((b) => b.cat === cat)
    const merged = mergedBlocks.find((b) => b.cat === cat)
    const items = names.map((itemName) => ({
      itemName,
      myRows: my?.items.find((i) => i.itemName === itemName)?.rows ?? [],
      leaderRows: leader?.items.find((i) => i.itemName === itemName)?.rows ?? [],
      mergedRows: merged?.items.find((i) => i.itemName === itemName)?.rows ?? [],
    }))
    return { cat, items }
  })
})

/**
 * 紧凑模式（移动端）合并生效节点：同 PC 全集口径（mergeAlignedBlocks），单卡堆叠渲染。
 */
const mergeCompactBlocks = mergeAlignedBlocks

/* —— 合并生效节点 · 具体内容改版（2026-12-30 用户定）：终稿行 + 稿件来源列 —— */

/** 类别数字 → A/B/C 字母（与 CAT_NAMES 配套） */
const CAT_CHAR: Record<number, string> = { 1: 'A', 2: 'B', 3: 'C' }

/** 稿件来源：1 本人稿 / 2 上级稿 / 0 双方一致或推断不出 */
type RowSource = 0 | 1 | 2

/** 终稿行 + 推断的稿件来源（同一份 IdpDetailRow 原字段全保留，供表格插槽直取） */
interface MergeFinalRow extends IdpDetailRow {
  __source: RowSource
}

/** 四字段完全一致比对（内容/衡量/时间/责任人——终稿就是从草稿原样复制的，比对可精确判定来源） */
const sameRow = (a: IdpDetailRow, b: IdpDetailRow) =>
  (a.content ?? '').trim() === (b.content ?? '').trim()
  && (a.measure ?? '').trim() === (b.measure ?? '').trim()
  && (a.dueDate ?? '') === (b.dueDate ?? '')
  && ownersStr(a) === ownersStr(b)

/** 未消费标记：同 key 草稿行被一条终稿行匹配后不再参与后续匹配（防多行同内容重复计数） */
const consumeMatch = (
  pool: IdpDetailRow[],
  used: boolean[],
  row: IdpDetailRow,
): number => {
  for (let i = 0; i < pool.length; i++) {
    if (!used[i] && sameRow(pool[i], row)) {
      used[i] = true
      return i
    }
  }
  return -1
}

/**
 * 合并生效「具体内容」数据源（2026-12-30 用户定 A 方案）：
 * - 已合并（有终稿明细）：只展示终稿（adopted!=0），「稿件」列 = 该行合并时来自谁——
 *   与两份草稿快照按四字段原样比对推断：仅命中本人稿 → 本人稿；仅命中上级稿 → 上级稿；
 *   两边都命中（同一行双方填得一致）或都未命中（合并时手工改过）→ 双方。
 * - 待合并（终稿未生成）：展示两份草稿并排（本人稿在前、上级稿在后），
 *   稿件列直接按草稿归属标「本人稿/上级稿」——该阶段天然有值。
 * 纯前端推断，不改表结构，对已合并存量计划同样生效。
 */
const mergeFinalRows = computed<MergeFinalRow[]>(() => {
  const selfItems = plan.value?.drafts?.find(d => d.authorRole === 1)?.items ?? []
  const leaderItems = plan.value?.drafts?.find(d => d.authorRole === 2)?.items ?? []
  const details = (plan.value?.details ?? []).filter(d => d.adopted !== 0)
  // 已合并：终稿行 + 来源推断
  if (details.length) {
    const selfPool = selfItems
    const leaderPool = leaderItems
    const selfUsed = new Array(selfPool.length).fill(false)
    const leaderUsed = new Array(leaderPool.length).fill(false)
    return details.map(d => {
      const si = consumeMatch(selfPool, selfUsed, d)
      const li = consumeMatch(leaderPool, leaderUsed, d)
      const source: RowSource = si >= 0 && li < 0 ? 1 : li >= 0 && si < 0 ? 2 : 0
      return { ...d, __source: source }
    })
  }
  // 待合并：两份草稿并排（同能力项同类别相邻聚簇，能力项序已由填写页保证，这里稳定排序即可）
  const asRow = (d: IdpDetailRow, source: RowSource): MergeFinalRow => ({ ...d, __source: source })
  const orderOf = new Map<string, number>()
  ;(plan.value?.planItems ?? []).forEach((p, i) => orderOf.set(p.itemName, i))
  const catOf = (r: IdpDetailRow) => Number(r.category) || 1
  const rows = [
    ...selfItems.map(d => asRow(d, 1 as RowSource)),
    ...leaderItems.map(d => asRow(d, 2 as RowSource)),
  ]
  return rows.sort((a, b) =>
    (orderOf.get(a.itemName ?? '') ?? 1e9) - (orderOf.get(b.itemName ?? '') ?? 1e9)
    || (a.itemId - b.itemId)
    || catOf(a) - catOf(b)
    || (a.__source - b.__source)
    || (a.sort ?? 0) - (b.sort ?? 0))
})

/** 同能力项连续段（能力项/当前等级/目标等级三列合并）：itemId → [起始下标, 跨度] */
const mergeFinalItemSpans = computed(() => {
  const spans = new Map<number, [number, number]>()
  const list = mergeFinalRows.value
  let i = 0
  while (i < list.length) {
    const itemId = list[i].itemId
    let j = i + 1
    while (j < list.length && list[j].itemId === itemId) j++
    spans.set(itemId, [i, j - i])
    i = j
  }
  return spans
})

/** 同能力项同类别连续段（721类型列合并）：`${itemId}|${category}` → [起始下标, 跨度] */
const mergeFinalCatSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = mergeFinalRows.value
  let i = 0
  while (i < list.length) {
    const key = `${list[i].itemId}|${list[i].category}`
    let j = i + 1
    while (j < list.length && `${list[j].itemId}|${list[j].category}` === key) j++
    spans.set(key, [i, j - i])
    i = j
  }
  return spans
})

/** 同能力项同类别同来源连续段（稿件列合并）：`${itemId}|${category}|${source}` → [起始下标, 跨度] */
const mergeFinalSrcSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = mergeFinalRows.value
  let i = 0
  while (i < list.length) {
    const key = `${list[i].itemId}|${list[i].category}|${list[i].__source}`
    let j = i + 1
    while (j < list.length && `${list[j].itemId}|${list[j].category}|${list[j].__source}` === key) j++
    spans.set(key, [i, j - i])
    i = j
  }
  return spans
})

/** 合并生效表格合并单元格：前三列按能力项、721类型按能力项+类别、稿件列按能力项+类别+来源 */
const mergeFinalSpanMethod = ({ rowIndex, columnIndex }: { rowIndex: number; columnIndex: number }) => {  const row = mergeFinalRows.value[rowIndex]
  if (!row) return [1, 1]
  if (columnIndex === 4) {
    const span = mergeFinalSrcSpans.value.get(`${row.itemId}|${row.category}|${row.__source}`)
    if (!span) return [1, 1]
    const [start, count] = span
    return rowIndex === start ? [count, 1] : [0, 0]
  }
  if (columnIndex === 3) {
    const span = mergeFinalCatSpans.value.get(`${row.itemId}|${row.category}`)
    if (!span) return [1, 1]
    const [start, count] = span
    return rowIndex === start ? [count, 1] : [0, 0]
  }
  if (columnIndex !== 0 && columnIndex !== 1 && columnIndex !== 2) return [1, 1]
  const span = mergeFinalItemSpans.value
  const s = span.get(row.itemId)
  if (!s) return [1, 1]
  const [start, count] = s
  return rowIndex === start ? [count, 1] : [0, 0]
}

/** 稿件来源显示名 */
const sourceName = (s: RowSource) => (s === 1 ? '本人稿' : s === 2 ? '上级稿' : '双方')

/** 合并生效表格：前四列（能力项/当前等级/目标等级/721类型）不参与隔行底色 */
const mergeFinalCellClass = ({ columnIndex }: { columnIndex: number }) =>
  columnIndex < 4 ? 'col-plain' : ''

/* —— 复盘区间链（执行跟踪节点展开） —— */

/** 区间展示态（两态模型 sql/82）：todo 未复盘 / current 当前节点 / done 已复盘 / overdue 逾期未复盘 */
type PeriodState = 'todo' | 'current' | 'done' | 'overdue'
interface PeriodDot {
  periodNo: number
  label: string
  start: string
  end: string
  state: PeriodState
  title: string
}

/** 状态+逾期 → 名称（未提交的逾期值是读侧实时算的） */
const periodStateName = (p: Pick<IdpPeriodRow, 'status' | 'overdue'>) => {
  if (p.status === 1) return '已复盘'
  return p.overdue === 1 ? '逾期未复盘' : '未复盘'
}

/** 执行阶段才展示区间链 */
const showPeriods = computed(
  () => props.status >= 3 && !!props.periods?.length,
)
/** 区间数 > 12 退化为细色带（按周最多 52 个点会挤爆） */
const densePeriods = computed(() => (props.periods?.length ?? 0) <= 12)

const periodLabel = (p: IdpPeriodRow) => {
  if (props.strategy === 2) return `第${p.periodNo}周`
  if (props.strategy === 1) return `${p.periodStart?.slice(5, 7).replace(/^0/, '')}月`
  return `区间${p.periodNo}`
}

const periodDots = computed<PeriodDot[]>(() =>
  (props.periods ?? []).map((p) => {
    // 已复盘固定 done；未复盘：后端算出的当前节点标 current，过截止标 overdue，其余 todo
    let state: PeriodState = 'todo'
    if (p.status === 1) state = 'done'
    else if (p.isCurrent) state = 'current'
    else if (p.overdue === 1) state = 'overdue'
    return {
      periodNo: p.periodNo,
      label: periodLabel(p),
      start: p.periodStart,
      end: p.periodEnd,
      state,
      title: `${periodLabel(p)}（${p.periodStart} ~ ${p.periodEnd}）：${periodStateName(p)}`,
    }
  }),
)

const currentPeriod = computed(() => periodDots.value.find((p) => p.state === 'current'))
const doneCount = computed(() => periodDots.value.filter((p) => p.state === 'done').length)

/* —— 执行跟踪节点：按复盘区间（二级节点）展示内容 —— */

/** 选中查看的区间号；null = 当前进行中的区间（track 节点默认，切回 track 时重置） */
const selectedPeriodNo = ref<number | null>(null)
watch(stageKey, (k) => {
  if (k === 'track') selectedPeriodNo.value = null
})

/** 点二级区间小点：不跳复盘记录 tab，就地选中 track 节点并显示该区间内容；未开始的区间不可点 */
const openPeriodInline = (periodNo: number) => {
  const dot = periodDots.value.find((p) => p.periodNo === periodNo)
  if (!dot || dot.state === 'todo') return
  const track = nodes.value.find((n) => n.key === '执行跟踪')
  if (track && clickable(track)) {
    selectedKey.value = track.key
    ndTab.value = 'content'
  }
  selectedPeriodNo.value = periodNo
}

/** 计划结束节点「各复盘节点情况」：区间行就地展开（不再跳节点）；未复盘区间不可展开 */
const expandedPeriodNos = ref<Set<number>>(new Set())
const isPeriodExpanded = (periodNo: number) => expandedPeriodNos.value.has(periodNo)
const togglePeriodExpand = (periodNo: number) => {
  const dot = periodDots.value.find((p) => p.periodNo === periodNo)
  if (!dot || dot.state === 'todo') return
  const next = new Set(expandedPeriodNos.value)
  if (next.has(periodNo)) next.delete(periodNo)
  else next.add(periodNo)
  expandedPeriodNos.value = next
}
/** 展开面板的复盘数据：同一口径取 reviews prop */
const expandedReview = (periodNo: number) =>
  props.reviews?.find((r) => r.periodNo === periodNo) ?? null

/** 执行跟踪内容头部「复盘」按钮：跳复盘填写页，?periodId= 精确补填该区间（canSelfReview 已含本人+当前节点/逾期未复盘判定） */
const router = useRouter()
const userStore = useUserStore()

/** 编辑表格行重建：plan/drafts/登录角色/当前 tab 任一变化都重建。
 *  2026-12-30 三次修（真根因）：immediate 首跑同步求值链 rebuildFillRows → fillTabCanEdit →
 *  myRole → userStore、rebuildFillRows → draftCards → groupByCat——userStore/groupByCat
 *  声明在本组件后段，watch 若注册在它们之前（前两版的位置），首跑即踩 TDZ 抛错被 Vue 吞掉，
 *  fillEditRows 永远空 → tab 下只有提交信息没有表格。故本 watch 必须放在全组件最后段。
 *  源含 fillTabRole：切本人稿/上级稿 tab 时按对应角色重建行（上一版缺失 → 上级稿 tab 空白） */
watch(
  () => [
    props.plan?.id,
    props.plan?.drafts?.map(d => `${d.authorRole}:${d.submitTime}`).join(','),
    props.status,
    myRole.value,
    fillTabRole.value,
  ],
  () => rebuildFillRows(),
  { immediate: true },
)

/* —— 终稿 tab 三态（2026-12-31 用户定）：
   status<2 提示未到合并；status=2 仅上级可编辑（两稿并排种子+一键合并生效），他人提示；
   status>=3 所有人只读终稿 —— */

/** 终稿 tab 空态/提示文案（compact 与 PC 共用） */
const finalTabEmptyText = computed(() => {
  if ((props.status ?? 0) < 2) return '还没有到合并的时候'
  if (props.status === 2) return '待上级合并生效后展示终稿'
  return '暂无合并后的终稿'
})

/** 待合并 × 上级：终稿 tab 显示可编辑合并表 */
const finalTabLeaderEditing = computed(() => props.status === 2 && myRole.value === 2)

/** 旧版一行多行内容拆成多行单内容（同合并页 expandLines 口径） */
const splitDraftLines = (items: IdpDetailRow[]): IdpDetailRow[] => {
  const out: IdpDetailRow[] = []
  for (const it of items) {
    const lines = (it.content ?? '').split('\n').map(s => s.trim()).filter(Boolean)
    if (!lines.length) {
      out.push(it)
      continue
    }
    lines.forEach((line, i) => out.push({ ...it, content: line, measure: i === 0 ? it.measure : '', dueDate: i === 0 ? it.dueDate : undefined, owners: i === 0 ? it.owners : [] }))
  }
  return out
}

/** 合并编辑行（内存副本，不自动保存——点「合并生效」才落库）。
 *  source：0 上级新增 / 1 来自本人稿 / 2 来自上级稿（2026-12-31 用户定：编辑表带稿件列） */
interface MergeEditRow {
  key: number
  itemId: number
  itemName: string
  currentLevelName?: string
  targetLevelName?: string
  category: number
  content: string
  measure: string
  dueDate?: string
  owners: IdpOwnerRef[]
  source: 0 | 1 | 2
}
let mergeKeySeq = 1
const mergeEditRows = ref<MergeEditRow[]>([])

/** 种子 = 两份草稿并排（本人在前、上级在后，旧多行拆行），排序同具体内容 tab 草稿并排口径 */
const rebuildMergeRows = () => {
  if (!finalTabLeaderEditing.value) {
    mergeEditRows.value = []
    return
  }
  const selfItems = splitDraftLines(plan.value?.drafts?.find(d => d.authorRole === 1)?.items ?? [])
  const leaderItems = splitDraftLines(plan.value?.drafts?.find(d => d.authorRole === 2)?.items ?? [])
  const orderOf = new Map<string, number>()
  ;(plan.value?.planItems ?? []).forEach((p, i) => orderOf.set(p.itemName, i))
  const asRow = (d: IdpDetailRow, source: 0 | 1 | 2): MergeEditRow => ({
    key: mergeKeySeq++,
    itemId: d.itemId,
    itemName: d.itemName || '未命名',
    currentLevelName: plan.value?.planItems?.find(p => p.itemId === d.itemId)?.currentLevelName,
    targetLevelName: plan.value?.planItems?.find(p => p.itemId === d.itemId)?.targetLevelName,
    category: Number(d.category) || 1,
    content: (d.content ?? '').trim(),
    measure: (d.measure ?? '').trim(),
    dueDate: d.dueDate,
    owners: d.owners ?? [],
    source,
  })
  mergeEditRows.value = [
    ...selfItems.map(d => asRow(d, 1)),
    ...leaderItems.map(d => asRow(d, 2)),
  ].sort((a, b) =>
    (orderOf.get(a.itemName) ?? 1e9) - (orderOf.get(b.itemName) ?? 1e9)
    || (a.itemId - b.itemId)
    || (a.category - b.category)
    || (a.source - b.source))
}

watch(
  () => [props.plan?.id, props.plan?.drafts?.map(d => `${d.authorRole}:${d.submitTime}`).join(','), props.status, myRole.value],
  () => rebuildMergeRows(),
  { immediate: true },
)

/** 同能力项连续段（能力项/当前等级/目标等级三列合并） */
const mergeEditItemSpans = computed(() => {
  const spans = new Map<number, [number, number]>()
  const list = mergeEditRows.value
  let i = 0
  while (i < list.length) {
    const itemId = list[i].itemId
    let j = i + 1
    while (j < list.length && list[j].itemId === itemId) j++
    spans.set(itemId, [i, j - i])
    i = j
  }
  return spans
})

/** 同能力项同类别连续段（721类型列合并） */
const mergeEditCatSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = mergeEditRows.value
  let i = 0
  while (i < list.length) {
    const key = `${list[i].itemId}|${list[i].category}`
    let j = i + 1
    while (j < list.length && `${list[j].itemId}|${list[j].category}` === key) j++
    spans.set(key, [i, j - i])
    i = j
  }
  return spans
})

/** 同能力项同类别同来源连续段（稿件列合并，2026-12-31 用户定）：`${itemId}|${category}|${source}` */
const mergeEditSrcSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = mergeEditRows.value
  let i = 0
  while (i < list.length) {
    const key = `${list[i].itemId}|${list[i].category}|${list[i].source}`
    let j = i + 1
    while (j < list.length && `${list[j].itemId}|${list[j].category}|${list[j].source}` === key) j++
    spans.set(key, [i, j - i])
    i = j
  }
  return spans
})

/** 稿件来源显示名（0 = 上级在合并时新增的行） */
const mergeSourceName = (s: 0 | 1 | 2) => (s === 1 ? '本人稿' : s === 2 ? '上级稿' : '新增')

/** 合并编辑表合并单元格：前三列按能力项、721类型按能力项+类别、稿件列按能力项+类别+来源（列序：0-2 等级三列、3=721类型、4=稿件） */
const mergeEditSpanMethod = ({ rowIndex, columnIndex }: { rowIndex: number; columnIndex: number }) => {
  const row = mergeEditRows.value[rowIndex]
  if (!row) return [1, 1]
  if (columnIndex === 4) {
    const span = mergeEditSrcSpans.value.get(`${row.itemId}|${row.category}|${row.source}`)
    if (!span) return [1, 1]
    const [start, count] = span
    return rowIndex === start ? [count, 1] : [0, 0]
  }
  if (columnIndex === 3) {
    const span = mergeEditCatSpans.value.get(`${row.itemId}|${row.category}`)
    if (!span) return [1, 1]
    const [start, count] = span
    return rowIndex === start ? [count, 1] : [0, 0]
  }
  if (columnIndex !== 0 && columnIndex !== 1 && columnIndex !== 2) return [1, 1]
  const span = mergeEditItemSpans.value.get(row.itemId)
  if (!span) return [1, 1]
  const [start, count] = span
  return rowIndex === start ? [count, 1] : [0, 0]
}

const mergeEditCellClass = ({ columnIndex }: { columnIndex: number }) =>
  columnIndex < 4 ? 'col-plain' : ''

/** 完成时间只能选计划周期内（同合并页口径） */
const mergeDueDisabled = (d: Date) => {
  const s = plan.value?.periodStart
  const e = plan.value?.periodEnd
  if (!s || !e) return false
  const day = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
  return day < s || day > e
}

/** 同能力项同类别行数（删到 1 行不给删，同填写页规则） */
const mergeSiblingCount = (row: MergeEditRow) =>
  mergeEditRows.value.filter(r => r.itemId === row.itemId && r.category === row.category).length

/** 加行：该行下方插同能力项同类别空行 */
const mergeAddRowAfter = (row: MergeEditRow) => {
  const idx = mergeEditRows.value.findIndex(r => r.key === row.key)
  if (idx < 0) return
  mergeEditRows.value.splice(idx + 1, 0, {
    key: mergeKeySeq++,
    itemId: row.itemId,
    itemName: row.itemName,
    currentLevelName: row.currentLevelName,
    targetLevelName: row.targetLevelName,
    category: row.category,
    content: '',
    measure: '',
    dueDate: undefined,
    owners: [],
    source: 0,
  })
}

const mergeRemoveRow = (row: MergeEditRow) => {
  if (mergeSiblingCount(row) <= 1) return
  mergeEditRows.value = mergeEditRows.value.filter(r => r.key !== row.key)
}

/** 一键合并生效：内存行 → merge 接口（全量终稿 + 删掉的行进不采用留痕） */
const mergeActing = ref(false)
const mergeFailed = ref(new Set<number>())
const mergeSaveHint = ref('')

const doMergeFromTab = async () => {
  const planId = props.plan?.id
  if (!planId || !props.plan) return
  const rows = mergeEditRows.value
  if (!rows.length) {
    ElMessage.warning('终稿至少 1 行')
    return
  }
  const missing = rows.some(r => !r.content.trim() || !r.measure.trim() || !r.dueDate || !r.owners.length)
  if (missing) {
    ElMessage.warning('有行内容/衡量/时间/责任人未填全，补全后再合并')
    return
  }
  mergeActing.value = true
  try {
    // 种子行里被删掉的草稿行 → droppedItems 留痕（ itemName+类别即够，同合并页口径）
    const seedKeys = new Set<string>()
    const orderOf = new Map<string, number>()
    ;(plan.value?.planItems ?? []).forEach((p, i) => orderOf.set(p.itemName, i))
    const kept = new Set(rows.map(r => `${r.itemId}|${r.category}|${r.content}`))
    const dropped: IdpDraftItemRequest[] = []
    for (const d of [
      ...(plan.value?.drafts?.find(x => x.authorRole === 1)?.items ?? []),
      ...(plan.value?.drafts?.find(x => x.authorRole === 2)?.items ?? []),
    ]) {
      const line = `${d.itemId}|${Number(d.category) || 1}|${(d.content ?? '').trim()}`
      if (!kept.has(line) && !seedKeys.has(line)) {
        seedKeys.add(line)
        dropped.push({
          itemId: d.itemId,
          itemName: d.itemName || '未命名',
          category: (Number(d.category) || 1) as IdpCategory,
          content: '',
          measure: '',
          dueDate: '1970-01-01',
          ownerIds: [],
        })
      }
    }
    await mergeIdpPlan(planId, {
      items: rows.map(r => ({
        itemId: r.itemId,
        itemName: r.itemName,
        targetLevelName: r.targetLevelName,
        category: r.category as IdpCategory,
        content: r.content.trim(),
        measure: r.measure.trim(),
        dueDate: r.dueDate!,
        ownerIds: r.owners.map(o => o.resourceId),
      })),
      droppedItems: dropped.length ? dropped : undefined,
    })
    ElMessage.success('合并完成，计划已生效')
    emit('draft-saved')
  } finally {
    mergeActing.value = false
  }
}

const goReview = (r: IdpPeriodReviews) => {
  const planId = props.plan?.id
  if (!planId) return
  const qs = [
    `periodId=${r.periodId}`,
    props.maskSelf ? 'maskSelf=1' : '',
    props.bare ? 'bare=1' : '',
  ].filter(Boolean).join('&')
  router.push(`/idp/reviews/${planId}?${qs}`)
}

/** 当前展示的区间复盘（来自 reviews prop，plan.periods 是区间时间轨的数据源） */
const selectedReview = computed<IdpPeriodReviews | null>(() => {
  const no = selectedPeriodNo.value ?? currentPeriod.value?.periodNo
  if (no == null) return null
  return props.reviews?.find((r) => r.periodNo === no) ?? null
})

/** 具体内容当前展示的区间号（仅执行跟踪节点下有效）：点选的区间，未点选 = 当前区间；二级时间轨据此加红箭头高亮 */
const shownPeriodNo = computed<number | null>(() => {
  if (stageKey.value !== 'track') return null
  return selectedPeriodNo.value ?? currentPeriod.value?.periodNo ?? null
})

/** 区间状态+逾期 → 名称/色（两态模型：0 未复盘 / 1 已复盘；逾期另看 overdue） */
const periodName = (p: Pick<IdpPeriodRow, 'status' | 'overdue'>) => periodStateName(p)
const periodCls = (p: Pick<IdpPeriodRow, 'status' | 'overdue'>) => {
  if (p.status === 1) return 'st-green'
  return p.overdue === 1 ? 'st-orange' : 'st-off'
}

/** 任务状态名/色（与详情页发展计划行卡同一套）：0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成 */
const taskName = (s?: number) => ({ 0: '进行中', 1: '已完成', 2: '已逾期', 3: '逾期完成' })[s ?? 0] ?? '—'
const taskCls = (s?: number) => ({ 0: 'st-blue', 1: 'st-green', 2: 'st-orange', 3: 'st-ink' })[s ?? 0] ?? ''

/** 本区间任务快照行（后端未升级/无数据时为空数组） */
const trackTasks = (r: IdpPeriodReviews) => r.trackTasks ?? []

/** 提交时间 → 日期（YYYY-MM-DD），责任人评价的「评价日期」用 */
const fmtDate = (s?: string) => (s ? s.replace('T', ' ').slice(0, 10) : '')

/** 该任务的责任人评价内容（responsibleComments 按 reviewId 对号到评价人展示名 + 评价日期） */
const respFills = (r: IdpPeriodReviews, t: IdpTrackTaskRow) => {
  const map = t.responsibleComments ?? {}
  return (r.responsibleReviews ?? [])
    .filter((h) => map[h.reviewId])
    .map((h) => ({
      reviewId: h.reviewId,
      name: h.displayName ?? h.reviewerName,
      comment: map[h.reviewId],
      date: fmtDate(h.submitTime),
    }))
}

/* —— 执行跟踪 · PC 复盘列表版式（2026-12-21 用户定，对齐复盘页） —— */

/** 表格行统一形状（可复盘=来自复盘填写接口；只读=来自 trackTasks） */
interface TrackTableRow {
  taskId: number
  itemName: string
  category: number
  content: string
  /** 已复盘/可复盘时的说明（只读展示用；可编辑走 trackRows） */
  comment?: string
  /** 已复盘时的本人两态结果：0 进行中 / 1 完成（未复盘为 null） */
  selfResult?: number | null
  /** 任务当前状态（未复盘只读时展示用） */
  status?: number
  /** 该任务的责任人评价（只读展示；无评价为空数组） */
  respComments?: { reviewId: number; name: string; comment: string; date: string }[]
}

/** 可复盘区间的复盘填写数据（复用复盘页同一接口，任务集一致） */
const trackFill = ref<IdpReviewFillView | null>(null)
const trackFillLoading = ref(false)
const trackRows = reactive<Record<number, { result: 0 | 1; comment?: string }>>({})
const trackSummary = ref('')
const trackMissing = ref<Set<number>>(new Set())
const trackSubmitting = ref(false)

/** 可编辑（未复盘 + 本人可复盘 + 已拿到填写数据 + 未提交）：与复盘页一致的填写态 */
const trackRowEditable = computed(() => {
  const r = selectedReview.value
  if (props.compact || !r || props.readonly) return false
  return !!r.canSelfReview && !r.selfReview && !!trackFill.value && !trackFill.value.submitted
})

/** 表格行：可编辑时用复盘填写接口的任务（与复盘页同口径），否则用 trackTasks 只读展示 */
const trackTableRows = computed<TrackTableRow[]>(() => {
  const r = selectedReview.value
  if (!r) return []
  const base: TrackTableRow[] = trackRowEditable.value
    ? (trackFill.value?.tasks ?? []).map(t => ({
        taskId: t.taskId,
        itemName: t.itemName,
        category: Number(t.category),
        content: t.content,
      }))
    : trackTasks(r).map(t => ({
        taskId: t.taskId,
        itemName: t.itemName,
        category: Number(t.category),
        content: t.content,
        comment: t.selfComment,
        selfResult: t.selfResult ?? null,
        status: t.status,
        respComments: respFills(r, t),
      }))
  // 排序同复盘页：能力项按首次出现顺序，同能力项下按类别 在岗历练 → 他人辅导 → 课堂学习
  const itemOrder = new Map<string, number>()
  for (const t of base) if (!itemOrder.has(t.itemName)) itemOrder.set(t.itemName, itemOrder.size)
  return [...base].sort((a, b) => {
    const oa = itemOrder.get(a.itemName) ?? 0
    const ob = itemOrder.get(b.itemName) ?? 0
    if (oa !== ob) return oa - ob
    return Number(a.category) - Number(b.category)
  })
})

/** 该区间是否有责任人评价内容（有才显示「责任人评价」列） */
const trackHasResponsible = computed(() =>
  trackTableRows.value.some(r => (r.respComments?.length ?? 0) > 0),
)

/** 同能力项连续段（能力项列合并）：itemName → [起始下标, 跨度] */
const trackItemSpans = computed(() => {
  const spans = new Map<string, [number, number]>()
  const list = trackTableRows.value
  let i = 0
  while (i < list.length) {
    const name = list[i].itemName
    let j = i + 1
    while (j < list.length && list[j].itemName === name) j++
    spans.set(name, [i, j - i])
    i = j
  }
  return spans
})

const trackSpanMethod = ({ rowIndex, columnIndex }: { rowIndex: number; columnIndex: number }) => {
  if (columnIndex !== 0) return [1, 1]
  const row = trackTableRows.value[rowIndex]
  if (!row) return [1, 1]
  const span = trackItemSpans.value.get(row.itemName)
  if (!span) return [1, 1]
  const [start, count] = span
  if (rowIndex === start) return [count, 1]
  return [0, 0]
}

/** 能力项列（col-item，含跨行合并单元格）任何模式都不参与隔行底色；前两列非 hideTrack 时也固定白底（与复盘页同口径） */
const trackCellClass = ({ columnIndex }: { columnIndex: number }) => {
  if (columnIndex === 0) return 'col-item col-plain'
  return columnIndex === 1 ? 'col-plain' : ''
}

const trackIsMissing = (taskId: number) =>
  trackMissing.value.has(taskId) && !(trackRows[taskId]?.comment ?? '').trim()

const clearTrackMissing = (taskId: number) => {
  if (!trackMissing.value.has(taskId)) return
  const next = new Set(trackMissing.value)
  next.delete(taskId)
  trackMissing.value = next
}

/** 只读展示的状态文案：已复盘按本人两态结果；未复盘展示任务当前状态 */
const trackReadonlyStatus = (row: TrackTableRow) => {
  if (row.selfResult != null) return row.selfResult === 1 ? '完成' : '进行中'
  return taskName(row.status)
}

/** 选中区间 / 是否可复盘变化时，加载该区间复盘填写数据（仅 track 节点、PC、可复盘） */
const loadTrackFill = async () => {
  const r = selectedReview.value
  const planId = props.plan?.id
  trackFill.value = null
  trackMissing.value = new Set()
  if (props.compact || props.readonly || !planId || !r || !r.canSelfReview || r.selfReview) return
  trackFillLoading.value = true
  try {
    const v = await getIdpReviewFill(planId, r.periodId)
    trackFill.value = v
    for (const t of v.tasks) {
      trackRows[t.taskId] = { result: 0, comment: undefined }
    }
    trackSummary.value = ''
  } catch {
    trackFill.value = null
  } finally {
    trackFillLoading.value = false
  }
}

watch(
  () => [stageKey.value, selectedReview.value?.periodId, selectedReview.value?.canSelfReview, !!selectedReview.value?.selfReview],
  () => { void loadTrackFill() },
  { immediate: true },
)

/** 末区间提交前逾期提示（与复盘页同口径，允许无视继续提交） */
const confirmTrackOverdueDebt = async (): Promise<boolean> => {
  const r = selectedReview.value
  const planId = props.plan?.id
  if (!r || !planId) return false
  try {
    const reviews = await getIdpReviews(planId, props.maskSelf)
    const isLast = reviews.periods.every(p => p.periodNo <= r.periodNo)
    if (!isLast) return true
    const debt = reviews.periods.filter(
      p => p.status === 0 && p.periodId !== r.periodId && p.overdue === 1,
    )
    if (!debt.length) return true
    const names = debt.map(p => `区间${p.periodNo}`).join('、')
    await ElMessageBox.confirm(
      `${names} 已过复盘截止日但还没提交复盘，先补上再提交本区间更好；也可以无视直接提交本区间（逾期状态各自落账）。`,
      '还有逾期的复盘未提交',
      { confirmButtonText: '直接提交本区间', cancelButtonText: '先不提交', type: 'warning' },
    )
    return true
  } catch {
    return false
  }
}

/** 就地提交复盘（与复盘页同校验：复盘说明必填、状态默认进行中） */
const submitTrackReview = async () => {
  const fill = trackFill.value
  const r = selectedReview.value
  const planId = props.plan?.id
  if (!fill || !r || !planId) return
  const bad = new Set<number>()
  let firstLabel = ''
  for (const t of fill.tasks) {
    const row = trackRows[t.taskId]
    if (!row || !(row.comment ?? '').trim()) {
      bad.add(t.taskId)
      if (!firstLabel) firstLabel = `${t.itemName}（${CAT_NAMES[CAT_CHAR[Number(t.category)]] ?? ''}）复盘说明未填`
    }
    if (row && row.result === undefined) row.result = 0
  }
  trackMissing.value = bad
  if (bad.size) {
    ElMessage.warning(firstLabel || '请填写每一条任务的复盘说明')
    return
  }
  trackSubmitting.value = true
  try {
    if (!(await confirmTrackOverdueDebt())) return
    await submitIdpReview(planId, {
      periodId: fill.periodId,
      content: trackSummary.value.trim() || undefined,
      items: fill.tasks.map(t => ({
        taskId: t.taskId,
        result: trackRows[t.taskId].result,
        comment: (trackRows[t.taskId].comment ?? '').trim(),
      })),
    })
    ElMessage.success('复盘已提交')
    trackFill.value = null
    emit('reviewed')
  } finally {
    trackSubmitting.value = false
  }
}

/* —— 计划结束节点（2026-12-17 归档全貌） —— */

/** 计划结束节点区间行：展示态（PeriodDot.state）→ 名称/色 */
const endPeriodStateName = (st: PeriodState) =>
  st === 'done' ? '已复盘' : st === 'overdue' ? '逾期未复盘' : st === 'current' ? '未复盘（当前）' : '未复盘'
const endPeriodCls = (st: PeriodState) =>
  st === 'done' ? 'st-green' : st === 'overdue' ? 'st-orange' : 'st-off'

/** 区间行的一句话复盘情况：本人总结截一段；没提交过 = 空（占位「本人未提交总结」） */
const periodSummary = (p: PeriodDot) => {
  const r = props.reviews?.find((x) => x.periodNo === p.periodNo)
  const text = r?.selfReview?.content?.trim() ?? ''
  return text.length > 40 ? text.slice(0, 40) + '…' : text
}
</script>

<style scoped>
.idp-progress {
  padding: 4px 0 0;
}
/* —— 图形进度条 —— */
.idp-progress-track {
  list-style: none;
  display: flex;
  margin: 0 0 4px;
  padding: 8px 0 18px;
}
.idp-pg-node {
  flex: 1;
  min-width: 0;
  position: relative;
  text-align: center;
}
/* 已到达节点可点击，未到达置灰 */
.idp-pg-node.is-clickable {
  cursor: pointer;
}
.idp-pg-node.is-clickable:hover .idp-pg-label {
  color: var(--color-primary, #2563eb);
}
.idp-pg-node.is-active .idp-pg-dot {
  box-shadow: 0 0 0 4px var(--color-primary-light, #eff4ff);
}
.idp-pg-node.is-active .idp-pg-label {
  color: var(--color-primary, #2563eb);
  font-weight: 600;
}
.idp-pg-head {
  position: relative;
  height: 22px;
}
.idp-pg-dot {
  position: relative;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #fff;
  border: 2px solid var(--color-border, #e5e6eb);
  color: #fff;
  box-sizing: border-box;
}
.is-done .idp-pg-dot {
  background: var(--color-success, #00b42a);
  border-color: var(--color-success, #00b42a);
}
.is-current .idp-pg-dot {
  border-color: var(--color-primary, #2563eb);
  box-shadow: 0 0 0 4px var(--color-primary-light, #eff4ff);
}
.is-current .idp-pg-dot::after {
  content: '';
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--color-primary, #2563eb);
}
.is-cancelled .idp-pg-dot {
  border-color: var(--color-danger-light, #f7ced6);
  background: var(--color-danger-light, #f7ced6);
}
/* 连接线：节点间贯穿 */
.idp-pg-line {
  position: absolute;
  left: calc(50% + 14px);
  right: calc(-50% + 14px);
  top: 50%;
  height: 2px;
  transform: translateY(-50%);
  background: var(--color-border, #e5e6eb);
}
.idp-pg-line.is-done {
  background: var(--color-success, #00b42a);
}
.idp-pg-label {
  margin-top: 8px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.is-done .idp-pg-label,
.is-current .idp-pg-label {
  color: var(--color-text, #1d2129);
  font-weight: 500;
}
.is-current .idp-pg-label {
  color: var(--color-primary, #2563eb);
}
.is-cancelled .idp-pg-label {
  color: var(--color-text-muted, #86909c);
}
.idp-pg-time {
  margin-top: 3px;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  font-variant-numeric: tabular-nums;
  min-height: 16px;
}
.is-current .idp-pg-time {
  color: var(--color-primary, #2563eb);
}
.idp-pg-cancel {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--color-danger, #f53f3f);
}
/* —— 复盘区间时间轨：从执行跟踪节点垂下，一条横轨串起全部区间点 —— */
/* 连接线：主图执行跟踪节点（5 节点居中于 70%）→ 时间轨（竖直短线） */
.idp-pg-drop {
  width: 2px;
  height: 20px;
  margin-left: 70%;
  position: relative;
}
/* 末端向下小箭头，颜色跟随竖线 */
/* 竖线与虚线框统一红色 */
.idp-pg-drop::after {
  content: '';
  position: absolute;
  left: 50%;
  bottom: -5px;
  transform: translateX(-50%);
  border-left: 5px solid transparent;
  border-right: 5px solid transparent;
  border-top: 6px solid currentColor;
  color: var(--color-danger, #f53f3f);
}
.idp-pg-drop.is-current {
  background: var(--color-danger, #f53f3f);
}
.idp-pg-drop.is-done {
  background: var(--color-danger, #f53f3f);
}
.idp-pg-drop.is-done::after {
  color: var(--color-danger, #f53f3f);
}
/* 复盘区间虚线框：接住箭头，框住整条时间轨 */
.idp-pg-rail-box {
  margin-top: 14px;
  padding: 12px 14px 10px;
  border: 1px dashed var(--color-danger, #f53f3f);
  border-radius: 8px;
  background: rgba(245, 63, 63, 0.02);
}
.idp-pg-rail-box.is-done {
  border-color: var(--color-danger, #f53f3f);
  background: rgba(245, 63, 63, 0.02);
}
/* 时间轨：横线贯穿整行，圆点均匀落在线上 */
.idp-pg-rail {
  position: relative;
  padding: 0 0 6px;
  margin: 0;
}
.idp-pg-rail-line {
  position: absolute;
  left: 0;
  right: 0;
  top: 8px;
  height: 2px;
  background: var(--color-border-light, #f0f1f3);
}
.idp-pg-rail-dots {
  list-style: none;
  display: flex;
  margin: 0;
  padding: 0;
  position: relative;
}
.idp-pg-rail-item {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  cursor: pointer;
  position: relative;
  padding: 0 2px 16px;
}
.idp-pg-rail-dot {
  position: relative;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 17px;
  height: 17px;
  border-radius: 50%;
  color: #fff;
  background: #fff;
  border: 2px solid var(--color-border, #e5e6eb);
  box-sizing: border-box;
  transition: transform 0.15s;
}
.idp-pg-rail-item:hover .idp-pg-rail-dot {
  transform: scale(1.15);
}
/* 未复盘且非当前节点的区间可看不可选（todo：将来才能复盘） */
.idp-pg-rail-item.is-todo {
  cursor: not-allowed;
}
.idp-pg-rail-item.is-todo .idp-pg-rail-dot,
.idp-pg-rail-item.is-todo .idp-pg-rail-label {
  opacity: 0.45;
}
.idp-pg-rail-item.is-todo:hover .idp-pg-rail-dot {
  transform: none;
}
.idp-pg-rail-item.is-done .idp-pg-rail-dot {
  background: var(--color-success, #00b42a);
  border-color: var(--color-success, #00b42a);
}
.idp-pg-rail-item.is-current .idp-pg-rail-dot {
  width: 19px;
  height: 19px;
  background: var(--color-primary, #2563eb);
  border-color: var(--color-primary, #2563eb);
  box-shadow: 0 0 0 4px var(--color-primary-light, #eff4ff);
}
.idp-pg-rail-item.is-overdue .idp-pg-rail-dot {
  background: var(--color-danger, #f53f3f);
  border-color: var(--color-danger, #f53f3f);
}
.idp-pg-rail-label {
  margin-top: 5px;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  white-space: nowrap;
}
.idp-pg-rail-item.is-current .idp-pg-rail-label {
  color: var(--color-primary, #2563eb);
  font-weight: 500;
}
.idp-pg-rail-item.is-overdue .idp-pg-rail-label {
  color: var(--color-danger, #f53f3f);
}
/* 具体内容当前展示的区间（2026-12-21 用户定）：圆点和文字整体下移一点，下方挂红色箭头，
   和状态色（蓝=当前/绿=已复盘/红=逾期）叠加也能一眼分辨看的是哪一期 */
.idp-pg-rail-item.is-selected {
  padding-top: 4px;
}
.idp-pg-rail-item.is-selected .idp-pg-rail-label {
  color: var(--color-text, #1d2129);
  font-weight: 600;
}
.idp-pg-rail-item.is-selected.is-current .idp-pg-rail-label {
  color: var(--color-primary, #2563eb);
  font-weight: 600;
}
.idp-pg-rail-arrow {
  position: absolute;
  left: 50%;
  bottom: 2px;
  transform: translateX(-50%);
  width: 0;
  height: 0;
  border-left: 5px solid transparent;
  border-right: 5px solid transparent;
  border-top: 7px solid var(--color-danger, #f53f3f);
}
.idp-pg-rail-flag {
  margin-top: 2px;
  font-size: 10px;
  line-height: 1;
  padding: 2px 4px;
  border-radius: 3px;
  color: var(--color-danger, #f53f3f);
  background: var(--color-danger-light, #ffece8);
  white-space: nowrap;
}
.idp-pg-rail-note {
  margin: 2px 0 8px;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  font-variant-numeric: tabular-nums;
}
/* 区间数 > 12：细色带 */
.idp-pg-period-band {
  display: flex;
  gap: 2px;
  height: 8px;
}
.idp-pg-band-seg {
  flex: 1;
  border-radius: 2px;
  background: var(--color-border, #e5e6eb);
}
.idp-pg-band-seg.is-done {
  background: var(--color-success, #00b42a);
}
.idp-pg-band-seg.is-current {
  background: var(--color-primary, #2563eb);
}
.idp-pg-band-seg.is-overdue {
  background: var(--color-danger, #f53f3f);
}
/* —— 节点详情区（替代原时间线） —— */
.idp-node-detail {
  margin-top: 10px;
  border-top: 1px solid var(--color-border-light, #f0f1f3);
  padding-top: 12px;
}
/* 详情区两个 tab：连体分段式，渐变底 + 浅色竖线分隔，无圆角 */
.idp-nd-tabs {
  display: inline-flex;
  margin-bottom: 12px;
  background: linear-gradient(135deg, #dbe7ff 0%, #eef2fb 50%, #f7f9fd 100%);
  border: 1px solid var(--color-border, #e5e6eb);
  overflow: hidden;
}
.idp-nd-tab {
  appearance: none;
  border: none;
  border-radius: 0;
  padding: 7px 22px;
  font-size: 13px;
  line-height: 1.4;
  cursor: pointer;
  background: transparent;
  color: var(--color-text-secondary, #4e5969);
  transition: background 0.18s ease, color 0.18s ease, box-shadow 0.18s ease;
}
/* 中间浅色竖线：左 tab 的右缘 */
.idp-nd-tab.is-content {
  border-right: 1px solid #d9e2f2;
}
.idp-nd-tab.is-final {
  border-right: 1px solid #d9e2f2;
}
.idp-nd-tab.is-log:hover {
  background: rgba(37, 99, 235, 0.08);
  color: var(--color-primary, #2563eb);
}
.idp-nd-tab.is-content:hover {
  background: rgba(37, 99, 235, 0.08);
  color: var(--color-primary, #2563eb);
}
.idp-nd-tab.is-log.is-active,
.idp-nd-tab.is-content.is-active,
.idp-nd-tab.is-final.is-active {
  background: linear-gradient(135deg, #6d9dff 0%, #2563eb 55%, #1d4fd0 100%);
  color: #fff;
}
.idp-nd-tab.is-log.is-active:hover {
  background: linear-gradient(135deg, #1e56d6 0%, #2f6be8 100%);
}
.idp-nd-tab.is-content.is-active:hover {
  background: linear-gradient(135deg, #1e56d6 0%, #2f6be8 100%);
}
.idp-nd-tab:focus-visible {
  outline: 2px solid var(--color-primary, #2563eb);
  outline-offset: -2px;
}
.idp-nd-item {
  padding: 0 0 14px;
}
.idp-nd-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}
.idp-nd-action {
  font-size: 14px;
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-nd-actor {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-nd-time {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  font-variant-numeric: tabular-nums;
}
.idp-nd-detail {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  white-space: pre-wrap;
  word-break: break-word;
}
.idp-nd-empty {
  font-size: 13px;
  color: var(--color-text-muted, #86909c);
  padding: 4px 0;
  margin: 0;
}
/* —— 节点内容卡片（样式对齐填报页的卡片结构） —— */
/* 紧凑卡片模式（compact）：一条记录一块，纵向堆叠，供移动端不出横向滚动 */
.idp-nd-rowcard {
  background: var(--color-bg, #f5f7fa);
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 6px;
  padding: 8px 10px;
  margin-bottom: 6px;
}
.idp-nd-rowcard:last-child {
  margin-bottom: 0;
}
.idp-nd-rowcard-content {
  margin: 0 0 4px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--color-text, #1d2129);
  word-break: break-word;
}
.idp-nd-rowcard-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 2px 12px;
  font-size: 11px;
  color: var(--color-text-secondary, #4e5969);
  margin-bottom: 3px;
}
.idp-nd-rowcard-owners {
  margin: 0;
  font-size: 11px;
  color: var(--color-text-muted, #86909c);
}
.idp-nd-rowcard-status {
  margin-left: 8px;
}
/* 未采用行：保留卡片占位但置灰，仅显示「不采用」 */
.idp-nd-rowcard.is-dropped {
  background: var(--color-bg, #f5f7fa);
  border-style: dashed;
  border-color: var(--color-border-light, #f0f1f3);
  opacity: 0.65;
}
.idp-nd-rowcard-dropped {
  margin: 0;
  font-size: 11px;
  color: var(--color-text-muted, #86909c);
  letter-spacing: 1px;
}
/* 紧凑模式合并生效：能力项卡 + 三段对照（本人 / 上级 / 合并后），合并后段沿用 PC 合并列的淡褐底色 */
.idp-nd-merge-item {
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
}
.idp-nd-merge-item:last-child { margin-bottom: 0; }
.idp-nd-merge-side {
  margin-bottom: 8px;
}
.idp-nd-merge-side:last-child { margin-bottom: 0; }
.idp-nd-merge-side-label {
  margin: 0 0 4px;
  font-size: 11px;
  font-weight: 600;
  color: var(--color-text-secondary, #4e5969);
}
.idp-nd-merge-side-final {
  background:
    radial-gradient(circle at 1px 1px, rgba(146, 118, 74, 0.10) 1px, transparent 1.3px) 0 0 / 9px 9px,
    linear-gradient(180deg, #f7f1e4 0%, #f2e9d9 55%, #f8f3ea 100%);
  border-radius: 6px;
  padding: 8px 10px;
}
.idp-nd-merge-side-final .idp-nd-merge-side-label { color: #a0793f; }
.idp-nd-merge-side-final .idp-nd-rowcard {
  background: rgba(255, 255, 255, 0.75);
  border-color: #e2d5bd;
}
/* 双方填写（移动端）：本人=浅蓝 / 上级=浅绿，一眼分清两段归属 */
.idp-nd-merge-side.is-my {
  background: #f0f6ff;
  border: 1px solid #d9e2f2;
  border-radius: 6px;
  padding: 8px 10px;
}
.idp-nd-merge-side.is-my .idp-nd-merge-side-label { color: var(--color-primary, #2563eb); }
.idp-nd-merge-side.is-my .idp-nd-rowcard {
  background: rgba(255, 255, 255, 0.8);
  border-color: #d9e2f2;
}
.idp-nd-merge-side.is-leader {
  background: #f0faf3;
  border: 1px solid #d6ecd9;
  border-radius: 6px;
  padding: 8px 10px;
}
.idp-nd-merge-side.is-leader .idp-nd-merge-side-label { color: #2e9e5b; }
.idp-nd-merge-side.is-leader .idp-nd-rowcard {
  background: rgba(255, 255, 255, 0.8);
  border-color: #d6ecd9;
}

/* 双方填写：固定两列（本人/上级），没提交的显示占位卡，布局不随人数变化 */
.idp-nd-fill-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 12px;
  align-items: start;
}
/* 全集对齐版：大类标题/能力项标题横跨两列，内容格两两同行排布 → 左右逐项对齐 */
.idp-nd-fill-grid .idp-nd-cat-title-span,
.idp-nd-fill-grid .idp-nd-group-title-span {
  grid-column: 1 / -1;
}
.idp-nd-fill-grid .idp-nd-cat-title-span {
  margin: 4px 0 0;
}
.idp-nd-fill-grid .idp-nd-group-title-span {
  margin: 6px 0 0;
}
.idp-nd-fill-grid .idp-nd-merge-side.is-my .idp-nd-rowcard,
.idp-nd-fill-grid .idp-nd-merge-side.is-leader .idp-nd-rowcard {
  margin-bottom: 6px;
}
/* 列头/内容格复用合并列样式，去掉两侧内容格的独立底色干扰 */
.idp-nd-fill-grid .idp-nd-merge-col {
  padding: 10px 12px;
}
/* 合并生效：左两列=两个填报人的草稿，第三列=合并后计划（淡蓝底色突出最终结果） */
.idp-nd-merge-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
  align-items: start;
  margin-bottom: 12px;
}
/* 全集对齐版（同 fill-grid）：大类/能力项标题横跨三列，内容格三三同行排布 */
.idp-nd-merge-grid .idp-nd-cat-title-span,
.idp-nd-merge-grid .idp-nd-group-title-span {
  grid-column: 1 / -1;
}
.idp-nd-merge-grid .idp-nd-cat-title-span {
  margin: 4px 0 0;
}
.idp-nd-merge-grid .idp-nd-group-title-span {
  margin: 6px 0 0;
}
.idp-nd-merge-col {
  background: #fff;
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 8px;
  padding: 12px 14px;
}
/* 合并生效节点：没提交草稿的列给虚线边框占位（选择器带前缀压过上面的 border 简写） */
.idp-nd-merge-col:not(.idp-nd-merge-col-final):has(.idp-nd-empty) {
  border-style: dashed;
}
/* 第三列（合并结果）浅褐渐变底色 + 磨砂点纹理，与草稿列区分 */
.idp-nd-merge-col-final {
  background:
    radial-gradient(circle at 1px 1px, rgba(146, 118, 74, 0.10) 1px, transparent 1.3px) 0 0 / 9px 9px,
    linear-gradient(180deg, #f7f1e4 0%, #f2e9d9 55%, #f8f3ea 100%);
  border-color: #e2d5bd;
}
.idp-nd-merge-col-final .idp-nd-merge-col-title {
  border-left-color: #a0793f;
}
.idp-nd-merge-col-title {
  margin: 0 0 10px;
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
  padding-left: 8px;
  border-left: 3px solid var(--color-primary, #2563eb);
  line-height: 1.3;
}
.idp-nd-merge-col .idp-nd-cat-title {
  font-size: 12px;
  margin: 6px 0 6px;
}
.idp-nd-merge-col .idp-nd-group-title {
  font-size: 12px;
}
.idp-nd-card {
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 8px;
  padding: 14px 16px 12px;
  margin-bottom: 12px;
}
.idp-nd-card-title {
  margin: 0 0 10px;
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
  padding-left: 8px;
  border-left: 3px solid var(--color-primary, #2563eb);
  line-height: 1.3;
  display: flex;
  align-items: center;
}
.idp-nd-draft-time {
  margin-left: 8px;
  font-size: 12px;
  font-weight: 400;
  color: var(--color-text-muted, #86909c);
}
/* —— 执行跟踪：区间复盘内容 —— */
.idp-nd-track-state {
  margin-left: 8px;
  font-size: 12px;
  font-weight: 400;
}
/* 执行跟踪内容头部的复盘入口：推到行尾 */
.idp-nd-track-review-btn {
  margin-left: auto;
  font-size: 13px;
}
/* 责任人评价列（只读）：名 + 评语 */
.idp-nd-track-resp {
  font-size: 13px;
  line-height: 1.5;
}
.idp-nd-track-resp + .idp-nd-track-resp {
  margin-top: 4px;
}
.idp-nd-track-resp-name {
  color: var(--color-text-muted, #86909c);
  margin-right: 4px;
}
.idp-nd-track-resp-text {
  color: var(--color-text, #1d2129);
  white-space: pre-wrap;
  word-break: break-word;
}
/* 责任人评价（下属页强制常显版，2026-12-23 定稿）：不分列，一段普通文本流
   「评价人：评价内容  评价日期」按顺序拼排，靠字号/颜色区分三段；长内容自然换行，
   多人评价之间用虚线分隔 */
.idp-nd-track-resp-list.is-line {
  display: block;
}
.idp-nd-track-resp.is-line {
  display: block;
  line-height: 1.6;
}
.idp-nd-track-resp.is-line .idp-nd-track-resp-name,
.idp-nd-track-fill.is-eval-line .idp-nd-track-resp-name {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-nd-track-resp.is-line .idp-nd-track-resp-text,
.idp-nd-track-fill.is-eval-line .idp-nd-track-resp-text {
  font-size: 13px;
  white-space: pre-wrap;
  word-break: break-word;
}
.idp-nd-track-resp-date {
  margin-left: 8px;
  font-size: 12px;
  color: #a9b0ba;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.idp-nd-track-resp-list.is-line .idp-nd-track-resp + .idp-nd-track-resp {
  margin-top: 4px;
  padding-top: 4px;
  border-top: 1px dashed var(--color-border, #e5e6eb);
}
.idp-nd-track-resp-none {
  color: var(--color-text-muted, #86909c);
  font-size: 13px;
}
.idp-nd-track-resp-inline {
  flex: 1;
  min-width: 0;
  line-height: 1.6;
  font-size: 13px;
}
/* 区间状态色（与详情页复盘块一致） */
.st-off {
  color: var(--color-text-muted, #86909c);
}
.st-blue {
  color: #1d4ed8;
}
.st-green {
  color: #008c1e;
}
.st-orange {
  color: #d25f00;
}
.st-ink {
  color: var(--color-text, #1d2129);
}
/* —— 执行跟踪：任务块状卡片（与填报页发展计划行卡同字段） —— */
.idp-nd-track-cards {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 10px;
}
.idp-nd-track-card {
  background: var(--color-fill-1, #f7f8fa);
  border-radius: 8px;
  padding: 10px 14px 12px;
}
.idp-nd-track-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.idp-nd-track-item {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
}
.idp-nd-track-status {
  flex-shrink: 0;
  font-size: 12px;
  font-weight: 500;
}
.idp-nd-track-card .idp-nd-track-content {
  margin: 4px 0 6px;
}
.idp-nd-track-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 18px;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-nd-track-fill {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--color-border-light, #e5e6eb);
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  line-height: 1.6;
}
.idp-nd-track-fill b {
  font-weight: 600;
  flex-shrink: 0;
}
.idp-nd-track-fill b.is-green {
  color: #2f8a52;
}
.idp-nd-track-fill b.is-blue {
  color: var(--color-primary, #2563eb);
}
.idp-nd-track-fill-tag {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  background: #fff;
  border: 1px solid var(--color-border-light, #e5e6eb);
  border-radius: 3px;
  padding: 0 6px;
  line-height: 20px;
}
.idp-nd-track-fill-tag.is-resp {
  color: #d25f00;
  border-color: #f7c8a8;
  background: #fdf3ea;
}
/* 本人复盘整体总结卡（复盘节点具体内容底部，留空不渲染） */
.idp-nd-overall {
  margin-top: 10px;
  padding: 10px 14px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  background: var(--color-fill-1, #f7f8fa);
}
.idp-nd-overall-title {
  margin: 0 0 4px;
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text-primary, #1d2129);
}
.idp-nd-overall-text {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--color-text-regular, #4e5969);
  white-space: pre-wrap;
  word-break: break-word;
}
.idp-nd-facts {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 24px;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
}
.idp-nd-remark {
  margin: 8px 0 0;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-nd-section {
  margin-bottom: 12px;
}
.idp-nd-section:last-child {
  margin-bottom: 0;
}
.idp-nd-section-label {
  display: inline-block;
  font-size: 12px;
  font-weight: 500;
  color: var(--color-text-muted, #86909c);
  background: var(--color-fill-1, #f7f8fa);
  border-radius: 3px;
  padding: 2px 8px;
  margin-bottom: 6px;
}
.idp-nd-goals {
  list-style: none;
  margin: 0;
  padding: 0;
  counter-reset: goal;
}
.idp-nd-goals li {
  counter-increment: goal;
  font-size: 13px;
  color: var(--color-text, #1d2129);
  padding: 5px 0 5px 26px;
  position: relative;
  word-break: break-word;
}
.idp-nd-goals li::before {
  content: counter(goal);
  position: absolute;
  left: 4px;
  top: 6px;
  width: 17px;
  height: 17px;
  border-radius: 50%;
  background: var(--color-primary-light, #eff4ff);
  color: var(--color-primary, #2563eb);
  font-size: 11px;
  line-height: 17px;
  text-align: center;
}
.idp-nd-ability {
  padding: 8px 10px;
  border: 1px solid var(--color-border-light, #f0f1f3);
  border-radius: 6px;
  margin-bottom: 8px;
}
.idp-nd-ability:last-child {
  margin-bottom: 0;
}
.idp-nd-ability-line {
  display: flex;
  align-items: baseline;
  gap: 12px;
  flex-wrap: wrap;
}
.idp-nd-ability-line b {
  font-size: 13px;
  color: var(--color-text, #1d2129);
}
.idp-nd-ability-line span {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  font-variant-numeric: tabular-nums;
}
.idp-nd-ability-ext {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 18px;
  margin-top: 5px;
}
.idp-nd-ability-ext span {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-nd-cat {
  margin-bottom: 14px;
}
.idp-nd-cat:last-child {
  margin-bottom: 0;
}
.idp-nd-cat-title {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text, #1d2129);
}
.idp-nd-group {
  margin-bottom: 10px;
}
.idp-nd-group:last-child {
  margin-bottom: 0;
}
.idp-nd-group-title {
  margin: 0 0 6px;
  font-size: 12px;
  font-weight: 500;
  color: var(--color-text-secondary, #4e5969);
}
/* 明细行状态色（与详情页一致） */
.idp-nd-card :deep(.is-blue) {
  color: var(--color-primary, #2563eb);
}
.idp-nd-card :deep(.is-green) {
  color: var(--color-success, #00b42a);
}
.idp-nd-card :deep(.is-orange) {
  color: var(--color-warning, #ff7d00);
}
.idp-nd-card :deep(.is-ink) {
  color: var(--color-text, #1d2129);
}
/* 计划结束节点：各复盘节点情况行（2026-12-17 归档全貌） */
.idp-nd-end-period {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 8px 6px;
  border-bottom: 1px solid var(--color-border, #e5e6eb);
  font-size: 13px;
}
.idp-nd-end-period:last-child {
  border-bottom: none;
}
.idp-nd-end-period.is-clickable {
  cursor: pointer;
}
.idp-nd-end-period.is-clickable:hover {
  background: var(--color-bg-secondary, #f7f8fa);
}
.idp-nd-end-period.is-open {
  background: var(--color-bg-secondary, #f7f8fa);
}
/* 展开面板：区间行下方的就地展开区，承接任务卡与整体总结 */
.idp-nd-end-panel {
  margin: 0 6px 8px;
  padding: 10px 12px;
  border: 1px solid var(--color-border, #e5e6eb);
  border-top: none;
  border-radius: 0 0 8px 8px;
  background: #fff;
}
.idp-nd-end-panel .idp-nd-track-cards {
  margin-top: 0;
}
.idp-nd-end-period-label {
  color: var(--color-text, #1d2129);
}
.idp-nd-end-period-dates {
  color: var(--color-text-secondary, #4e5969);
  font-size: 12px;
}
.idp-nd-end-period-state {
  flex-shrink: 0;
}
.idp-nd-end-period-summary {
  flex: 1;
  min-width: 0;
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.idp-nd-end-period-more {
  flex-shrink: 0;
  color: var(--color-primary, #2563eb);
  font-size: 12px;
}

/* 双方填写节点 · PC 对比版式（2026-12-21）：对齐对比合并页 能力项 → 721类别 → 字段行 */
.idp-nd-fill-cmp-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 20px;
  margin: 0 0 10px;
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-nd-fill-cmp-meta .is-my { color: #1d4ed8; }
.idp-nd-fill-cmp-meta .is-leader { color: #2e9e5b; }
/* 合并前就地编辑（2026-12-30）：「可直接修改」提示 + 自动保存状态 */
.idp-nd-edit-hint {
  margin-left: 8px;
  font-size: 12px;
  font-style: normal;
  color: var(--color-text-muted, #86909c);
}
.idp-nd-save-hint {
  margin-left: auto;
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
.idp-nd-save-hint.is-failed { color: var(--color-danger, #f56c6c); }
/* compact 自己侧责任人+删除一行排 */
.idp-nd-rowcard-ops {
  display: flex;
  align-items: center;
  gap: 8px;
}
.idp-nd-rowcard-ops .idp-nd-inline-owners { flex: 1; min-width: 0; }
/* compact 能力项标题旁的加行 +（2026-12-30 填写页同款） */
.idp-nd-cat-add {
  cursor: pointer;
  font-size: 14px;
  color: var(--color-primary, #2563eb);
  margin-left: 6px;
  vertical-align: middle;
}
.idp-nd-cat-add:hover { opacity: 0.75; }

/* —— 双方填写节点 · 自己侧编辑表格（2026-12-30 与填写页 IdpFillTable 同款版式） —— */
.idp-nd-ft-table { width: 100%; --el-table-row-hover-bg-color: transparent; }
/* 721类型列右边界加重（2026-12-31 用户定，对齐填写页）：第 4 列右侧竖线加粗加深 */
.idp-nd-ft-table :deep(th.el-table__cell:nth-child(4)),
.idp-nd-ft-table :deep(td.el-table__cell:nth-child(4)) {
  border-right: 2px solid #8a93a6;
}
.idp-nd-ft-table :deep(.el-table__cell) { vertical-align: top; }
/* 终稿 tab · 待合并上级编辑：合并生效按钮行 */
.idp-nd-merge-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}
.idp-nd-merge-tip {
  font-size: 12px;
  color: #86909c;
}
.idp-nd-ft-table :deep(td.col-mid),
.idp-nd-ft-table :deep(td.col-mid .cell) { vertical-align: middle; text-align: left; }
.idp-nd-ft-table :deep(.el-table__cell) .cell { word-break: break-word; }
.idp-nd-ft-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell:not(.col-plain)) { background: #e8f1fc; }
.idp-nd-ft-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell.col-plain) { background: #ffffff; }
.idp-nd-item-name { font-weight: 500; color: var(--color-text, #1d2129); }
.idp-nd-level { font-size: 12px; color: #4e5969; }
.idp-nd-level.is-target { color: var(--color-primary, #2563eb); }
.idp-nd-cat { display: inline-block; font-size: 12px; padding: 2px 8px; border-radius: 4px; white-space: nowrap; }
.idp-nd-cat.is-cat-1 { color: #1d4ed8; background: #e8f1ff; }
.idp-nd-cat.is-cat-2 { color: #008c1e; background: #e8ffea; }
.idp-nd-cat.is-cat-3 { color: #d25f00; background: #fff7e8; }
.idp-nd-cat-ops { display: inline-flex; align-items: center; margin-left: 6px; vertical-align: middle; }
/* 类别块与块之间的稍深分隔线（同填写页） */
.idp-node-detail .idp-nd-ft-table
  :deep(tr.el-table__row.is-cat-block-start:not(:first-child) td.el-table__cell:not(.col-plain)) {
  border-top: 2px solid #8a93a6;
}
/* 缺格红框（同填写页）：校验后仍为空的输入框内描边红，填上即灭 */
.idp-node-detail :deep(.el-textarea.is-missing .el-textarea__inner),
.idp-node-detail :deep(.el-input.is-missing .el-input__wrapper),
.idp-node-detail :deep(.el-date-editor.is-missing),
.idp-node-detail :deep(.idp-owner-search.is-missing .el-input__wrapper) {
  box-shadow: 0 0 0 1px #f56c6c inset;
}
.idp-node-detail .idp-nd-ft-table :deep(tr.el-table__row.is-missing-row td.el-table__cell) {
  background: #fff8f8;
}
.idp-nd-cmp-block {
  margin-bottom: 18px;
}
.idp-nd-cmp-title {
  font-size: 16px;
  font-weight: 600;
  margin: 0 0 10px;
  padding-left: 8px;
  border-left: 3px solid var(--color-primary, #2563eb);
  color: var(--color-text, #1d2129);
}
.idp-nd-cmp-table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  background: var(--color-card, #fff);
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 8px;
  overflow: hidden;
  margin-bottom: 14px;
}
.idp-nd-cmp-table th,
.idp-nd-cmp-table td {
  border: 1px solid var(--color-border, #e5e6eb);
  padding: 10px;
  vertical-align: top;
  text-align: left;
  font-size: 13px;
  word-break: break-word;
}
.idp-nd-cmp-table th {
  background: var(--color-bg, #f5f7fa);
  font-weight: 500;
  color: var(--color-text-secondary, #4e5969);
  text-align: center;
}
.idp-nd-cmp-table col.col-cat { width: 110px; }
.idp-nd-cmp-table col.col-field { width: 120px; }
.idp-nd-cmp-table td.col-cat {
  vertical-align: middle;
  text-align: left;
}
.idp-nd-cmp-table td.col-field {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
  background: var(--color-bg, #f5f7fa);
  line-height: 1.4;
  vertical-align: middle;
  text-align: left;
}
.idp-nd-cmp-row td { vertical-align: middle; }
.idp-nd-cmp-row.is-content td:not(.col-field):not(.col-cat) {
  vertical-align: top;
}
.idp-nd-cmp-cat-tag {
  display: inline-block;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 4px;
  white-space: nowrap;
}
.idp-nd-cmp-cat-tag.is-cat-1 { color: #1d4ed8; background: #e8f1ff; }
.idp-nd-cmp-cat-tag.is-cat-2 { color: #008c1e; background: #e8ffea; }
.idp-nd-cmp-cat-tag.is-cat-3 { color: #d25f00; background: #fff7e8; }
/* 合并生效「稿件」列来源 tag（2026-12-30 用户定）：本人稿蓝 / 上级稿绿 / 双方灰 */
.idp-nd-src {
  display: inline-block;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 4px;
  white-space: nowrap;
}
.idp-nd-src.is-src-1 { color: #1d4ed8; background: #e8f1ff; }
.idp-nd-src.is-src-2 { color: #008c1e; background: #e8ffea; }
.idp-nd-src.is-src-0 { color: #4e5969; background: #f2f3f5; }
.idp-nd-cmp-content-text {
  white-space: pre-wrap;
  word-break: break-word;
}
.idp-nd-cmp-view-measure,
.idp-nd-cmp-view-owners,
.idp-nd-cmp-view-date {
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--color-text, #1d2129);
}
.idp-nd-cmp-empty {
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
}

/* 合并生效节点（5 列：721类别 | 字段 | 本人稿 | 上级稿 | 终稿）
   终稿列淡蓝底突出最终结果；隐去列宽由 table-layout:fixed 剩余三等分 */
.idp-nd-cmp-table.is-merge col.col-cat { width: 110px; }
.idp-nd-cmp-table.is-merge col.col-field { width: 110px; }
.idp-nd-cmp-table th.is-final { color: var(--color-primary, #2563eb); }
.idp-nd-cmp-table td.is-final {
  background: var(--color-primary-light, #eff4ff);
}
.idp-nd-cmp-table td.is-final.is-dropped {
  background: var(--color-bg, #fafbfc);
  opacity: 0.72;
}
.idp-nd-cmp-status {
  display: inline-block;
  font-size: 12px;
  white-space: nowrap;
}
.idp-nd-cmp-status.is-blue { color: var(--color-primary, #2563eb); }
.idp-nd-cmp-status.is-green { color: var(--color-success, #00b42a); }
.idp-nd-cmp-status.is-orange { color: var(--color-warning, #ff7d00); }
.idp-nd-cmp-status.is-ink { color: var(--color-text, #1d2129); }
.idp-nd-cmp-empty.is-dropped-note {
  color: var(--color-text-secondary, #4e5969);
}

/* 执行跟踪节点 · PC 复盘列表版式（2026-12-21 用户定，对齐复盘页） */
.idp-nd-track-tip {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  background: var(--color-bg, #f5f7fa);
  border-radius: 6px;
  padding: 8px 12px;
  margin: 0 0 12px;
}
.idp-nd-track-table :deep(.el-table__cell) {
  vertical-align: top;
}
.idp-nd-track-table :deep(td.col-mid),
.idp-nd-track-table :deep(td.col-mid .cell) {
  vertical-align: middle;
  text-align: left;
}
.idp-nd-track-table :deep(.el-table__cell) .cell {
  word-break: break-word;
}
/* 相邻行底色区分：斑马纹浅蓝 #e8f1fc；能力项列（col-item，含跨行合并单元格）任何模式都不参与隔行底色，
   固定白底；非 hideTrack 时类别列（col-plain）也不参与；鼠标悬浮不变色。
   hideTrack（复盘记录 / 我的复盘，隐藏顶部进度图）类别列跟其余列一起铺色 */
.idp-nd-track-table {
  --el-table-row-hover-bg-color: transparent;
}
/* 关掉 EP 的 td 背景过渡（el-table--enable-row-transition，1-99 行自动加）：
   复盘节点切换时 row-key 复用行、相邻两节点行数不同（如 6↔5）会让条纹奇偶翻转，
   background-color 0.25s 过渡结束后 Chromium 漏重绘，屏幕残留上一个节点的斑马纹
   （DOM class/computedStyle 都对，只是像素没刷）；hover 底色本表已透明，无副作用 */
.idp-nd-track-table :deep(.el-table__body td.el-table__cell) {
  transition: none;
}
.idp-nd-track-table:not(.is-hide-track) :deep(.el-table__body tr.el-table__row--striped td.el-table__cell:not(.col-plain)) {
  background: #e8f1fc;
}
.idp-nd-track-table:not(.is-hide-track) :deep(.el-table__body tr.el-table__row--striped td.el-table__cell.col-plain) {
  background: #ffffff;
}
.idp-nd-track-table.is-hide-track :deep(.el-table__body tr.el-table__row--striped td.el-table__cell:not(.col-item)) {
  background: #e8f1fc;
}
.idp-nd-track-table :deep(.el-table__body tr.el-table__row--striped td.el-table__cell.col-item) {
  background: #ffffff;
}
.idp-nd-track-table :deep(.el-table__cell .cell) {
  overflow: visible;
  text-overflow: clip;
  white-space: normal;
}
.idp-nd-track-table :deep(.el-textarea.is-missing .el-textarea__inner) {
  box-shadow: 0 0 0 1px #f56c6c inset;
}
.idp-nd-track-item-name {
  font-weight: 500;
  color: var(--color-text, #1d2129);
}
.idp-nd-track-status-text {
  font-size: 12px;
  color: var(--color-text-secondary, #4e5969);
}
.idp-nd-overall-edit {
  margin-top: 12px;
}
.idp-nd-overall-label {
  display: block;
  font-size: 13px;
  color: var(--color-text-secondary, #4e5969);
  margin-bottom: 6px;
}
.idp-nd-track-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}
.idp-nd-track-note {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
}
</style>
