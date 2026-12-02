<template>
  <!--
    评价链路的统一返回条（2026-11-23 用户反馈）。

    填写态 / 回执态 / 我的测评报告 / 只读状态页原本各写一套返回：H5 回执是页脚整宽大按钮、
    报告页是标题栏里的「‹ 返回」、填写态是标题上方小字链接 —— 同一个人在同一条链路上
    要重新找三次出口。抽成一个组件后，位置（左上）、文案、点击反馈固定，
    PC 与 H5 同一套胶囊样式，只差字号和高度（2026-11-30 用户要求 PC 也跟移动端长一样）。

    文案一律「返回」（2026-11-30）：各页面原本自己写「返回我参与的测评」「下属报告」等，
    同一链路三种说法。唯一例外是下属报告页 —— 那里的返回落点与本人链路不同
    （回 ?tab=subs），不写出来人会以为自己回到自己的列表。

    点击行为由父组件决定：填写态要先补存一次草稿，其余直接跳转，所以这里只抛事件。
  -->
  <div class="pa-back-row" :class="{ 'is-pc': size === 'pc' }">
    <button type="button" class="pa-back" @click="emit('click')">
      <span class="pa-back-arrow">←</span>{{ label }}
    </button>
    <span v-if="hint" class="pa-back-hint">{{ hint }}</span>
  </div>
</template>

<script setup lang="ts">
interface Props {
  /** pc = 15px 蓝字胶囊（高 40px）；mobile = 14px 蓝字胶囊（高 44px）。样式同一套 */
  size?: 'pc' | 'mobile'
  label?: string
  /** 右侧灰字提示，如「已选的内容会自动保存」；不传则不占位 */
  hint?: string
}

withDefaults(defineProps<Props>(), {
  size: 'mobile',
  label: '返回',
  hint: '',
})

const emit = defineEmits<{ (e: 'click'): void }>()
</script>

<style scoped>
.pa-back-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

/*
  H5 给返回键一个容器（2026-11-30 用户反馈「不好找、不容易发现」）。
  原来是裸蓝字，没有边界、没有高度，跟正文文字长得一样，扫视时眼睛不会停。
  现在改成 44px 高、浅灰圆角底的胶囊：底负责「这是个控件」，蓝字负责「可点」。
  字色仍是 #1668dc（用户指定），压在 #f2f3f5 上对比度 4.67:1，过 WCAG AA。
  注意这个灰底很浅，以后调底色要重新量对比度 —— 余量只有 0.17。
*/
.pa-back {
  display: inline-flex;
  align-items: center;
  /* 负外边距把箭头推到与正文左缘齐平，胶囊自己向外扩，点击区仍是整块 44px */
  margin-left: -12px;
  padding: 0 12px;
  min-height: 44px;
  border: 0;
  border-radius: 8px;
  background: #f2f3f5;
  font-family: inherit;
  font-size: 14px;
  font-weight: 500;
  color: #1668dc;
  text-align: left;
  -webkit-tap-highlight-color: transparent;
}

/* 按下时把底压深一档，比整块变淡更像按到了实体 */
.pa-back:active {
  background: #e5e6eb;
}

.pa-back-arrow {
  margin-right: 4px;
  font-size: 18px;
  font-weight: 700;
  line-height: 1;
}

.pa-back-hint {
  flex: 0 0 auto;
  font-size: 11px;
  color: #a9aeb8;
}

/*
  PC：同一套胶囊，只是尺寸收一档（2026-11-30 用户要求「样式跟移动端一样、字体适当放大」）。
  鼠标场景不需要 44px 触摸区，40px 够点；字号从原来的 13px 灰字提到 15px 蓝字，
  原来那版是裸灰字，比移动端还弱，等于 PC 上根本没解决「不好找」。
  hover 只把底压深一档，跟移动端 :active 用同一个色，按下手感一致。
*/
.pa-back-row.is-pc .pa-back {
  margin-left: -12px;
  padding: 0 14px;
  min-height: 40px;
  border-radius: 8px;
  background: #f2f3f5;
  font-size: 15px;
  font-weight: 500;
  color: #1668dc;
}

.pa-back-row.is-pc .pa-back:hover {
  background: #e5e6eb;
  color: #1668dc;
}

.pa-back-row.is-pc .pa-back:active {
  background: #dcdfe6;
}

.pa-back-row.is-pc .pa-back-arrow {
  margin-right: 5px;
  font-size: 19px;
  font-weight: 700;
}

.pa-back-row.is-pc .pa-back-hint {
  font-size: 12px;
}
</style>
