<template>
  <div class="resource-autocomplete" ref="containerRef">
    <el-input
      v-model="searchKeyword"
      :placeholder="placeholder"
      :disabled="props.disabled"
      @focus="handleFocus"
      @click="handleFocus"
      @blur="handleBlur"
      @input="handleInput"
      @keydown="handleKeydown"
      @clear="handleClear"
      clearable
    >
      <template #prefix>
        <el-icon><User /></el-icon>
      </template>
    </el-input>

    <transition name="el-zoom-in-top">
      <div v-show="dropdownVisible" class="dropdown-list" ref="dropdownRef">
        <!-- 加载中 -->
        <div v-if="loading" class="dropdown-item loading">
          <el-icon class="is-loading"><Loading /></el-icon>
          <span>加载中...</span>
        </div>

        <!-- 无数据 -->
        <div v-else-if="displayList.length === 0" class="dropdown-item empty">
          <span>暂无数据</span>
        </div>

        <!-- 列表项 -->
        <template v-else>
          <div
            v-for="(item, index) in displayList"
            :key="item.id"
            class="dropdown-item"
            :class="{ 'is-active': index === activeIndex }"
            @mousedown.prevent="handleSelect(item)"
            @mouseenter="activeIndex = index"
          >
            <div class="item-content">
              <div class="item-name">{{ item.lastname }}</div>
              <div class="item-path">
                <span v-if="item.companyName">{{ item.companyName }}</span>
                <span v-if="item.companyName && item.departmentName"> / </span>
                <span v-if="item.departmentName">{{ item.departmentName }}</span>
              </div>
            </div>
          </div>
        </template>
      </div>
    </transition>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { User, Loading } from '@element-plus/icons-vue'
import request from '@/utils/request'

interface Resource {
  id: number
  lastname: string
  departmentid: number
  departmentName: string
  companyName: string
  jobtitle?: number
}

interface RecentResource extends Resource {
  selectedAt: number
}

interface Props {
  modelValue?: number
  placeholder?: string
  maxRecent?: number
  /** 选中后清空输入框，便于连续添加下一个人（默认保留人名，筛选框用） */
  resetOnSelect?: boolean
  /** 禁用态：输入框只读、下拉不展开 */
  disabled?: boolean
  /** 按当前维度授权范围裁剪候选（2026-12-17，IDP 发起计划培养对象用）——维度外的人搜不出来 */
  dimensionScoped?: boolean
}

const props = withDefaults(defineProps<Props>(), {
  modelValue: undefined,
  placeholder: '请选择或搜索人员',
  maxRecent: 5,
  resetOnSelect: false,
  dimensionScoped: false
})

const emit = defineEmits<{
  'update:modelValue': [value: number | undefined]
  'change': [value: number | undefined, data: Resource | undefined]
}>()

// 状态
const searchKeyword = ref('')
const dropdownVisible = ref(false)
const loading = ref(false)
const searchResults = ref<Resource[]>([])
const recentResources = ref<RecentResource[]>([])
const activeIndex = ref(-1)
const containerRef = ref<HTMLElement>()
const dropdownRef = ref<HTMLElement>()

// 搜索防抖
let searchTimer: ReturnType<typeof setTimeout> | undefined = undefined

// localStorage key
const STORAGE_KEY = 'recent_persons'

// 显示列表（优先显示搜索结果，否则显示最近记录）
const displayList = computed(() => {
  if (searchKeyword.value.trim()) {
    return searchResults.value
  }
  return recentResources.value
})

// 加载最近记录
const loadRecentResources = () => {
  try {
    const stored = localStorage.getItem(STORAGE_KEY)
    if (stored) {
      recentResources.value = JSON.parse(stored)
    }
  } catch (e) {
    console.error('加载最近记录失败:', e)
    recentResources.value = []
  }
}

// 保存到最近记录
const saveToRecent = (resource: Resource) => {
  const now = Date.now()
  const existing = recentResources.value.filter(r => r.id !== resource.id)
  const newRecent: RecentResource = {
    ...resource,
    selectedAt: now
  }
  const updated = [newRecent, ...existing].slice(0, props.maxRecent)
  recentResources.value = updated

  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(updated))
  } catch (e) {
    console.error('保存最近记录失败:', e)
  }
}

// 搜索人员
const searchResources = async (keyword: string) => {
  if (!keyword.trim()) {
    searchResults.value = []
    return
  }

  loading.value = true
  try {
    // dimensionScoped：按当前维度授权范围裁剪候选（IDP 发起计划的培养对象用）
    const scoped = props.dimensionScoped ? '&dimensionScoped=true' : ''
    const results = await request.get(`/search/resources?keyword=${encodeURIComponent(keyword)}&pageSize=5${scoped}`)
    searchResults.value = results.list || []
  } catch (error) {
    console.error('搜索人员失败:', error)
    searchResults.value = []
  } finally {
    loading.value = false
  }
}

// 展开下拉。选中人员后组件自己关闭了下拉，但输入框始终持有焦点，
// 浏览器不会再补发 focus 事件；只监听 focus 会导致「选完一个人后再点输入框没反应」。
const openDropdown = () => {
  dropdownVisible.value = true
  activeIndex.value = -1
}

