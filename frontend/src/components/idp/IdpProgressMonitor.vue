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
        <button type="button" class="idp-nd-tab is-content" :class="{ 'is-active': ndTab === 'content' }" @click="ndTab = 'content'">具体内容</button>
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
      <!-- tab：终稿（合并生效节点）＝ 合并后的最终计划明细；
           PC 端改为与详情页「发展计划」同款表格（2026-12-21 用户定，共用 IdpPlanDetailTable）；
           移动端紧凑模式仍为卡片式 -->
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
          <p v-else class="idp-nd-empty">暂无合并后的终稿</p>
        </template>
        <template v-else>
          <IdpPlanDetailTable
            v-if="plan?.details?.length"
            :details="plan.details"
            :plan-items="plan.planItems"
            :show-status="false"
            :show-finish-date="false"
          />
          <p v-else class="idp-nd-empty">暂无合并后的终稿</p>
        </template>
      </template>
      <!-- tab2：该阶段的具体内容 -->
      <template v-else>
      <!-- 双方填写：固定本人/上级两列（没提交的一方给占位卡，布局不随提交人数变化） -->
      <template v-if="stageKey === 'fill'">
        <!-- 紧凑模式（移动端）：按 大类 → 能力项 分卡，卡内本人/上级两段对照；
             2026-12-30 起自己一侧就地可编辑（内容/衡量 textarea + 责任人选择 + 日期） -->
        <template v-if="compact">
          <p v-if="myRole && editSaveHint" class="idp-nd-save-hint" :class="{ 'is-failed': !!failedCells.size }">{{ editSaveHint }}</p>
          <div v-for="block in fillCompactBlocks" :key="block.cat" class="idp-nd-cat">
            <h6 class="idp-nd-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h6>
            <div v-for="item in block.items" :key="item.itemName" class="idp-nd-merge-item">
              <p class="idp-nd-group-title">{{ item.itemName }}</p>
              <div class="idp-nd-merge-side is-my">
                <p class="idp-nd-merge-side-label">
                  本人填写（{{ mergeSlot(1)?.authorName ?? '本人' }}<template v-if="mergeSlot(1)"> · 提交于 {{ fmtTime(mergeSlot(1)!.submitTime) }}</template>）
                  <em v-if="canEditOwn(1)" class="idp-nd-edit-hint">可直接修改</em>
                </p>
                <template v-if="item.myRows.length">
                  <div v-for="(row, ri) in item.myRows" :key="ri" class="idp-nd-rowcard">
                    <el-input
                      v-if="editCellOf(item.itemName, catNoOf(block.cat), ri, 'self', row)"
                      v-model="editCellOf(item.itemName, catNoOf(block.cat), ri, 'self', row)!.content"
                      type="textarea"
                      :autosize="{ minRows: 1, maxRows: 4 }"
                      maxlength="500"
                      class="idp-nd-inline-input"
                      @change="onCellChange(item.itemName, catNoOf(block.cat), ri, 'self')"
                    />
                    <p v-else class="idp-nd-rowcard-content">{{ row.content }}</p>
                    <div class="idp-nd-rowcard-meta">
                      <template v-if="editCellOf(item.itemName, catNoOf(block.cat), ri, 'self', row)">
                        <el-input
                          v-model="editCellOf(item.itemName, catNoOf(block.cat), ri, 'self', row)!.measure"
                          type="textarea"
                          :autosize="{ minRows: 1, maxRows: 3 }"
                          maxlength="200"
                          class="idp-nd-inline-input"
                          @change="onCellChange(item.itemName, catNoOf(block.cat), ri, 'self')"
                        />
                        <el-date-picker
                          v-model="editCellOf(item.itemName, catNoOf(block.cat), ri, 'self', row)!.dueDate"
                          type="date"
                          value-format="YYYY-MM-DD"
                          placeholder="完成时间"
                          style="width: 100%"
                          @change="onCellChange(item.itemName, catNoOf(block.cat), ri, 'self')"
                        />
                        <IdpOwnerSearch
                          v-model="editCellOf(item.itemName, catNoOf(block.cat), ri, 'self', row)!.owners"
                          placeholder="责任人（姓名/拼音搜索）"
                          class="idp-nd-inline-owners"
                          @update:model-value="onCellChange(item.itemName, catNoOf(block.cat), ri, 'self')"
                        />
                      </template>
                      <template v-else>
                        <span>衡量标准：{{ row.measure || '—' }}</span>
                        <span v-if="row.dueDate">完成时间：{{ row.dueDate }}</span>
                      </template>
                    </div>
                    <p v-if="!editCellOf(item.itemName, catNoOf(block.cat), ri, 'self', row)" class="idp-nd-rowcard-owners">责任人：{{ ownersStr(row) }}</p>
                  </div>
                </template>
                <p v-else class="idp-nd-empty">未填写</p>
              </div>
              <div class="idp-nd-merge-side is-leader">
                <p class="idp-nd-merge-side-label">
                  上级填写（{{ mergeSlot(2)?.authorName ?? '上级' }}<template v-if="mergeSlot(2)"> · 提交于 {{ fmtTime(mergeSlot(2)!.submitTime) }}</template>）
                  <em v-if="canEditOwn(2)" class="idp-nd-edit-hint">可直接修改</em>
                </p>
                <template v-if="item.leaderRows.length">
                  <div v-for="(row, ri) in item.leaderRows" :key="ri" class="idp-nd-rowcard">
                    <el-input
                      v-if="editCellOf(item.itemName, catNoOf(block.cat), ri, 'leader', row)"
                      v-model="editCellOf(item.itemName, catNoOf(block.cat), ri, 'leader', row)!.content"
                      type="textarea"
                      :autosize="{ minRows: 1, maxRows: 4 }"
                      maxlength="500"
                      class="idp-nd-inline-input"
                      @change="onCellChange(item.itemName, catNoOf(block.cat), ri, 'leader')"
                    />
                    <p v-else class="idp-nd-rowcard-content">{{ row.content }}</p>
                    <div class="idp-nd-rowcard-meta">
                      <template v-if="editCellOf(item.itemName, catNoOf(block.cat), ri, 'leader', row)">
                        <el-input
                          v-model="editCellOf(item.itemName, catNoOf(block.cat), ri, 'leader', row)!.measure"
                          type="textarea"
                          :autosize="{ minRows: 1, maxRows: 3 }"
                          maxlength="200"
                          class="idp-nd-inline-input"
                          @change="onCellChange(item.itemName, catNoOf(block.cat), ri, 'leader')"
                        />
                        <el-date-picker
                          v-model="editCellOf(item.itemName, catNoOf(block.cat), ri, 'leader', row)!.dueDate"
                          type="date"
                          value-format="YYYY-MM-DD"
                          placeholder="完成时间"
                          style="width: 100%"
                          @change="onCellChange(item.itemName, catNoOf(block.cat), ri, 'leader')"
                        />
                        <IdpOwnerSearch
                          v-model="editCellOf(item.itemName, catNoOf(block.cat), ri, 'leader', row)!.owners"
                          placeholder="责任人（姓名/拼音搜索）"
                          class="idp-nd-inline-owners"
                          @update:model-value="onCellChange(item.itemName, catNoOf(block.cat), ri, 'leader')"
                        />
                      </template>
                      <template v-else>
                        <span>衡量标准：{{ row.measure || '—' }}</span>
                        <span v-if="row.dueDate">完成时间：{{ row.dueDate }}</span>
                      </template>
                    </div>
                    <p v-if="!editCellOf(item.itemName, catNoOf(block.cat), ri, 'leader', row)" class="idp-nd-rowcard-owners">责任人：{{ ownersStr(row) }}</p>
                  </div>
                </template>
                <p v-else class="idp-nd-empty">未填写</p>
              </div>
            </div>
          </div>
        </template>
        <div v-else class="idp-nd-fill-cmp">
          <!-- 顶部说明：本人/上级提交信息（没提交也占位）；
               2026-12-30 起合并前自己一侧的内容就地可编辑（下方表格内直接改，防抖自动保存） -->
          <p class="idp-nd-fill-cmp-meta">
            <span class="is-my">
              <template v-if="mergeSlot(1)">本人「{{ mergeSlot(1)!.authorName }}」 · 提交于 {{ fmtTime(mergeSlot(1)!.submitTime) }}</template>
              <template v-else>本人（尚未提交）</template>
              <em v-if="canEditOwn(1)" class="idp-nd-edit-hint">可直接修改，自动保存</em>
            </span>
            <span class="is-leader">
              <template v-if="mergeSlot(2)">上级「{{ mergeSlot(2)!.authorName }}」 · 提交于 {{ fmtTime(mergeSlot(2)!.submitTime) }}</template>
              <template v-else>上级（尚未提交）</template>
              <em v-if="canEditOwn(2)" class="idp-nd-edit-hint">可直接修改，自动保存</em>
            </span>
            <span v-if="editSaveHint" class="idp-nd-save-hint" :class="{ 'is-failed': !!failedCells.size }">{{ editSaveHint }}</span>
          </p>
          <!-- 版式对齐对比合并页（2026-12-21 用户定）：能力项块 → 721类别（同类合并）→ 字段分行；
               本人稿/上级稿同字段同行对齐，纯只读（无终稿列/无采用按钮） -->
          <template v-if="fillCompareBlocks.length">
            <div v-for="block in fillCompareBlocks" :key="block.itemName" class="idp-nd-cmp-block">
              <h3 class="idp-nd-cmp-title">{{ block.itemName }}</h3>
              <table class="idp-nd-cmp-table">
                <colgroup>
                  <col class="col-cat" />
                  <col class="col-field" />
                  <col class="col-self" />
                  <col class="col-leader" />
                </colgroup>
                <thead>
                  <tr>
                    <th>721类别</th>
                    <th>字段</th>
                    <th>本人稿</th>
                    <th>上级稿</th>
                  </tr>
                </thead>
                <tbody>
                  <template v-for="group in block.groups" :key="group.category">
                    <template v-for="(row, rIdx) in group.rows" :key="rIdx">
                      <!-- 字段 1：具体行动/学习内容（自己一侧可就地编辑，2026-12-30） -->
                      <tr class="idp-nd-cmp-row is-content">
                        <td v-if="rIdx === 0" :rowspan="group.rows.length * 4" class="col-cat">
                          <span class="idp-nd-cmp-cat-tag" :class="`is-cat-${group.category}`">
                            {{ CAT_NAMES[CAT_CHAR[group.category]] }} ({{ CAT_CHAR[group.category] }})
                          </span>
                        </td>
                        <td class="col-field">具体行动/学习内容</td>
                        <td class="col-cell">
                          <template v-if="row.self">
                            <el-input
                              v-if="editCellOf(block.itemName, group.category, rIdx, 'self', row.self)"
                              v-model="editCellOf(block.itemName, group.category, rIdx, 'self', row.self)!.content"
                              type="textarea"
                              :autosize="{ minRows: 1, maxRows: 4 }"
                              maxlength="500"
                              class="idp-nd-inline-input"
                              @change="onCellChange(block.itemName, group.category, rIdx, 'self')"
                            />
                            <span v-else class="idp-nd-cmp-content-text">{{ row.self.content || '—' }}</span>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasSelf ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell">
                          <template v-if="row.leader">
                            <el-input
                              v-if="editCellOf(block.itemName, group.category, rIdx, 'leader', row.leader)"
                              v-model="editCellOf(block.itemName, group.category, rIdx, 'leader', row.leader)!.content"
                              type="textarea"
                              :autosize="{ minRows: 1, maxRows: 4 }"
                              maxlength="500"
                              class="idp-nd-inline-input"
                              @change="onCellChange(block.itemName, group.category, rIdx, 'leader')"
                            />
                            <span v-else class="idp-nd-cmp-content-text">{{ row.leader.content || '—' }}</span>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasLeader ? '（未填）' : '没选择' }}</span>
                        </td>
                      </tr>
                      <!-- 字段 2：衡量标准 -->
                      <tr class="idp-nd-cmp-row">
                        <td class="col-field">衡量标准</td>
                        <td class="col-cell">
                          <template v-if="row.self">
                            <el-input
                              v-if="editCellOf(block.itemName, group.category, rIdx, 'self', row.self)"
                              v-model="editCellOf(block.itemName, group.category, rIdx, 'self', row.self)!.measure"
                              type="textarea"
                              :autosize="{ minRows: 1, maxRows: 3 }"
                              maxlength="200"
                              class="idp-nd-inline-input"
                              @change="onCellChange(block.itemName, group.category, rIdx, 'self')"
                            />
                            <div v-else class="idp-nd-cmp-view-measure">{{ row.self.measure || '—' }}</div>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasSelf ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell">
                          <template v-if="row.leader">
                            <el-input
                              v-if="editCellOf(block.itemName, group.category, rIdx, 'leader', row.leader)"
                              v-model="editCellOf(block.itemName, group.category, rIdx, 'leader', row.leader)!.measure"
                              type="textarea"
                              :autosize="{ minRows: 1, maxRows: 3 }"
                              maxlength="200"
                              class="idp-nd-inline-input"
                              @change="onCellChange(block.itemName, group.category, rIdx, 'leader')"
                            />
                            <div v-else class="idp-nd-cmp-view-measure">{{ row.leader.measure || '—' }}</div>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasLeader ? '（未填）' : '没选择' }}</span>
                        </td>
                      </tr>
                      <!-- 字段 3：责任人 -->
                      <tr class="idp-nd-cmp-row">
                        <td class="col-field">责任人</td>
                        <td class="col-cell">
                          <template v-if="row.self">
                            <IdpOwnerSearch
                              v-if="editCellOf(block.itemName, group.category, rIdx, 'self', row.self)"
                              v-model="editCellOf(block.itemName, group.category, rIdx, 'self', row.self)!.owners"
                              placeholder="姓名/拼音搜索"
                              class="idp-nd-inline-owners"
                              @update:model-value="onCellChange(block.itemName, group.category, rIdx, 'self')"
                            />
                            <div v-else class="idp-nd-cmp-view-owners">{{ ownersStr(row.self) }}</div>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasSelf ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell">
                          <template v-if="row.leader">
                            <IdpOwnerSearch
                              v-if="editCellOf(block.itemName, group.category, rIdx, 'leader', row.leader)"
                              v-model="editCellOf(block.itemName, group.category, rIdx, 'leader', row.leader)!.owners"
                              placeholder="姓名/拼音搜索"
                              class="idp-nd-inline-owners"
                              @update:model-value="onCellChange(block.itemName, group.category, rIdx, 'leader')"
                            />
                            <div v-else class="idp-nd-cmp-view-owners">{{ ownersStr(row.leader) }}</div>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasLeader ? '（未填）' : '没选择' }}</span>
                        </td>
                      </tr>
                      <!-- 字段 4：计划完成时间 -->
                      <tr class="idp-nd-cmp-row">
                        <td class="col-field">计划完成时间</td>
                        <td class="col-cell">
                          <template v-if="row.self">
                            <el-date-picker
                              v-if="editCellOf(block.itemName, group.category, rIdx, 'self', row.self)"
                              v-model="editCellOf(block.itemName, group.category, rIdx, 'self', row.self)!.dueDate"
                              type="date"
                              value-format="YYYY-MM-DD"
                              placeholder="选择日期"
                              style="width: 100%"
                              @change="onCellChange(block.itemName, group.category, rIdx, 'self')"
                            />
                            <div v-else class="idp-nd-cmp-view-date">{{ row.self.dueDate || '—' }}</div>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasSelf ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell">
                          <template v-if="row.leader">
                            <el-date-picker
                              v-if="editCellOf(block.itemName, group.category, rIdx, 'leader', row.leader)"
                              v-model="editCellOf(block.itemName, group.category, rIdx, 'leader', row.leader)!.dueDate"
                              type="date"
                              value-format="YYYY-MM-DD"
                              placeholder="选择日期"
                              style="width: 100%"
                              @change="onCellChange(block.itemName, group.category, rIdx, 'leader')"
                            />
                            <div v-else class="idp-nd-cmp-view-date">{{ row.leader.dueDate || '—' }}</div>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasLeader ? '（未填）' : '没选择' }}</span>
                        </td>
                      </tr>
                    </template>
                  </template>
                </tbody>
              </table>
            </div>
          </template>
          <p v-else class="idp-nd-empty">双方都还没提交草稿</p>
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

      <!-- 合并生效：固定三列（本人草稿 / 上级草稿 / 合并后计划），没草稿显示占位，布局不随人数变化 -->
      <template v-if="stageKey === 'merge'">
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
          <!-- 版式对齐对比合并页（2026-12-21 用户定）：能力项块 → 721类别（同类合并）→ 字段分行；
               本人稿/上级稿/终稿同字段同行对齐；终稿最后一行带明细状态；不采用行灰化标「不采用」 -->
          <template v-if="mergeCompareBlocks.length">
            <div v-for="block in mergeCompareBlocks" :key="block.itemName" class="idp-nd-cmp-block">
              <h3 class="idp-nd-cmp-title">{{ block.itemName }}</h3>
              <table class="idp-nd-cmp-table is-merge">
                <colgroup>
                  <col class="col-cat" />
                  <col class="col-field" />
                  <col class="col-self" />
                  <col class="col-leader" />
                  <col class="col-final" />
                </colgroup>
                <thead>
                  <tr>
                    <th>721类别</th>
                    <th>字段</th>
                    <th>本人稿</th>
                    <th>上级稿</th>
                    <th class="is-final">终稿</th>
                  </tr>
                </thead>
                <tbody>
                  <template v-for="group in block.groups" :key="group.category">
                    <template v-for="(row, rIdx) in group.rows" :key="rIdx">
                      <!-- 字段 1：具体行动/学习内容 -->
                      <tr class="idp-nd-cmp-row is-content">
                        <td v-if="rIdx === 0" :rowspan="group.rows.length * 5" class="col-cat">
                          <span class="idp-nd-cmp-cat-tag" :class="`is-cat-${group.category}`">
                            {{ CAT_NAMES[CAT_CHAR[group.category]] }} ({{ CAT_CHAR[group.category] }})
                          </span>
                        </td>
                        <td class="col-field">具体行动/学习内容</td>
                        <td class="col-cell">
                          <template v-if="row.self">
                            <span class="idp-nd-cmp-content-text">{{ row.self.content || '—' }}</span>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasSelf ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell">
                          <template v-if="row.leader">
                            <span class="idp-nd-cmp-content-text">{{ row.leader.content || '—' }}</span>
                          </template>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasLeader ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell is-final" :class="{ 'is-dropped': row.merged?.adopted === 0 }">
                          <template v-if="row.merged && row.merged.adopted !== 0">
                            <span class="idp-nd-cmp-content-text">{{ row.merged.content || '—' }}</span>
                          </template>
                          <span v-else-if="row.merged" class="idp-nd-cmp-empty is-dropped-note">不采用</span>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasMerged ? '（未填）' : '未合并' }}</span>
                        </td>
                      </tr>
                      <!-- 字段 2：衡量标准 -->
                      <tr class="idp-nd-cmp-row">
                        <td class="col-field">衡量标准</td>
                        <td class="col-cell">
                          <div v-if="row.self" class="idp-nd-cmp-view-measure">{{ row.self.measure || '—' }}</div>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasSelf ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell">
                          <div v-if="row.leader" class="idp-nd-cmp-view-measure">{{ row.leader.measure || '—' }}</div>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasLeader ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell is-final" :class="{ 'is-dropped': row.merged?.adopted === 0 }">
                          <div v-if="row.merged && row.merged.adopted !== 0" class="idp-nd-cmp-view-measure">{{ row.merged.measure || '—' }}</div>
                          <span v-else class="idp-nd-cmp-empty">—</span>
                        </td>
                      </tr>
                      <!-- 字段 3：责任人 -->
                      <tr class="idp-nd-cmp-row">
                        <td class="col-field">责任人</td>
                        <td class="col-cell">
                          <div v-if="row.self" class="idp-nd-cmp-view-owners">{{ ownersStr(row.self) }}</div>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasSelf ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell">
                          <div v-if="row.leader" class="idp-nd-cmp-view-owners">{{ ownersStr(row.leader) }}</div>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasLeader ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell is-final" :class="{ 'is-dropped': row.merged?.adopted === 0 }">
                          <div v-if="row.merged && row.merged.adopted !== 0" class="idp-nd-cmp-view-owners">{{ ownersStr(row.merged) }}</div>
                          <span v-else class="idp-nd-cmp-empty">—</span>
                        </td>
                      </tr>
                      <!-- 字段 4：计划完成时间 -->
                      <tr class="idp-nd-cmp-row">
                        <td class="col-field">计划完成时间</td>
                        <td class="col-cell">
                          <div v-if="row.self" class="idp-nd-cmp-view-date">{{ row.self.dueDate || '—' }}</div>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasSelf ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell">
                          <div v-if="row.leader" class="idp-nd-cmp-view-date">{{ row.leader.dueDate || '—' }}</div>
                          <span v-else class="idp-nd-cmp-empty">{{ group.hasLeader ? '（未填）' : '没选择' }}</span>
                        </td>
                        <td class="col-cell is-final" :class="{ 'is-dropped': row.merged?.adopted === 0 }">
                          <div v-if="row.merged && row.merged.adopted !== 0" class="idp-nd-cmp-view-date">{{ row.merged.dueDate || '—' }}</div>
                          <span v-else class="idp-nd-cmp-empty">—</span>
                        </td>
                      </tr>
                      <!-- 字段 5：状态（终稿明细状态；不采用行标「不采用」） -->
                      <tr class="idp-nd-cmp-row">
                        <td class="col-field">状态</td>
                        <td class="col-cell">
                          <span class="idp-nd-cmp-empty">—</span>
                        </td>
                        <td class="col-cell">
                          <span class="idp-nd-cmp-empty">—</span>
                        </td>
                        <td class="col-cell is-final" :class="{ 'is-dropped': row.merged?.adopted === 0 }">
                          <template v-if="row.merged && row.merged.adopted !== 0">
                            <span class="idp-nd-cmp-status" :class="TASK_STATUS[row.merged.status ?? 0]?.cls">
                              {{ TASK_STATUS[row.merged.status ?? 0]?.name }}
                            </span>
                          </template>
                          <span v-else-if="row.merged" class="idp-nd-cmp-empty is-dropped-note">不采用</span>
                          <span v-else class="idp-nd-cmp-empty">—</span>
                        </td>
                      </tr>
                    </template>
                  </template>
                </tbody>
              </table>
            </div>
          </template>
          <p v-else class="idp-nd-empty">尚未合并</p>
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
import IdpPlanDetailTable from '@/components/idp/IdpPlanDetailTable.vue'
import IdpOwnerSearch, { type IdpOwnerPicked } from '@/components/idp/IdpOwnerSearch.vue'
import { useUserStore } from '@/stores/user'
import { getIdpReviewFill, getIdpReviews, saveIdpDraftItem, submitIdpReview } from '@/api/idp'
import type { IdpCategory, IdpDetailRow, IdpDraftCacheItemRequest, IdpLogRow, IdpOwnerRef, IdpPeriodReviews, IdpPeriodRow, IdpPlanDetail, IdpReviewFillView, IdpTrackTaskRow } from '@/types/idp'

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
/** 详情区 tab：content 具体内容（默认）/ final 终稿（仅合并生效显示，且该节点默认停在终稿）/ logs 阶段记录 */
const ndTab = ref<'logs' | 'content' | 'final'>('content')
/** 节点选中后详情区默认停的 tab：合并生效默认看终稿，其余节点默认具体内容 */
const defaultTabFor = (key: string) => (key === '合并生效' ? 'final' : 'content') as 'content' | 'final'
watch(
  () => props.logs,
  () => {
    selectedKey.value = ''
    ndTab.value = 'content'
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
/** 未点节点、默认落在当前节点时，同样按节点给默认 tab（合并生效→终稿） */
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

/** 编辑态副本：key = `${itemName}|${category}|${rowIdx}|${side}`，改动前先落副本防直接改 props */
interface EditCell { content: string; measure: string; dueDate?: string; owners: IdpOwnerPicked[] }
const draftEdits = ref(new Map<string, EditCell>())
const saveTimers = new Map<string, number>()
const savingCells = reactive(new Set<string>())
const failedCells = reactive(new Set<string>())
let saveStopped = false

const cellKey = (itemName: string, category: number, idx: number, side: 'self' | 'leader') =>
  `${itemName}|${category}|${idx}|${side}`

/** 从草稿行生成可编辑副本（owners 转 IdpOwnerSearch 需要的 {resourceId,name}） */
const toEditCell = (row: IdpDetailRow): EditCell => ({
  content: row.content ?? '',
  measure: row.measure ?? '',
  dueDate: row.dueDate,
  owners: (row.owners ?? []).map(o => ({ resourceId: o.resourceId, name: o.name })),
})

const editCellOf = (itemName: string, category: number, idx: number, side: 'self' | 'leader', row: IdpDetailRow | null): EditCell | null => {
  if (!row || !canEditOwn(side === 'self' ? 1 : 2)) return null
  const key = cellKey(itemName, category, idx, side)
  let cell = draftEdits.value.get(key)
  if (!cell) {
    cell = toEditCell(row)
    draftEdits.value.set(key, cell)
  }
  return cell
}

const onCellChange = (itemName: string, category: number, idx: number, side: 'self' | 'leader') => {
  if (saveStopped) return
  const key = cellKey(itemName, category, idx, side)
  const old = saveTimers.get(key)
  if (old !== undefined) window.clearTimeout(old)
  saveTimers.set(key, window.setTimeout(() => {
    saveTimers.delete(key)
    void saveItem(itemName, category, side)
  }, 600))
}

/** 一个「能力项 × 类别」块内所有属于本侧、已开编辑的行 → save-item 接口入参 */
const groupItems = (itemName: string, category: number, side: 'self' | 'leader'): IdpDraftCacheItemRequest[] => {
  const out: IdpDraftCacheItemRequest[] = []
  for (const [key, cell] of draftEdits.value) {
    const [itName, cat, , cellSide] = key.split('|')
    if (itName !== itemName || Number(cat) !== category || cellSide !== side) continue
    out.push({
      category: Number(cat) as IdpCategory,
      content: cell.content.trim(),
      measure: cell.measure.trim(),
      dueDate: cell.dueDate || undefined,
      ownerIds: cell.owners.map(o => o.resourceId),
    })
  }
  return out
}

const saveItem = async (itemName: string, category: number, side: 'self' | 'leader') => {
  if (saveStopped || !props.plan) return
  const items = groupItems(itemName, category, side)
  if (!items.length) return
  const blockKey = `${side}:${itemName}|${category}`
  if (savingCells.has(blockKey)) return
  savingCells.add(blockKey)
  try {
    await saveIdpDraftItem(props.plan.id, { itemId: items[0] ? draftEditsItemId(itemName) : 0, items })
    failedCells.delete(blockKey)
    emit('draft-saved')
  } catch {
    failedCells.add(blockKey)
  } finally {
    savingCells.delete(blockKey)
  }
}

/** itemName → planItemId（save-item 接口按 plan_item 的能力项定位） */
const draftEditsItemId = (itemName: string) => {
  const hit = (props.plan?.planItems ?? []).find(p => p.itemName === itemName)
  return hit?.itemId ?? 0
}

/** 保存状态提示：编辑中有保存中/失败的块则显示 */
const editSaveHint = computed(() => {
  if (savingCells.size) return '保存中…'
  if (failedCells.size) return '有改动未保存，改后会自动重试'
  return ''
})

/** 计划/草稿变化时丢弃编辑副本（提交人变了/重新加载了，副本作废重落） */
watch(() => [props.plan?.id, props.plan?.drafts?.map(d => d.submitTime).join(',')],
  () => {
    draftEdits.value = new Map()
    failedCells.clear()
  })

onBeforeUnmount(() => {
  saveStopped = true
  for (const t of saveTimers.values()) window.clearTimeout(t)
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

/**
 * 紧凑模式（移动端）双方填写节点：按 大类 → 能力项 把本人/上级两方对齐成一张卡。
 * 对齐键用 itemName；没提交或该能力项没填的一侧显示「未填写」。
 */
const fillCompactBlocks = computed(() => {
  const myBlocks = mergeSlot(1)?.blocks ?? []
  const leaderBlocks = mergeSlot(2)?.blocks ?? []
  const cats = new Set<string>([...myBlocks.map((b) => b.cat), ...leaderBlocks.map((b) => b.cat)])
  const catList = ['A', 'B', 'C'].filter((c) => cats.has(c))
  return catList.map((cat) => {
    const my = myBlocks.find((b) => b.cat === cat)
    const leader = leaderBlocks.find((b) => b.cat === cat)
    const names = new Set<string>([...(my?.items ?? []).map((i) => i.itemName), ...(leader?.items ?? []).map((i) => i.itemName)])
    const items = [...names].map((itemName) => ({
      itemName,
      myRows: my?.items.find((i) => i.itemName === itemName)?.rows ?? [],
      leaderRows: leader?.items.find((i) => i.itemName === itemName)?.rows ?? [],
    }))
    return { cat, items }
  })
})

/* —— 双方填写节点 · PC 对比合并版式（2026-12-21 用户定） —— */

/** 类别数字 → A/B/C 字母（与 CAT_NAMES 配套） */
const CAT_CHAR: Record<number, string> = { 1: 'A', 2: 'B', 3: 'C' }

/** 同能力项同类别内本人/上级按序配对（一端多出来的行另一侧为 null） */
interface FillPairRow {
  self: IdpDetailRow | null
  leader: IdpDetailRow | null
}
interface FillCatGroup {
  category: number
  rows: FillPairRow[]
  /** 这一侧在该能力项下是否填了这一类别（区分「没选择」和「（未填）」） */
  hasSelf: boolean
  hasLeader: boolean
}
interface FillCompareBlock {
  itemName: string
  groups: FillCatGroup[]
}

/**
 * 双方填写节点对比版式数据（对齐对比合并页的 能力项 → 721类别 → 字段行 层级）：
 * 只取草稿快照（drafts），不做终稿列；
 * 同一（能力项, 类别）内本人/上级按序配对，剩余单侧行继续排在后面（一侧内容为 null）。
 * 能力项顺序跟随第一部分选定序；块内类别 在岗历练 → 他人辅导 → 课堂学习。
 */
const fillCompareBlocks = computed<FillCompareBlock[]>(() => {
  const draftOf = (role: 1 | 2) => plan.value?.drafts?.find(d => d.authorRole === role)
  const byKey = new Map<string, { itemName: string; category: number; self: IdpDetailRow[]; leader: IdpDetailRow[] }>()
  const push = (side: 'self' | 'leader', d: IdpDetailRow) => {
    const k = `${d.itemName}|${d.category}`
    const cell = byKey.get(k) ?? { itemName: d.itemName || '未命名', category: Number(d.category) || 1, self: [], leader: [] }
    cell[side].push(d)
    byKey.set(k, cell)
  }
  for (const d of draftOf(1)?.items ?? []) push('self', d)
  for (const d of draftOf(2)?.items ?? []) push('leader', d)

  const orderOf = new Map<string, number>()
  ;(plan.value?.planItems ?? []).forEach((p, i) => orderOf.set(p.itemName, i))

  const byItem = new Map<string, FillCatGroup[]>()
  for (const cell of byKey.values()) {
    const max = Math.max(cell.self.length, cell.leader.length)
    const rows: FillPairRow[] = []
    for (let i = 0; i < max; i++) {
      rows.push({ self: cell.self[i] ?? null, leader: cell.leader[i] ?? null })
    }
    const group: FillCatGroup = {
      category: cell.category,
      rows,
      hasSelf: cell.self.length > 0,
      hasLeader: cell.leader.length > 0,
    }
    const list = byItem.get(cell.itemName) ?? []
    list.push(group)
    byItem.set(cell.itemName, list)
  }
  return [...byItem.entries()]
    .map(([itemName, groups]) => ({
      itemName,
      orderId: orderOf.get(itemName) ?? 1e9,
      groups: groups.sort((a, b) => a.category - b.category),
    }))
    .sort((a, b) => (a.orderId - b.orderId) || a.itemName.localeCompare(b.itemName, 'zh-Hans-CN'))
    .map(({ itemName, groups }) => ({ itemName, groups }))
})

/* —— 合并生效节点 · PC 对比合并版式（2026-12-21 用户定） —— */

/** 合并生效对比行：本人稿/上级稿/终稿三端配对（同能力项同类别按序配对，多出的一端为 null） */
interface MergePairRow {
  self: IdpDetailRow | null
  leader: IdpDetailRow | null
  merged: IdpDetailRow | null
}
interface MergeCatGroup {
  category: number
  rows: MergePairRow[]
  hasSelf: boolean
  hasLeader: boolean
  hasMerged: boolean
}
interface MergeCompareBlock {
  itemName: string
  groups: MergeCatGroup[]
}

/**
 * 合并生效节点对比版式数据：能力项 → 721类别 → 字段行（对齐对比合并页）。
 * 三端来源：本人/上级草稿快照（drafts）+ 合并后的终稿明细（details，含 adopted=0 的不采用行）。
 * 同一（能力项, 类别）内三端各自按序配对（草稿与终稿行数可能不同，按 max 补齐 null）；
 * 能力项顺序跟随第一部分选定序；块内类别 在岗历练 → 他人辅导 → 课堂学习。
 */
const mergeCompareBlocks = computed<MergeCompareBlock[]>(() => {
  const draftOf = (role: 1 | 2) => plan.value?.drafts?.find(d => d.authorRole === role)
  const byKey = new Map<string, { itemName: string; category: number; self: IdpDetailRow[]; leader: IdpDetailRow[]; merged: IdpDetailRow[] }>()
  const push = (side: 'self' | 'leader' | 'merged', d: IdpDetailRow) => {
    const k = `${d.itemName}|${d.category}`
    const cell = byKey.get(k) ?? { itemName: d.itemName || '未命名', category: Number(d.category) || 1, self: [], leader: [], merged: [] }
    cell[side].push(d)
    byKey.set(k, cell)
  }
  for (const d of draftOf(1)?.items ?? []) push('self', d)
  for (const d of draftOf(2)?.items ?? []) push('leader', d)
  for (const d of plan.value?.details ?? []) push('merged', d)

  const orderOf = new Map<string, number>()
  ;(plan.value?.planItems ?? []).forEach((p, i) => orderOf.set(p.itemName, i))

  const byItem = new Map<string, MergeCatGroup[]>()
  for (const cell of byKey.values()) {
    const max = Math.max(cell.self.length, cell.leader.length, cell.merged.length)
    const rows: MergePairRow[] = []
    for (let i = 0; i < max; i++) {
      rows.push({
        self: cell.self[i] ?? null,
        leader: cell.leader[i] ?? null,
        merged: cell.merged[i] ?? null,
      })
    }
    const group: MergeCatGroup = {
      category: cell.category,
      rows,
      hasSelf: cell.self.length > 0,
      hasLeader: cell.leader.length > 0,
      hasMerged: cell.merged.length > 0,
    }
    const list = byItem.get(cell.itemName) ?? []
    list.push(group)
    byItem.set(cell.itemName, list)
  }
  return [...byItem.entries()]
    .map(([itemName, groups]) => ({
      itemName,
      orderId: orderOf.get(itemName) ?? 1e9,
      groups: groups.sort((a, b) => a.category - b.category),
    }))
    .sort((a, b) => (a.orderId - b.orderId) || a.itemName.localeCompare(b.itemName, 'zh-Hans-CN'))
    .map(({ itemName, groups }) => ({ itemName, groups }))
})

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
/* 就地编辑输入件：视觉弱化，贴近只读文本 */
.idp-nd-inline-input :deep(.el-textarea__inner),
.idp-nd-fill-cmp .col-cell :deep(.el-input__wrapper),
.idp-nd-fill-cmp .col-cell :deep(.el-date-editor .el-input__wrapper) {
  box-shadow: none;
  background: transparent;
}
.idp-nd-inline-owners :deep(.idp-owner-search-input .el-input__wrapper) {
  box-shadow: none;
  background: transparent;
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
