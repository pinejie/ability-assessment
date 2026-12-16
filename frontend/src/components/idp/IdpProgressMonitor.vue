<template>
  <div class="idp-progress">
    <!-- 图形进度条：发起 → 双方填写 → 合并生效 → 执行跟踪 → 计划结束 -->
    <ol class="idp-progress-track">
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
      <div class="idp-pg-drop" :class="status === 4 ? 'is-done' : 'is-current'" aria-hidden="true" />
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
              :class="`is-${p.state}`"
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
      <!-- tab：终稿（仅移动端合并生效）＝ 合并后的最终计划明细 -->
      <template v-else-if="ndTab === 'final'">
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
      <!-- tab2：该阶段的具体内容 -->
      <template v-else>
      <!-- 双方填写：固定本人/上级两列（没提交的一方给占位卡，布局不随提交人数变化） -->
      <template v-if="stageKey === 'fill'">
        <!-- 紧凑模式（移动端）：按 大类 → 能力项 分卡，卡内本人/上级两段对照 -->
        <template v-if="compact">
          <div v-for="block in fillCompactBlocks" :key="block.cat" class="idp-nd-cat">
            <h6 class="idp-nd-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h6>
            <div v-for="item in block.items" :key="item.itemName" class="idp-nd-merge-item">
              <p class="idp-nd-group-title">{{ item.itemName }}</p>
              <div class="idp-nd-merge-side is-my">
                <p class="idp-nd-merge-side-label">
                  本人填写（{{ mergeSlot(1)?.authorName ?? '本人' }}<template v-if="mergeSlot(1)"> · 提交于 {{ fmtTime(mergeSlot(1)!.submitTime) }}</template>）
                </p>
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
              <div class="idp-nd-merge-side is-leader">
                <p class="idp-nd-merge-side-label">
                  上级填写（{{ mergeSlot(2)?.authorName ?? '上级' }}<template v-if="mergeSlot(2)"> · 提交于 {{ fmtTime(mergeSlot(2)!.submitTime) }}</template>）
                </p>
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
            </div>
          </div>
        </template>
        <div v-else class="idp-nd-fill-grid">
          <!-- 顶部列头：本人/上级各占一列，没提交也保留列位 -->
          <div class="idp-nd-merge-col">
            <h5 class="idp-nd-merge-col-title">
              <template v-if="fillSlots[0].draft">
                本人「{{ fillSlots[0].draft!.authorName }}」
                <span class="idp-nd-draft-time">提交于 {{ fmtTime(fillSlots[0].draft!.submitTime) }}</span>
              </template>
              <template v-else>本人（尚未提交）</template>
            </h5>
          </div>
          <div class="idp-nd-merge-col">
            <h5 class="idp-nd-merge-col-title">
              <template v-if="fillSlots[1].draft">
                上级「{{ fillSlots[1].draft!.authorName }}」
                <span class="idp-nd-draft-time">提交于 {{ fmtTime(fillSlots[1].draft!.submitTime) }}</span>
              </template>
              <template v-else>上级（尚未提交）</template>
            </h5>
          </div>
          <!-- 全集对齐（fillAlignedBlocks）：大类 × 能力项固定全列，
               左右两格同能力项同行对齐，没填的显「没选择」 -->
          <template v-for="block in fillAlignedBlocks" :key="block.cat">
            <h6 class="idp-nd-cat-title idp-nd-cat-title-span">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h6>
            <template v-for="item in block.items" :key="item.itemName">
              <p class="idp-nd-group-title idp-nd-group-title-span">{{ item.itemName }}</p>
              <div class="idp-nd-merge-col idp-nd-merge-side is-my">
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
                <p v-else class="idp-nd-empty">没选择</p>
              </div>
              <div class="idp-nd-merge-col idp-nd-merge-side is-leader">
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
                <p v-else class="idp-nd-empty">没选择</p>
              </div>
            </template>
          </template>
          <template v-if="!fillAlignedBlocks.length">
            <div class="idp-nd-merge-col">
              <p class="idp-nd-empty">双方都还没提交草稿</p>
            </div>
            <div class="idp-nd-merge-col">
              <p class="idp-nd-empty">双方都还没提交草稿</p>
            </div>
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
        <div v-else class="idp-nd-merge-grid">
          <!-- 顶部列头：本人/上级/合并后各占一列（合并生效必有终稿，列头不需要占位态） -->
          <div class="idp-nd-merge-col">
            <h5 class="idp-nd-merge-col-title">
              <template v-if="mergeSlot(1)">本人「{{ mergeSlot(1)!.authorName }}」</template>
              <template v-else>本人</template>
            </h5>
          </div>
          <div class="idp-nd-merge-col">
            <h5 class="idp-nd-merge-col-title">
              <template v-if="mergeSlot(2)">上级「{{ mergeSlot(2)!.authorName }}」</template>
              <template v-else>上级</template>
            </h5>
          </div>
          <div class="idp-nd-merge-col idp-nd-merge-col-final">
            <h5 class="idp-nd-merge-col-title">合并后</h5>
          </div>
          <!-- 全集对齐（mergeAlignedBlocks）：大类 × 能力项固定全列，
               三格同能力项同行对齐，没填显「没选择」，没合并显「未合并」，不采用行显「不采用」 -->
          <template v-for="block in mergeAlignedBlocks" :key="block.cat">
            <h6 class="idp-nd-cat-title idp-nd-cat-title-span">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h6>
            <template v-for="item in block.items" :key="item.itemName">
              <p class="idp-nd-group-title idp-nd-group-title-span">{{ item.itemName }}</p>
              <div class="idp-nd-merge-col idp-nd-merge-side is-my">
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
                <p v-else class="idp-nd-empty">没选择</p>
              </div>
              <div class="idp-nd-merge-col idp-nd-merge-side is-leader">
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
                <p v-else class="idp-nd-empty">没选择</p>
              </div>
              <!-- 合并后：终稿全部行（不采用也列出，只标不采用），淡褐底=最终结果 -->
              <div class="idp-nd-merge-col idp-nd-merge-col-final">
                <template v-if="item.mergedRows.length">
                  <div v-for="(row, ri) in item.mergedRows" :key="ri"
                       class="idp-nd-rowcard" :class="{ 'is-dropped': row.adopted === 0 }">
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
            </template>
          </template>
        </div>
      </template>

      <!-- 执行跟踪：按复盘区间（二级节点）展示任务块状卡片，点区间小点同样落到这里 -->
      <template v-if="stageKey === 'track'">
        <template v-if="selectedReview">
          <div class="idp-nd-card">
            <h4 class="idp-nd-card-title">
              {{ selectedReview.periodNo === 0 ? '区间' : `区间${selectedReview.periodNo}` }}
              <span class="idp-nd-draft-time">{{ selectedReview.periodStart }} ~ {{ selectedReview.periodEnd }}</span>
              <span :class="periodCls(selectedReview)" class="idp-nd-track-state">{{ periodName(selectedReview) }}</span>
              <span class="idp-nd-draft-time">任务 {{ selectedReview.taskDone }}/{{ selectedReview.taskTotal }} 完成</span>
              <el-button
                v-if="selectedReview.canSelfReview"
                link type="primary"
                class="idp-nd-track-review-btn"
                @click="goReview(selectedReview)"
              >复盘</el-button>
            </h4>
            <!-- 任务卡片：与填报页发展计划行卡同款字段 -->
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

        <!-- ② 合并后的终稿：整份最终明细，行上带最终任务状态（归档后计划与结果合看） -->
        <template v-if="detailBlocks.length">
          <div v-for="block in detailBlocks" :key="block.cat" class="idp-nd-cat">
            <h6 class="idp-nd-cat-title">{{ CAT_NAMES[block.cat] }} ({{ block.cat }})</h6>
            <div v-for="item in block.items" :key="item.itemName" class="idp-nd-merge-item">
              <p class="idp-nd-group-title">{{ item.itemName }}</p>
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
        </template>

        <!-- ③ 各复盘节点的复盘情况：区间行点开就地展开该区间复盘内容（再点收起），不再跳节点 -->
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
                      <div v-for="c in respFills(expandedReview(p.periodNo)!, t)" :key="c.reviewId" class="idp-nd-track-fill is-resp">
                        <span class="idp-nd-track-fill-tag is-resp">责任人</span>
                        <span>{{ c.name }}</span>
                        <span v-if="c.comment">{{ c.comment }}</span>
                      </div>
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
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import type { IdpDetailRow, IdpLogRow, IdpOwnerRef, IdpPeriodReviews, IdpPeriodRow, IdpPlanDetail, IdpTrackTaskRow } from '@/types/idp'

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

