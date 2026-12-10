<template>
  <div class="idp-owner-select">
    <div class="idp-os-tags">
      <el-tag
        v-for="person in selectedPeople"
        :key="person.resourceId"
        closable
        size="small"
        @close="remove(person.resourceId)"
      >
        {{ person.name }}
      </el-tag>
      <span v-if="!selectedPeople.length" class="idp-os-empty">尚未选择责任人</span>
    </div>
    <div class="idp-os-input">
      <el-input
        v-model="keyword"
        :placeholder="placeholder"
        size="small"
        clearable
        @input="search"
      >
        <template #prefix>
          <el-icon><User /></el-icon>
        </template>
      </el-input>
      <div v-if="dropdownVisible" class="idp-os-dropdown">
        <div v-if="loading" class="idp-os-item">加载中...</div>
        <div v-else-if="!results.length" class="idp-os-item is-empty">暂无匹配人员</div>
        <div
          v-else
          v-for="c in results"
          :key="c.resourceId"
          class="idp-os-item"
          @mousedown.prevent="pick(c)"
        >
          <span class="idp-os-name">{{ c.name }}</span>
          <span class="idp-os-path">
            <template v-if="c.departmentName">{{ c.departmentName }}</template>
            <template v-if="c.departmentName && c.postName"> / </template>
            <template v-if="c.postName">{{ c.postName }}</template>
          </span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 责任人多选（04 文档 §四 OwnerSelect）：数据源 = 接口 17 candidates。
 *
 * 宿主 ResourceAutocomplete 是单选（modelValue: number），多选封在这里——
 * 已选人显示为 tag，可移除；搜索防抖后走 /idp/options/candidates。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { User } from '@element-plus/icons-vue'
import { listIdpCandidates } from '@/api/idp'
import type { IdpCandidateRow } from '@/types/idp'

export interface IdpOwnerPicked {
  resourceId: number
  name: string
}

defineProps<{ placeholder?: string }>()

const model = defineModel<IdpOwnerPicked[]>({ required: true })

const keyword = ref('')
const loading = ref(false)
const results = ref<IdpCandidateRow[]>([])
const dropdownVisible = ref(false)
let timer: ReturnType<typeof setTimeout> | null = null

/** 已选人缓存：把 model 里的 id 补上姓名（回显编辑场景 candidates 不含历史选中） */
const selectedPeople = ref<IdpOwnerPicked[]>([])

const search = () => {
  if (timer) clearTimeout(timer)
  timer = setTimeout(async () => {
    const kw = keyword.value.trim()
    if (!kw) {
      results.value = []
      dropdownVisible.value = false
      return
    }
    loading.value = true
    dropdownVisible.value = true
    try {
      const all = await listIdpCandidates()
      results.value = all
        .filter(c => c.name.includes(kw))
        .slice(0, 20)
    } finally {
      loading.value = false
    }
  }, 250)
}

const pick = (c: IdpCandidateRow) => {
  if (model.value.some(p => p.resourceId === c.resourceId)) {
    dropdownVisible.value = false
    keyword.value = ''
    return
  }
  const picked = { resourceId: c.resourceId, name: c.name }
  model.value = [...model.value, picked]
  selectedPeople.value = [...selectedPeople.value, picked]
  dropdownVisible.value = false
  keyword.value = ''
}

const remove = (id: number) => {
  model.value = model.value.filter(p => p.resourceId !== id)
  selectedPeople.value = selectedPeople.value.filter(p => p.resourceId !== id)
}

/** 编辑回显：model 外部变化（如载入草稿）时同步显示名 */
const syncFromModel = () => {
  for (const p of model.value) {
    if (!selectedPeople.value.some(s => s.resourceId === p.resourceId)) {
      selectedPeople.value = [...selectedPeople.value, p]
    }
  }
  selectedPeople.value = selectedPeople.value.filter(s =>
    model.value.some(m => m.resourceId === s.resourceId),
  )
}

const hide = (e: MouseEvent) => {
  if (!(e.target as HTMLElement).closest('.idp-owner-select')) {
    dropdownVisible.value = false
  }
}

onMounted(() => {
  document.addEventListener('mousedown', hide)
  syncFromModel()
})
onBeforeUnmount(() => document.removeEventListener('mousedown', hide))

defineExpose({ syncFromModel })
</script>

<style scoped>
.idp-owner-select {
  position: relative;
}
.idp-os-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 6px;
  min-height: 24px;
}
.idp-os-empty {
  font-size: 12px;
  color: var(--color-text-muted, #86909c);
  line-height: 24px;
}
.idp-os-dropdown {
  position: absolute;
  z-index: 20;
  top: 100%;
  left: 0;
  right: 0;
  margin-top: 4px;
  max-height: 220px;
  overflow: auto;
  background: #fff;
  border: 1px solid var(--color-border, #e5e6eb);
  border-radius: 6px;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.08);
}
.idp-os-item {
  padding: 8px 12px;
  font-size: 13px;
  cursor: pointer;
  display: flex;
  justify-content: space-between;
  gap: 12px;
}
.idp-os-item:hover {
  background: var(--color-primary-light, #eff4ff);
}
.idp-os-item.is-empty {
  color: var(--color-text-muted, #86909c);
  cursor: default;
}
.idp-os-name {
  font-weight: 500;
}
.idp-os-path {
  color: var(--color-text-muted, #86909c);
  font-size: 12px;
}
</style>
