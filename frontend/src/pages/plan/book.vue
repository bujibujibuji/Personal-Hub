<script setup>
import { computed, ref } from 'vue'
import { onLoad, onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import {
  getBook, listNodes, listTrash, emptyTrash,
  createPlan, updatePlan, movePlan, deletePlan, restorePlan, purgePlan,
} from '../../api/plans'
import { sessionReady, requireAuth } from '../../store/session'
import { formatDate } from '../../utils/format'

const STATUS_CYCLE = { TODO: 'DOING', DOING: 'DONE', DONE: 'TODO' }
const STATUS_LABELS = { TODO: '待开始', DOING: '进行中', DONE: '已完成' }

const bookId = ref(null)
const book = ref(null)
const nodes = ref([])
const trash = ref([])
const showTrash = ref(false)
const showDone = ref(false)
const collapsed = ref([])
const keyword = ref('')
const loading = ref(false)
const error = ref('')

// 行内添加：'root' 表示顶层，其他值为父节点 id
const addingUnder = ref(null)
const newNodeTitle = ref('')
// 行内重命名
const editingId = ref(null)
const editingTitle = ref('')

function todayString() {
  const now = new Date()
  const pad = (value) => String(value).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`
}

onLoad((query) => {
  bookId.value = query && query.id ? Number(query.id) : null
})

onShow(async () => {
  await sessionReady()
  if (!requireAuth() || !bookId.value) return
  await loadAll()
})

onPullDownRefresh(async () => {
  try {
    await loadAll()
  } finally {
    uni.stopPullDownRefresh()
  }
})

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    const [bookData, nodeData] = await Promise.all([getBook(bookId.value), listNodes(bookId.value)])
    book.value = bookData
    nodes.value = Array.isArray(nodeData) ? nodeData : []
    if (showTrash.value) trash.value = await loadTrash()
  } catch (cause) {
    error.value = cause.message
  } finally {
    loading.value = false
  }
}

async function loadTrash() {
  try {
    const data = await listTrash(bookId.value)
    trash.value = Array.isArray(data) ? data : []
  } catch (cause) {
    error.value = cause.message
  }
  return trash.value
}

// ---------- 组树 ----------
const childrenMap = computed(() => {
  const map = new Map()
  for (const node of nodes.value) {
    const key = node.parentId || 0
    if (!map.has(key)) map.set(key, [])
    map.get(key).push(node)
  }
  for (const list of map.values()) {
    list.sort((a, b) => a.sortOrder - b.sortOrder || a.id - b.id)
  }
  return map
})

function childrenOf(id) {
  return childrenMap.value.get(id || 0) || []
}

function hasChildren(node) {
  return childrenOf(node.id).length > 0
}

/** 子树里还有进行中的节点吗？决定已完成的父节点是否留在时间流里。 */
function subtreeHasActive(id) {
  return childrenOf(id).some((child) => child.status !== 'DONE' || subtreeHasActive(child.id))
}

const isSearching = computed(() => keyword.value.trim().length > 0)

/** 正常模式的时间流行：已完成的叶子沉到“已完成”折叠区，其余按树展开。 */
const treeRows = computed(() => {
  const rows = []
  const visit = (list, depth) => {
    for (const node of list) {
      const done = node.status === 'DONE'
      if (!done || subtreeHasActive(node.id)) {
        rows.push({ type: 'node', node, depth })
        if (!collapsed.value.includes(node.id)) visit(childrenOf(node.id), depth + 1)
        if (addingUnder.value === node.id) rows.push({ type: 'input', depth: depth + 1 })
      }
    }
  }
  visit(childrenOf(null), 0)
  if (addingUnder.value === 'root') rows.push({ type: 'input', depth: 0 })
  return rows
})

/** 搜索模式：命中节点 + 它们的祖先，按树的顺序展开显示。 */
const searchRows = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  const hit = (node) =>
    node.title.toLowerCase().includes(q) || String(node.note || '').toLowerCase().includes(q)
  const wanted = new Set()
  const mark = (node) => {
    if (wanted.has(node.id)) return
    wanted.add(node.id)
    if (node.parentId) {
      const parent = nodes.value.find((n) => n.id === node.parentId)
      if (parent) mark(parent)
    }
  }
  const rows = []
  const visit = (list, depth) => {
    for (const node of list) {
      if (hit(node)) mark(node)
      if (wanted.has(node.id)) rows.push({ type: 'node', node, depth })
      visit(childrenOf(node.id), depth + 1)
    }
  }
  visit(childrenOf(null), 0)
  return rows
})

const rows = computed(() => (isSearching.value ? searchRows.value : treeRows.value))

/** 已完成的叶子节点：折叠区列表，按完成时间倒序。 */
const doneRows = computed(() =>
  nodes.value
    .filter((node) => node.status === 'DONE' && !subtreeHasActive(node.id))
    .sort((a, b) => String(b.completedAt || '').localeCompare(String(a.completedAt || '')))
)

function isOverdue(node) {
  return Boolean(node.dueDate && node.status !== 'DONE' && node.dueDate < todayString())
}

function dueLabel(node) {
  return `逾期 · 截止 ${formatDate(node.dueDate)}`
}

// ---------- 折叠 / 状态 ----------
function toggleCollapse(id) {
  const index = collapsed.value.indexOf(id)
  if (index >= 0) collapsed.value.splice(index, 1)
  else collapsed.value.push(id)
}

async function setStatus(node, status) {
  if (node.status === status) return
  try {
    const updated = await updatePlan(node.id, { status })
    replaceNode(updated)
  } catch (cause) {
    uni.showToast({ title: cause.message, icon: 'none' })
  }
}

function tapDot(node) {
  setStatus(node, STATUS_CYCLE[node.status] || 'TODO')
}

function replaceNode(updated) {
  const index = nodes.value.findIndex((n) => n.id === updated.id)
  if (index >= 0) nodes.value.splice(index, 1, updated)
}

// ---------- 行内添加 ----------
function startAdd(target) {
  keyword.value = ''
  // 目标若是被折叠进“已完成”区的叶子，改挂到它最近一个还在时间流里的祖先下
  if (target && target !== 'root') {
    let node = nodes.value.find((n) => n.id === target)
    while (node && node.status === 'DONE' && !subtreeHasActive(node.id)) {
      node = node.parentId ? nodes.value.find((n) => n.id === node.parentId) : null
    }
    target = node ? node.id : 'root'
  }
  addingUnder.value = target
  newNodeTitle.value = ''
}

function cancelAdd() {
  addingUnder.value = null
  newNodeTitle.value = ''
}

async function confirmAdd() {
  const title = newNodeTitle.value.trim()
  if (!title) {
    uni.showToast({ title: '先写个标题吧', icon: 'none' })
    return
  }
  try {
    await createPlan({
      bookId: bookId.value,
      parentId: addingUnder.value === 'root' ? null : addingUnder.value,
      title,
    })
    newNodeTitle.value = ''
    const nodesData = await listNodes(bookId.value)
    nodes.value = Array.isArray(nodesData) ? nodesData : []
  } catch (cause) {
    uni.showToast({ title: cause.message, icon: 'none' })
  }
}

// ---------- 行内重命名 ----------
function startRename(node) {
  editingId.value = node.id
  editingTitle.value = node.title
}

async function confirmRename() {
  const node = nodes.value.find((n) => n.id === editingId.value)
  const title = editingTitle.value.trim()
  editingId.value = null
  if (!node || !title || title === node.title) return
  try {
    const updated = await updatePlan(node.id, { title })
    replaceNode(updated)
  } catch (cause) {
    uni.showToast({ title: cause.message, icon: 'none' })
  }
}

// ---------- 节点操作菜单 ----------
function openActions(node) {
  uni.showActionSheet({
    itemList: ['添加同级', '上移', '下移', '改状态', '重命名', '删除'],
    success: (result) => {
      if (result.tapIndex === 0) startAdd(node.parentId || 'root')
      if (result.tapIndex === 1) doMove(node, 'up')
      if (result.tapIndex === 2) doMove(node, 'down')
      if (result.tapIndex === 3) chooseStatus(node)
      if (result.tapIndex === 4) startRename(node)
      if (result.tapIndex === 5) confirmRemove(node)
    },
  })
}

function chooseStatus(node) {
  uni.showActionSheet({
    itemList: [STATUS_LABELS.TODO, STATUS_LABELS.DOING, STATUS_LABELS.DONE],
    success: (result) => {
      const status = ['TODO', 'DOING', 'DONE'][result.tapIndex]
      if (status) setStatus(node, status)
    },
  })
}

async function doMove(node, direction) {
  try {
    await movePlan(node.id, direction)
    const nodesData = await listNodes(bookId.value)
    nodes.value = Array.isArray(nodesData) ? nodesData : []
  } catch (cause) {
    uni.showToast({ title: cause.message, icon: 'none' })
  }
}

function confirmRemove(node) {
  uni.showModal({
    title: '删除节点',
    content: `「${node.title || '未命名'}」和它下面的子计划会移入回收站，可在 30 天内恢复。`,
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await deletePlan(node.id)
        uni.showToast({ title: '已移入回收站', icon: 'none' })
        await loadAll()
      } catch (cause) {
        uni.showToast({ title: cause.message, icon: 'none' })
      }
    },
  })
}

// ---------- 回收站 ----------
function toggleTrash() {
  showTrash.value = !showTrash.value
  if (showTrash.value) loadTrash()
}

function confirmRestore(item) {
  restorePlan(item.id)
    .then(() => {
      uni.showToast({ title: '已恢复', icon: 'success' })
      return loadAll()
    })
    .catch((cause) => uni.showToast({ title: cause.message, icon: 'none' }))
}

function confirmPurge(item) {
  uni.showModal({
    title: '彻底删除',
    content: `「${item.title || '未命名'}」${item.subtreeCount > 1 ? `及它下面的 ${item.subtreeCount - 1} 项` : ''}会被永久删除，无法恢复。`,
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await purgePlan(item.id)
        await loadAll()
      } catch (cause) {
        uni.showToast({ title: cause.message, icon: 'none' })
      }
    },
  })
}

function confirmEmptyTrash() {
  uni.showModal({
    title: '清空回收站',
    content: '回收站里的所有节点会被永久删除，无法恢复。',
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await emptyTrash(bookId.value)
        await loadAll()
      } catch (cause) {
        uni.showToast({ title: cause.message, icon: 'none' })
      }
    },
  })
}

// ---------- 导航 ----------
function openNode(node) {
  uni.navigateTo({ url: `/pages/plan/plan?id=${node.id}` })
}

function goBack() {
  const pages = getCurrentPages()
  if (pages.length > 1) uni.navigateBack()
  else uni.switchTab({ url: '/pages/plan/plans' })
}
</script>

<template>
  <view class="book-page">
    <view v-if="loading && !nodes.length" class="book-empty"><text>正在加载…</text></view>

    <template v-else>
      <!-- 概览 -->
      <view class="book-head">
        <view class="book-head-top">
          <text class="eyebrow">PLAN BOARD</text>
          <text class="back-link" @click="goBack">‹ 计划本</text>
        </view>
        <text class="book-title">{{ book?.title || '计划本' }}</text>
        <text class="book-stats">
          本周完成 {{ book?.weekCompleted || 0 }} 项 · 连续打卡 {{ book?.streakDays || 0 }} 天 · 累计专注 {{ book?.focusMinutes || 0 }} 分钟
        </text>
        <view class="head-actions">
          <view class="head-button primary" @click="startAdd('root')"><text>＋ 新计划</text></view>
          <view class="head-button" @click="toggleTrash"><text>{{ showTrash ? '收起回收站' : '回收站' }}</text></view>
        </view>
      </view>

      <!-- 搜索 -->
      <view class="search-box">
        <input v-model="keyword" class="search-input" :maxlength="100" placeholder="搜索标题或详细计划" placeholder-class="search-placeholder">
        <text v-if="keyword" class="search-clear" @click="keyword = ''">✕</text>
      </view>

      <text v-if="error" class="book-error">{{ error }} · 点击重试</text>

      <!-- 时间流树 -->
      <view v-if="isSearching && !rows.length" class="book-empty"><text>没有匹配的节点</text></view>
      <view v-else class="tree">
        <view
          v-for="(row, index) in rows"
          :key="row.type === 'input' ? `add-${index}` : row.node.id"
          class="tree-row"
        >
          <view v-if="row.depth" class="row-guides">
            <view v-for="g in row.depth" :key="g" class="guide" />
          </view>
          <view v-if="row.type === 'node'" class="row-content">
            <view class="dot" :class="row.node.status.toLowerCase()" @click="tapDot(row.node)" />
            <template v-if="editingId === row.node.id">
              <input
                v-model="editingTitle"
                class="rename-input"
                :focus="true"
                :maxlength="255"
                :placeholder="row.node.title"
                placeholder-class="input-placeholder"
                @confirm="confirmRename"
              >
              <text class="mini-button" @click="confirmRename">✓</text>
              <text class="mini-button ghost" @click="editingId = null">✕</text>
            </template>
            <template v-else>
              <text
                class="row-title"
                :class="{ done: row.node.status === 'DONE' }"
                @click="openNode(row.node)"
              >{{ row.node.title || '未命名' }}</text>
              <text v-if="row.node.checklistTotal" class="row-badge" :class="{ ok: row.node.checklistDone >= row.node.checklistTotal }">
                ☑ {{ row.node.checklistDone }}/{{ row.node.checklistTotal }}
              </text>
              <text v-if="row.node.focusCount" class="row-badge focus">🍅{{ row.node.focusCount }}</text>
              <text v-if="isOverdue(row.node)" class="row-badge overdue">{{ dueLabel(row.node) }}</text>
              <view class="row-tools">
                <text v-if="hasChildren(row.node)" class="tool" @click="toggleCollapse(row.node.id)">
                  {{ collapsed.includes(row.node.id) ? '▸' : '▾' }}
                </text>
                <text class="tool" @click="startAdd(row.node.id)">＋</text>
                <text class="tool" @click="openActions(row.node)">⋯</text>
              </view>
            </template>
          </view>

          <view v-else class="row-content add-content">
            <input
              v-model="newNodeTitle"
              class="add-input"
              :focus="true"
              :maxlength="255"
              confirm-hold
              placeholder="输入计划标题，回车可连续添加"
              placeholder-class="input-placeholder"
              @confirm="confirmAdd"
            >
            <text class="mini-button" @click="confirmAdd">添加</text>
            <text class="mini-button ghost" @click="cancelAdd">取消</text>
          </view>
        </view>
      </view>

      <text v-if="!isSearching" class="tree-hint">点标题进详情 · 点圆点切状态 · 点 ＋ 加子计划</text>

      <!-- 已完成折叠区 -->
      <view v-if="!isSearching && doneRows.length" class="done-section">
        <view class="done-head" @click="showDone = !showDone">
          <text class="done-title">✓ 已完成（{{ doneRows.length }}）</text>
          <text class="done-arrow">{{ showDone ? '▾' : '▸' }}</text>
        </view>
        <view v-if="showDone" class="done-list">
          <view v-for="node in doneRows" :key="node.id" class="done-row" @click="openNode(node)">
            <text class="done-name">{{ node.title || '未命名' }}</text>
            <text class="done-date">{{ node.completedAt ? formatDate(node.completedAt) + ' 完成' : '' }}</text>
          </view>
        </view>
      </view>

      <!-- 回收站 -->
      <view v-if="showTrash" class="trash-section">
        <view class="trash-head">
          <text class="trash-title">回收站（{{ trash.length }}）</text>
          <text v-if="trash.length" class="trash-clear" @click="confirmEmptyTrash">清空</text>
        </view>
        <view v-if="!trash.length" class="trash-hint">回收站是空的。删除的节点会在这里保留 30 天。</view>
        <view v-for="item in trash" :key="item.id" class="trash-row">
          <view class="trash-info">
            <text class="trash-name">{{ item.title || '未命名' }}</text>
            <text class="trash-meta">
              {{ formatDate(item.deletedAt) }} 删除<template v-if="item.subtreeCount > 1"> · 含 {{ item.subtreeCount }} 项</template>
            </text>
          </view>
          <text class="mini-button" @click="confirmRestore(item)">恢复</text>
          <text class="mini-button danger" @click="confirmPurge(item)">彻底删除</text>
        </view>
      </view>
    </template>
  </view>
</template>

<style scoped>
.book-page {
  padding: 24rpx 32rpx 80rpx;
}

.book-empty {
  background: #ffffff;
  border: 1px dashed #d8e2dc;
  border-radius: 24rpx;
  padding: 80rpx 32rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12rpx;
  color: #858f8b;
  font-size: 26rpx;
}

.book-head {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 28rpx 32rpx;
  display: flex;
  flex-direction: column;
  gap: 12rpx;
  margin-bottom: 20rpx;
}

.book-head-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.eyebrow {
  font-size: 20rpx;
  letter-spacing: 4rpx;
  color: #69a083;
}

.back-link {
  font-size: 24rpx;
  color: #5a7565;
}

.book-title {
  font-size: 40rpx;
  font-weight: 700;
  color: #252b30;
}

.book-stats {
  font-size: 22rpx;
  color: #5a7565;
}

.head-actions {
  display: flex;
  gap: 16rpx;
  margin-top: 6rpx;
}

.head-button {
  padding: 14rpx 26rpx;
  border-radius: 14rpx;
  background: #f4f7f4;
  color: #5a7565;
  font-size: 24rpx;
}

.head-button.primary {
  background: #21594d;
  color: #ffffff;
  font-weight: 600;
}

.search-box {
  display: flex;
  align-items: center;
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 16rpx;
  padding: 0 24rpx;
  height: 76rpx;
  margin-bottom: 20rpx;
}

.search-input {
  flex: 1;
  font-size: 26rpx;
  color: #252b30;
}

.search-placeholder {
  color: #aebbb4;
}

.search-clear {
  color: #8da29a;
  font-size: 26rpx;
  padding: 0 8rpx;
}

.book-error {
  display: block;
  font-size: 24rpx;
  color: #b04a3e;
  background: #faeee9;
  border-radius: 12rpx;
  padding: 16rpx 20rpx;
  margin-bottom: 16rpx;
}

.tree {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 16rpx 12rpx;
}

.tree-row {
  display: flex;
  align-items: stretch;
}

.row-guides {
  display: flex;
  flex: none;
}

.guide {
  width: 40rpx;
  border-left: 1px dashed #d8e2dc;
}

.row-content {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 10rpx;
  padding: 14rpx 12rpx;
  border-radius: 14rpx;
}

.dot {
  flex: none;
  width: 20rpx;
  height: 20rpx;
  border-radius: 50%;
  background: #c5cfca;
}

.dot.doing {
  background: #3b82c4;
}

.dot.done {
  background: #4d906e;
}

.row-title {
  font-size: 28rpx;
  color: #252b30;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-title.done {
  color: #9aa3a0;
  text-decoration: line-through;
}

.row-badge {
  flex: none;
  font-size: 20rpx;
  color: #5a7565;
  background: #f4f7f4;
  border-radius: 999rpx;
  padding: 4rpx 14rpx;
}

.row-badge.ok {
  color: #4d906e;
  background: #eaf3ed;
}

.row-badge.focus {
  color: #b06a3e;
  background: #f9f1e9;
}

.row-badge.overdue {
  color: #b04a3e;
  background: #faeee9;
}

.row-tools {
  flex: none;
  display: flex;
  gap: 6rpx;
  margin-left: auto;
}

.tool {
  min-width: 52rpx;
  height: 52rpx;
  border-radius: 12rpx;
  background: #f4f7f4;
  color: #5a7565;
  font-size: 24rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.rename-input {
  flex: 1;
  min-width: 0;
  height: 64rpx;
  padding: 0 16rpx;
  border: 1px solid #e8ece9;
  border-radius: 12rpx;
  background: #fbfcfb;
  font-size: 26rpx;
  color: #252b30;
}

.add-content {
  gap: 12rpx;
}

.add-input {
  flex: 1;
  min-width: 0;
  height: 64rpx;
  padding: 0 16rpx;
  border: 1px solid #cfe3d6;
  border-radius: 12rpx;
  background: #f7fbf8;
  font-size: 26rpx;
  color: #252b30;
}

.input-placeholder {
  color: #aebbb4;
}

.mini-button {
  flex: none;
  font-size: 22rpx;
  color: #ffffff;
  background: #21594d;
  border-radius: 999rpx;
  padding: 8rpx 20rpx;
}

.mini-button.ghost {
  color: #5a7565;
  background: #f4f7f4;
}

.mini-button.danger {
  color: #b04a3e;
  background: #faeee9;
}

.tree-hint {
  display: block;
  margin-top: 16rpx;
  font-size: 20rpx;
  color: #9ca6a1;
}

.done-section {
  margin-top: 20rpx;
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 20rpx 28rpx;
}

.done-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.done-title {
  font-size: 26rpx;
  color: #4d906e;
  font-weight: 600;
}

.done-arrow {
  font-size: 24rpx;
  color: #8da29a;
}

.done-list {
  margin-top: 12rpx;
  display: flex;
  flex-direction: column;
}

.done-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 16rpx;
  padding: 14rpx 0;
  border-top: 1px dashed #eef3ef;
}

.done-name {
  font-size: 26rpx;
  color: #9aa3a0;
  text-decoration: line-through;
}

.done-date {
  flex: none;
  font-size: 20rpx;
  color: #aebbb4;
}

.trash-section {
  margin-top: 20rpx;
  background: #fffdf8;
  border: 1px dashed #e8d9c0;
  border-radius: 24rpx;
  padding: 20rpx 28rpx;
  display: flex;
  flex-direction: column;
  gap: 14rpx;
}

.trash-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.trash-title {
  font-size: 26rpx;
  font-weight: 600;
  color: #8a6d3b;
}

.trash-clear {
  font-size: 22rpx;
  color: #b04a3e;
}

.trash-hint {
  font-size: 22rpx;
  color: #a89a7e;
}

.trash-row {
  display: flex;
  align-items: center;
  gap: 12rpx;
  padding-top: 12rpx;
  border-top: 1px dashed #f0e6d2;
}

.trash-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4rpx;
}

.trash-name {
  font-size: 24rpx;
  color: #5a5245;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.trash-meta {
  font-size: 20rpx;
  color: #a89a7e;
}
</style>
