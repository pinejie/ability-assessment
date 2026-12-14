<template>
  <div class="idp-owner-search" :class="{ 'is-disabled': disabled }">
    <!-- 搜索框固定在最左，已选 tag 排在它后面（宿主布局负责把完成时间推到最右） -->
    <ResourceAutocomplete
      v-model="pickedId"
      class="idp-owner-search-input"
      :placeholder="placeholder"
      :disabled="disabled"
      reset-on-select
      @change="onPicked"
    />
    <el-tag
      v-for="person in model"
      :key="person.resourceId"
      closable
      size="small"
      @close="remove(person.resourceId)"
    >
      {{ person.name }}
    </el-tag>
  </div>
</template>

<script setup lang="ts">
/**
 * IDP 责任人多选（2026-12-11 需求）：交互对齐测评发起页的 360 测评人选择框。
 * 底层复用 ResourceAutocomplete（/search/resources，姓名+拼音、全公司在职），
 * 外层只管多选语义：选一人入 tag 列表可删，搜索框立即腾空继续搜下一个。
 *
 * 回显：v-model 只带 id+name，ResourceAutocomplete 自身会按 id 补姓名显示。
 */
import { ref, watch } from 'vue'
import ResourceAutocomplete from '@/components/ResourceAutocomplete.vue'

export interface IdpOwnerPicked {
  resourceId: number
  name: string
}

withDefaults(defineProps<{ placeholder?: string; disabled?: boolean }>(), {
  placeholder: '责任人（必填，姓名/拼音搜索）',
})

const model = defineModel<IdpOwnerPicked[]>({ required: true })

/** ResourceAutocomplete 的单选值；选中即入列，随后清空 */
const pickedId = ref<number | undefined>(undefined)

const onPicked = (id: number | undefined, res?: { id: number; lastname: string }) => {
  if (!id || !res) return
  if (model.value.some(p => p.resourceId === id)) {
    pickedId.value = undefined
    return
  }
  model.value = [...model.value, { resourceId: id, name: res.lastname }]
  pickedId.value = undefined
}

const remove = (id: number) => {
  model.value = model.value.filter(p => p.resourceId !== id)
}

/** 外部重置（如载入草稿）时确保单选框处于空态 */
watch(model, () => {
  if (pickedId.value !== undefined && !model.value.some(p => p.resourceId === pickedId.value)) {
    pickedId.value = undefined
  }
})
</script>

<style scoped>
.idp-owner-search {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}
/* 禁用态（合并页「不采用」行）：整体不可交互 */
.idp-owner-search.is-disabled {
  pointer-events: none;
  opacity: 0.55;
}
.idp-owner-search-input {
  width: 220px;
  flex: 0 0 auto;
}
</style>
