<script setup>
import { ref } from 'vue'
import { onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { listNoteBooks, createNoteBook, renameNoteBook, deleteNoteBook, noteBookExportPath } from '../../api/notebooks'
import { listNotes, moveNote, deleteNote, noteExportPath, allNotesExportPath } from '../../api/notes'
import { exportAndSave } from '../../api/exporter'
import { sessionReady, requireAuth } from '../../store/session'
import { noteExcerpt } from '../../utils/markdown'
import { formatDate } from '../../utils/format'

const books = ref([])
// 还没归入笔记本的笔记：不单设「未分类」入口，直接以笔记卡片平铺在笔记本下方
const unfiledNotes = ref([])
const loading = ref(false)
const error = ref('')

// 新建 / 重命名共用的弹窗状态
const dialog = ref({ visible: false, mode: 'create', bookId: null, title: '' })
const dialogSaving = ref(false)

// 把散落笔记移动进笔记本的弹窗
const moveDialog = ref({ visible: false, note: null, moving: false })

const totalCount = () => books.value.reduce((sum, book) => sum + book.noteCount, 0) + unfiledNotes.value.length

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [bookList, noteList] = await Promise.all([listNoteBooks(), listNotes({ unfiled: true })])
    books.value = Array.isArray(bookList) ? bookList : []
    unfiledNotes.value = Array.isArray(noteList) ? noteList : []
  } catch (cause) {
    error.value = cause.message
  } finally {
    loading.value = false
  }
}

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

// 不带 bookId 新建，笔记先散落在列表里，之后再移动进笔记本
function startNewNote() {
  uni.navigateTo({ url: '/pages/note/note' })
}

function openBook(book) {
  uni.navigateTo({ url: `/pages/notes/book?id=${book.id}` })
}

function openNote(note) {
  uni.navigateTo({ url: `/pages/note/note?id=${note.id}` })
}

function openCreate() {
  dialog.value = { visible: true, mode: 'create', bookId: null, title: '' }
}

function openRename(book) {
  dialog.value = { visible: true, mode: 'rename', bookId: book.id, title: book.title }
}

function closeDialog() {
  dialog.value.visible = false
}

async function confirmDialog() {
  const title = dialog.value.title.trim()
  if (!title) {
    uni.showToast({ title: '先起个名字吧', icon: 'none' })
    return
  }
  dialogSaving.value = true
  try {
    if (dialog.value.mode === 'create') {
      const created = await createNoteBook(title)
      dialog.value.visible = false
      uni.showToast({ title: '已创建', icon: 'success' })
      // 直接进入新笔记本，顺势写第一篇笔记
      uni.navigateTo({ url: `/pages/notes/book?id=${created.id}` })
    } else {
      await renameNoteBook(dialog.value.bookId, title)
      dialog.value.visible = false
      uni.showToast({ title: '已重命名', icon: 'success' })
      await load()
    }
  } catch (cause) {
    error.value = cause.message
  } finally {
    dialogSaving.value = false
  }
}

function confirmRemove(book) {
  uni.showModal({
    title: '删除笔记本',
    content: `「${book.title}」里的 ${book.noteCount} 篇笔记会散落回列表，不会丢失。确定删除吗？`,
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await deleteNoteBook(book.id)
        uni.showToast({ title: '已删除', icon: 'success' })
        await load()
      } catch (cause) {
        error.value = cause.message
      }
    },
  })
}