// 获取焦点 / 点击输入框
const handleFocus = () => {
  if (props.disabled) return
  openDropdown()
  const keyword = searchKeyword.value.trim()
  if (keyword) {
    searchResources(keyword)
  }
}

const handleBlur = () => {
  dropdownVisible.value = false
}

// 输入处理（防抖）
const handleInput = () => {
  clearTimeout(searchTimer)
  const keyword = searchKeyword.value.trim()

  if (!keyword) {
    searchResults.value = []
    // 清空关键字时保留下拉：最近记录还要能点选
    openDropdown()
    return
  }

  // 抖动期间先把下拉打开，否则结果回来了也看不见
  openDropdown()
  searchTimer = setTimeout(() => {
    searchResources(keyword)
  }, 300)
}

// 键盘导航
const handleKeydown = (e: KeyboardEvent) => {
  if (!dropdownVisible.value) return

  switch (e.key) {
    case 'ArrowDown':
      e.preventDefault()
      activeIndex.value = Math.min(activeIndex.value + 1, displayList.value.length - 1)
      scrollToActiveItem()
      break
    case 'ArrowUp':
      e.preventDefault()
      activeIndex.value = Math.max(activeIndex.value - 1, 0)
      scrollToActiveItem()
      break
    case 'Enter':
      e.preventDefault()
      if (activeIndex.value >= 0 && activeIndex.value < displayList.value.length) {
        handleSelect(displayList.value[activeIndex.value])
      }
      break
    case 'Escape':
      dropdownVisible.value = false
      break
  }
}

// 滚动到激活项
const scrollToActiveItem = () => {
  if (!dropdownRef.value || activeIndex.value < 0) return
  const items = dropdownRef.value.querySelectorAll('.dropdown-item')
  const activeItem = items[activeIndex.value] as HTMLElement
  if (activeItem) {
    activeItem.scrollIntoView({ block: 'nearest' })
  }
}

// 选择人员
const handleSelect = async (resource: Resource) => {
  searchKeyword.value = resource.lastname
  dropdownVisible.value = false

  // 检查数据完整性（从 localStorage 加载的旧数据可能缺少 jobtitle 字段）
  let selectedResource = resource
  if (!resource.jobtitle && resource.jobtitle !== 0) {
    // 重新搜索获取完整数据
    try {
      const results = await request.get(`/search/resources?keyword=${encodeURIComponent(resource.lastname)}&pageSize=50`)
      const fullResource = (results.list || []).find((r: Resource) => r.id === resource.id)
      if (fullResource) {
        selectedResource = fullResource
      }
    } catch (error) {
      console.error('重新搜索人员信息失败:', error)
    }
  }

  saveToRecent(selectedResource)
  emit('update:modelValue', selectedResource.id)
  emit('change', selectedResource.id, selectedResource)

  // 连续添加场景：选完立刻腾空输入框，光标还在框里，直接打下一个名字即可。
  // 必须放在 emit 之后——父组件可能把 modelValue 复位成 undefined，watch 会再清一次，无害。
  if (props.resetOnSelect) {
    searchKeyword.value = ''
  }
}

// 清空搜索框：通知父组件取消选择
const handleClear = () => {
  searchResults.value = []
  emit('update:modelValue', undefined)
  openDropdown()
}

// 监听 modelValue 变化，更新显示
watch(
  () => props.modelValue,
  async (newVal) => {
    if (!newVal) {
      searchKeyword.value = ''
      return
    }
    // 尝试从最近记录中找到对应的人员
    const recent = recentResources.value.find(r => r.id === newVal)
    if (recent) {
      searchKeyword.value = recent.lastname
    } else {
      // 如果不在最近记录中，通过 API 查询
      try {
        const results = await request.get(`/resources/${newVal}`)
        if (results && results.lastname) {
          searchKeyword.value = results.lastname
        }
      } catch (error) {
        console.error('查询人员信息失败:', error)
      }
    }
  },
  { immediate: true }
)

onMounted(() => {
  loadRecentResources()
})

onUnmounted(() => {
  clearTimeout(searchTimer)
})
</script>

<style scoped>
.resource-autocomplete {
  position: relative;
  width: 100%;
}

.dropdown-list {
  position: absolute;
  top: 100%;
  left: 0;
  right: 0;
  margin-top: 4px;
  background: var(--color-card);
  border: 1px solid #e4e7ed;
  border-radius: 4px;
  box-shadow: 0 2px 12px 0 rgba(0, 0, 0, 0.1);
  max-height: 300px;
  overflow-y: auto;
  z-index: 2000;
}

.dropdown-item {
  padding: 10px 12px;
  cursor: pointer;
  transition: background-color 0.2s;
  border-bottom: 1px solid #f0f0f0;
}

.dropdown-item:last-child {
  border-bottom: none;
}

.dropdown-item:hover,
.dropdown-item.is-active {
  background-color: var(--color-bg);
}

.dropdown-item.loading,
.dropdown-item.empty {
  color: #909399;
  font-size: 14px;
  text-align: center;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
}

.item-content {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.item-name {
  font-size: 14px;
  color: #303133;
  font-weight: 500;
}

.item-path {
  font-size: 12px;
  color: #909399;
}
</style>