/**
 * 双方填写节点的固定槽位：本人/上级各占一列，没提交的给占位卡。
 * 为什么固定两列：布局不能随提交人数变化，否则一人提交时另一列消失、对照感没了。
 */
const fillSlots = computed(() =>
  [1, 2].map((role) => ({ role, draft: draftCards.value.find((d) => d.authorRole === role) ?? null })),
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
 * PC 双方填写节点全集对齐：大类（A/B/C 全列，不随草稿有无缺块）× 能力项（第一部分
 * 选定序全集，草稿里多出的历史手填项追加在末尾防丢行）生成格子，双方各自取行，
 * 没填就是空数组——模板显「没选择」。同一能力项在左右两列同行对齐，方便横向对比。
 */
const fillAlignedBlocks = computed(() => {
  const myBlocks = mergeSlot(1)?.blocks ?? []
  const leaderBlocks = mergeSlot(2)?.blocks ?? []
  // 能力项全集：先第一部分选定序，草稿独有的（历史手填）追加防丢
  const orderOf = new Map<string, number>()
  ;(plan.value?.planItems ?? []).forEach((p, i) => orderOf.set(p.itemName, i))
  const names = [...new Set<string>([
    ...(plan.value?.planItems ?? []).map((p) => p.itemName),
    ...myBlocks.flatMap((b) => b.items.map((i) => i.itemName)),
    ...leaderBlocks.flatMap((b) => b.items.map((i) => i.itemName)),
  ])].sort((a, b) => (orderOf.get(a) ?? 1e9) - (orderOf.get(b) ?? 1e9))
  if (!names.length) return []
  // A/B/C 三块固定全列：某人某大类没填任何行，块内格子显「没选择」
  return (['A', 'B', 'C'] as const).map((cat) => ({
    cat,
    items: names.map((itemName) => ({
      itemName,
      myRows: myBlocks.find((b) => b.cat === cat)?.items.find((i) => i.itemName === itemName)?.rows ?? [],
      leaderRows: leaderBlocks.find((b) => b.cat === cat)?.items.find((i) => i.itemName === itemName)?.rows ?? [],
    })),
  }))
})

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
const goReview = (r: IdpPeriodReviews) => {
  const planId = props.plan?.id
  if (!planId) return
  router.push(`/idp/reviews/${planId}?periodId=${r.periodId}`)
}

/** 当前展示的区间复盘（来自 reviews prop，plan.periods 是区间时间轨的数据源） */
const selectedReview = computed<IdpPeriodReviews | null>(() => {
  const no = selectedPeriodNo.value ?? currentPeriod.value?.periodNo
  if (no == null) return null
  return props.reviews?.find((r) => r.periodNo === no) ?? null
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

/** 该任务的责任人评价内容（responsibleComments 按 reviewId 对号到评价人展示名） */
const respFills = (r: IdpPeriodReviews, t: IdpTrackTaskRow) => {
  const map = t.responsibleComments ?? {}
  return (r.responsibleReviews ?? [])
    .filter((h) => map[h.reviewId])
    .map((h) => ({ reviewId: h.reviewId, name: h.displayName ?? h.reviewerName, comment: map[h.reviewId] }))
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
  padding: 0 2px 2px;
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
</style>