// ---------- 散落笔记的管理 ----------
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
  if (!books.value.length) {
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

// ---------- 导出 ----------
// 让用户选导出格式，返回地址交给 exportAndSave 下载打开。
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

async function exportBook(book) {
  try {
    const format = await pickFormat()
    await exportAndSave(noteBookExportPath(book.id, format), `${book.title}.md`)
    uni.showToast({ title: '已导出', icon: 'success' })
  } catch (cause) {
    if (cause && cause.message === 'cancel') return
    error.value = cause.message
  }
}

async function exportAll() {
  try {
    const format = await pickFormat()
    await exportAndSave(allNotesExportPath(format), '全部笔记.md')
    uni.showToast({ title: '已导出', icon: 'success' })
  } catch (cause) {
    if (cause && cause.message === 'cancel') return
    error.value = cause.message
  }
}

function openActions(book) {
  uni.showActionSheet({
    itemList: ['重命名', '导出笔记本', '删除'],
    success: (result) => {
      if (result.tapIndex === 0) openRename(book)
      if (result.tapIndex === 1) exportBook(book)
      if (result.tapIndex === 2) confirmRemove(book)
    },
  })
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
</script>

<template>
  <view class="notes-page">
    <view class="notes-heading">
      <view class="notes-heading-copy">
        <text class="eyebrow">YOUR KNOWLEDGE SPACE</text>
        <text class="notes-title">我的笔记</text>
      </view>
      <view class="heading-actions">
        <view class="new-button" @click="startNewNote">
          <text>＋ 新建笔记</text>
        </view>
        <view class="new-button secondary" @click="openCreate">
          <text>＋ 新建笔记本</text>
        </view>
      </view>
    </view>

    <text v-if="error" class="notes-error">{{ error }} · 下拉或点击重试</text>
    <text v-if="error" class="retry" @click="load">重试</text>

    <view v-if="loading && !books.length && !unfiledNotes.length" class="notes-empty">
      <text>正在加载…</text>
    </view>
    <view v-else-if="!books.length && !unfiledNotes.length" class="notes-empty">
      <text class="empty-icon">✎</text>
      <text class="empty-title">还没有笔记</text>
      <text class="empty-hint">点击「新建笔记」写下想法，也可以先建笔记本分类收藏。</text>
    </view>
    <view v-else class="notes-list">
      <view v-for="book in books" :key="book.id" class="book-card" @click="openBook(book)">
        <view class="book-head">
          <view class="book-title-line">
            <text class="book-title">{{ book.title }}</text>
            <text class="book-count">{{ book.noteCount }} 篇</text>
          </view>
          <text class="book-more" @click.stop="openActions(book)">⋯</text>
        </view>
        <text class="book-sub">最近活动 {{ formatDate(book.lastActivityAt) }}</text>
      </view>

      <!-- 还没归入笔记本的笔记，直接平铺在这里 -->
      <view v-for="note in unfiledNotes" :key="note.id" class="note-item" @click="openNote(note)">
        <view class="note-item-head">
          <text class="note-item-title">{{ note.title }}</text>
          <text v-if="note.contentType === 'richtext'" class="note-item-tag">备忘录</text>
          <text class="note-item-more" @click.stop="openNoteActions(note)">⋯</text>
        </view>
        <text class="note-item-excerpt">{{ noteExcerpt(note.content, note.contentType) }}</text>
        <text class="note-item-date">{{ formatDate(note.updatedAt) }}</text>
      </view>

      <view v-if="totalCount()" class="export-all" @click="exportAll">
        <text>⇩ 导出全部笔记</text>
      </view>
    </view>

    <!-- 新建 / 重命名笔记本弹窗 -->
    <view v-if="dialog.visible" class="dialog-mask" @click="closeDialog">
      <view class="dialog" @click.stop>
        <text class="dialog-title">{{ dialog.mode === 'create' ? '新建笔记本' : '重命名笔记本' }}</text>
        <input
          v-model="dialog.title"
          class="dialog-input"
          :focus="true"
          :maxlength="255"
          placeholder="例如：读书摘记、工作资料"
          placeholder-class="dialog-placeholder"
          @confirm="confirmDialog"
        >
        <view class="dialog-actions">
          <view class="dialog-button ghost" @click="closeDialog"><text>取消</text></view>
          <view class="dialog-button primary" :class="{ disabled: dialogSaving }" @click="confirmDialog">
            <text>{{ dialogSaving ? '保存中…' : '确定' }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 移动笔记到笔记本弹窗 -->
    <view v-if="moveDialog.visible" class="dialog-mask" @click="moveDialog.visible = false">
      <view class="dialog" @click.stop>
        <text class="dialog-title">移动到笔记本</text>
        <text class="dialog-hint">「{{ moveDialog.note ? moveDialog.note.title : '' }}」要归入哪里？</text>
        <view class="target-list">
          <view
            v-for="target in books"
            :key="target.id"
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
  </view>
</template>

<style scoped>
.notes-page {
  padding: 24rpx 32rpx 60rpx;
}

.notes-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 28rpx;
}

.notes-heading-copy {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.eyebrow {
  font-size: 20rpx;
  letter-spacing: 4rpx;
  color: #69a083;
}

.notes-title {
  font-size: 44rpx;
  font-weight: 700;
  color: #252b30;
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

.new-button.secondary {
  background: #f4f7f4;
  color: #21594d;
}

.notes-error {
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

.notes-empty {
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

.notes-list {
  display: flex;
  flex-direction: column;
  gap: 20rpx;
}

.book-card {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 28rpx 32rpx;
  display: flex;
  flex-direction: column;
  gap: 14rpx;
}

.book-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
}

.book-title-line {
  display: flex;
  align-items: center;
  gap: 14rpx;
  min-width: 0;
}

.book-title {
  font-size: 32rpx;
  font-weight: 700;
  color: #252b30;
}

.book-count {
  flex: none;
  font-size: 20rpx;
  color: #24604e;
  background: #eaf3ed;
  border-radius: 8rpx;
  padding: 4rpx 14rpx;
}

.book-more {
  font-size: 36rpx;
  color: #8da29a;
  padding: 0 10rpx;
}

.book-sub {
  font-size: 22rpx;
  color: #aebbb4;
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

.export-all {
  margin-top: 8rpx;
  background: #ffffff;
  border: 1px dashed #c9dcd2;
  border-radius: 24rpx;
  padding: 26rpx 32rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #21594d;
  font-size: 26rpx;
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
