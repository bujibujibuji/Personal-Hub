<script setup>
import { computed, ref } from 'vue'
import { onLoad, onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { listNotes, moveNote, deleteNote, noteExportPath } from '../../api/notes'
import { listNoteBooks, renameNoteBook, deleteNoteBook, noteBookExportPath } from '../../api/notebooks'
import { exportAndSave } from '../../api/exporter'
import { sessionReady, requireAuth } from '../../store/session'
import { noteExcerpt } from '../../utils/markdown'
import { formatDate } from '../../utils/format'

const bookId = ref(null)
const book = ref(null)
const books = ref([])
const notes = ref([])
const loading = ref(false)
const error = ref('')

// 移动笔记的弹窗与重命名笔记本的弹窗
const moveDialog = ref({ visible: false, note: null, moving: false })
const renameDialog = ref({ visible: false, title: '', saving: false })

const pageTitle = computed(() => (book.value ? book.value.title : '笔记本'))

// 移动目标 = 全部笔记本 + 未分类，排除笔记当前所在的笔记本
const moveTargets = computed(() => {
  const note = moveDialog.value.note
  if (!note) return []
  const targets = books.value
    .filter((item) => item.id !== note.bookId)
    .map((item) => ({ id: item.id, title: item.title }))
  if (note.bookId != null) targets.unshift({ id: null, title: '不放入笔记本' })
  return targets
})

onLoad((query) => {
  if (query && query.id) {
    bookId.value = Number(query.id)
  }
})

onShow(async () => {
  await sessionReady()
  if (!requireAuth()) return
  await load()
})

onPullDownRefresh(async () => {
  try {
    await load()
  } finally {
    uni.stopPullDownRefresh()
  }
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [bookList, noteList] = await Promise.all([listNoteBooks(), listNotes({ bookId: bookId.value })])
    books.value = Array.isArray(bookList) ? bookList : []
    book.value = books.value.find((item) => item.id === bookId.value) || null
    notes.value = Array.isArray(noteList) ? noteList : []
    uni.setNavigationBarTitle({ title: pageTitle.value })
  } catch (cause) {
    error.value = cause.message
  } finally {
    loading.value = false
  }
}

function startNew() {
  const query = bookId.value ? `?bookId=${bookId.value}` : ''
  uni.navigateTo({ url: `/pages/note/note${query}` })
}

function openNote(note) {
  uni.navigateTo({ url: `/pages/note/note?id=${note.id}` })
}

// ---------- 笔记管理 ----------
function confirmRemoveNote(note) {
  uni.showModal({
    title: '删除笔记',
    content: `确定删除「${note.title}」吗？删除后无法恢复。`,
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await deleteNote(note.id)
        uni.showToast({ title: '已删除', icon: 'success' })
        await load()
      } catch (cause) {
        error.value = cause.message
      }
    },
  })
}

function openMoveDialog(note) {
  if (!moveTargets.value.length) {
    uni.showToast({ title: '先去新建一个笔记本', icon: 'none' })
    return
  }
  moveDialog.value = { visible: true, note, moving: false }
}

async function confirmMove(target) {
  const note = moveDialog.value.note
  if (!note || moveDialog.value.moving) return
  moveDialog.value.moving = true
  try {
    await moveNote(note.id, target.id)
    moveDialog.value.visible = false
    uni.showToast({ title: '已移动', icon: 'success' })
    await load()
  } catch (cause) {
    error.value = cause.message
  } finally {
    moveDialog.value.moving = false
  }
}

function openNoteActions(note) {
  uni.showActionSheet({
    itemList: ['移动到笔记本', '导出', '删除'],
    success: (result) => {
      if (result.tapIndex === 0) openMoveDialog(note)
      if (result.tapIndex === 1) exportSingleNote(note)
      if (result.tapIndex === 2) confirmRemoveNote(note)
    },
  })
}

// ---------- 笔记本管理 ----------
function openRename() {
  renameDialog.value = { visible: true, title: book.value ? book.value.title : '', saving: false }
}

async function confirmRename() {
  const title = renameDialog.value.title.trim()
  if (!title) {
    uni.showToast({ title: '先起个名字吧', icon: 'none' })
    return
  }
  renameDialog.value.saving = true
  try {
    await renameNoteBook(bookId.value, title)
    renameDialog.value.visible = false
    uni.showToast({ title: '已重命名', icon: 'success' })
    await load()
  } catch (cause) {
    error.value = cause.message
  } finally {
    renameDialog.value.saving = false
  }
}

function confirmRemoveBook() {
  uni.showModal({
    title: '删除笔记本',
    content: `「${pageTitle.value}」里的 ${notes.value.length} 篇笔记会散落回笔记列表，不会丢失。确定删除吗？`,
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await deleteNoteBook(bookId.value)
        uni.showToast({ title: '已删除', icon: 'success' })
        uni.navigateBack()
      } catch (cause) {
        error.value = cause.message
      }
    },
  })
}

// ---------- 导出 ----------
function pickFormat() {
  return new Promise((resolve, reject) => {
    uni.showActionSheet({
      itemList: ['Markdown 文件 (.md)', '网页文件 (.html)', '纯文本 (.txt)'],
      success: (result) => resolve(['md', 'html', 'txt'][result.tapIndex] || 'md'),
      fail: () => reject(new Error('cancel')),
    })
  })
}

async function exportSingleNote(note) {
  try {
    const format = await pickFormat()
    await exportAndSave(noteExportPath(note.id, format), `${note.title}.md`)
    uni.showToast({ title: '已导出', icon: 'success' })
  } catch (cause) {
    if (cause && cause.message === 'cancel') return
    error.value = cause.message
  }
}

async function exportBook() {
  try {
    const format = await pickFormat()
    await exportAndSave(noteBookExportPath(bookId.value, format), `${pageTitle.value}.md`)
    uni.showToast({ title: '已导出', icon: 'success' })
  } catch (cause) {
    if (cause && cause.message === 'cancel') return
    error.value = cause.message
  }
}

function openBookMenu() {
  uni.showActionSheet({
    itemList: ['重命名', '导出笔记本', '删除笔记本'],
    success: (result) => {
      if (result.tapIndex === 0) openRename()
      if (result.tapIndex === 1) exportBook()
      if (result.tapIndex === 2) confirmRemoveBook()
    },
  })
}
</script>

<template>
  <view class="book-page">
    <view class="book-heading">
      <view class="book-heading-copy">
        <text class="eyebrow">NOTEBOOK</text>
        <text class="book-title">{{ pageTitle }}</text>
        <text class="book-sub">{{ notes.length }} 篇笔记</text>
      </view>
      <view class="heading-actions">
        <view class="new-button" @click="startNew">
          <text>＋ 新建笔记</text>
        </view>
        <view class="more-button" @click="openBookMenu"><text>⋯</text></view>
      </view>
    </view>

    <text v-if="error" class="book-error">{{ error }} · 点击重试</text>
    <text v-if="error" class="retry" @click="load">重试</text>

    <view v-if="loading && !notes.length" class="book-empty">
      <text>正在加载…</text>
    </view>
    <view v-else-if="!notes.length" class="book-empty">
      <text class="empty-icon">✎</text>
      <text class="empty-title">这里还没有笔记</text>
      <text class="empty-hint">点击「新建笔记」，写下第一篇。</text>
    </view>
    <view v-else class="note-list">
      <view v-for="note in notes" :key="note.id" class="note-item" @click="openNote(note)">
        <view class="note-item-head">
          <text class="note-item-title">{{ note.title }}</text>
          <text v-if="note.contentType === 'richtext'" class="note-item-tag">备忘录</text>
          <text class="note-item-more" @click.stop="openNoteActions(note)">⋯</text>
        </view>
        <text class="note-item-excerpt">{{ noteExcerpt(note.content, note.contentType) }}</text>
        <text class="note-item-date">{{ formatDate(note.updatedAt) }}</text>
      </view>
    </view>

    <!-- 移动笔记弹窗 -->
    <view v-if="moveDialog.visible" class="dialog-mask" @click="moveDialog.visible = false">
      <view class="dialog" @click.stop>
        <text class="dialog-title">移动到笔记本</text>
        <text class="dialog-hint">「{{ moveDialog.note ? moveDialog.note.title : '' }}」要归入哪里？</text>
        <view class="target-list">
          <view
            v-for="target in moveTargets"
            :key="String(target.id)"
            class="target-item"
            :class="{ disabled: moveDialog.moving }"
            @click="confirmMove(target)"
          >
            <text>{{ target.title }}</text>
            <text class="target-arrow">›</text>
          </view>
        </view>
        <view class="dialog-actions">
          <view class="dialog-button ghost" @click="moveDialog.visible = false"><text>取消</text></view>
        </view>
      </view>
    </view>

    <!-- 重命名笔记本弹窗 -->
    <view v-if="renameDialog.visible" class="dialog-mask" @click="renameDialog.visible = false">
      <view class="dialog" @click.stop>
        <text class="dialog-title">重命名笔记本</text>
        <input
          v-model="renameDialog.title"
          class="dialog-input"
          :focus="true"
          :maxlength="255"
          placeholder="笔记本名称"
          placeholder-class="dialog-placeholder"
          @confirm="confirmRename"
        >
        <view class="dialog-actions">
          <view class="dialog-button ghost" @click="renameDialog.visible = false"><text>取消</text></view>
          <view class="dialog-button primary" :class="{ disabled: renameDialog.saving }" @click="confirmRename">
            <text>{{ renameDialog.saving ? '保存中…' : '确定' }}</text>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.book-page {
  padding: 24rpx 32rpx 60rpx;
}

.book-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 28rpx;
}

.book-heading-copy {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
  min-width: 0;
}

.eyebrow {
  font-size: 20rpx;
  letter-spacing: 4rpx;
  color: #69a083;
}

.book-title {
  font-size: 40rpx;
  font-weight: 700;
  color: #252b30;
}

.book-sub {
  font-size: 22rpx;
  color: #aebbb4;
}

.heading-actions {
  display: flex;
  align-items: center;
  gap: 14rpx;
}

.new-button {
  background: #21594d;
  color: #ffffff;
  font-size: 26rpx;
  padding: 18rpx 30rpx;
  border-radius: 16rpx;
}

.more-button {
  min-width: 64rpx;
  height: 72rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #f4f7f4;
  color: #5a7565;
  font-size: 36rpx;
  border-radius: 16rpx;
}

.book-error {
  display: block;
  font-size: 24rpx;
  color: #b04a3e;
  background: #faeee9;
  border-radius: 12rpx;
  padding: 16rpx 20rpx;
  margin-bottom: 12rpx;
}

.retry {
  display: inline-block;
  font-size: 24rpx;
  color: #21594d;
  margin-bottom: 20rpx;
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
}

.empty-icon {
  font-size: 48rpx;
  color: #86b7a3;
}

.empty-title {
  font-size: 28rpx;
  font-weight: 600;
  color: #5a7565;
}

.empty-hint {
  font-size: 24rpx;
  color: #9aa3a0;
}

.note-list {
  display: flex;
  flex-direction: column;
  gap: 20rpx;
}

.note-item {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 28rpx 32rpx;
  display: flex;
  flex-direction: column;
  gap: 12rpx;
}

.note-item-head {
  display: flex;
  align-items: center;
  gap: 12rpx;
}

.note-item-title {
  font-size: 30rpx;
  font-weight: 700;
  color: #252b30;
  flex: 1;
  min-width: 0;
}

.note-item-tag {
  flex: none;
  font-size: 18rpx;
  color: #24604e;
  background: #eaf3ed;
  border-radius: 8rpx;
  padding: 4rpx 12rpx;
}

.note-item-more {
  flex: none;
  font-size: 36rpx;
  color: #8da29a;
  padding: 0 10rpx;
}

.note-item-excerpt {
  font-size: 24rpx;
  color: #858f8b;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
}

.note-item-date {
  font-size: 20rpx;
  color: #aebbb4;
}

.dialog-mask {
  position: fixed;
  inset: 0;
  background: rgba(20, 32, 27, 0.45);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 99;
}

.dialog {
  width: 600rpx;
  background: #ffffff;
  border-radius: 24rpx;
  padding: 36rpx 32rpx;
  display: flex;
  flex-direction: column;
  gap: 24rpx;
}

.dialog-title {
  font-size: 30rpx;
  font-weight: 700;
  color: #252b30;
}

.dialog-hint {
  font-size: 24rpx;
  color: #858f8b;
  margin-top: -12rpx;
}

.dialog-input {
  height: 84rpx;
  padding: 0 24rpx;
  border: 1px solid #e8ece9;
  border-radius: 16rpx;
  background: #fbfcfb;
  font-size: 28rpx;
  color: #252b30;
}

.dialog-placeholder {
  color: #aebbb4;
}

.target-list {
  display: flex;
  flex-direction: column;
  max-height: 480rpx;
  overflow-y: auto;
}

.target-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 24rpx 8rpx;
  border-bottom: 1px solid #eef3ef;
  font-size: 28rpx;
  color: #252b30;
}

.target-item:last-child {
  border-bottom: none;
}

.target-item.disabled {
  opacity: 0.6;
}

.target-arrow {
  color: #aebbb4;
}

.dialog-actions {
  display: flex;
  gap: 20rpx;
}

.dialog-button {
  flex: 1;
  height: 80rpx;
  border-radius: 16rpx;
  font-size: 28rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.dialog-button.primary {
  background: #21594d;
  color: #ffffff;
  font-weight: 600;
}

.dialog-button.primary.disabled {
  opacity: 0.6;
}

.dialog-button.ghost {
  background: #f4f7f4;
  color: #5a7565;
}
</style>
