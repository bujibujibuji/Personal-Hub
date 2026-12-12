<script setup>
import { ref } from 'vue'
import { onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { listBooks, createBook, renameBook, deleteBook } from '../../api/plans'
import { sessionReady, requireAuth } from '../../store/session'
import { formatDate } from '../../utils/format'

const books = ref([])
const loading = ref(false)
const error = ref('')

// 新建 / 重命名共用的弹窗状态
const dialog = ref({ visible: false, mode: 'create', bookId: null, title: '' })
const dialogSaving = ref(false)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await listBooks()
    books.value = Array.isArray(data) ? data : []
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

function progress(book) {
  if (!book.total) return 0
  return Math.round((book.done / book.total) * 100)
}

function openBook(book) {
  uni.navigateTo({ url: `/pages/plan/book?id=${book.id}` })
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
      const created = await createBook(title)
      dialog.value.visible = false
      uni.showToast({ title: '已创建', icon: 'success' })
      // 直接进入新计划本，顺势建第一层计划
      uni.navigateTo({ url: `/pages/plan/book?id=${created.id}` })
    } else {
      await renameBook(dialog.value.bookId, title)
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
    title: '删除计划本',
    content: `「${book.title}」里的所有计划、清单和专注记录会一起删除，且不进回收站。确定删除吗？`,
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await deleteBook(book.id)
        uni.showToast({ title: '已删除', icon: 'success' })
        await load()
      } catch (cause) {
        error.value = cause.message
      }
    },
  })
}

function openActions(book) {
  uni.showActionSheet({
    itemList: ['重命名', '删除'],
    success: (result) => {
      if (result.tapIndex === 0) openRename(book)
      if (result.tapIndex === 1) confirmRemove(book)
    },
  })
}
</script>

<template>
  <view class="plans-page">
    <view class="plans-heading">
      <view class="plans-heading-copy">
        <text class="eyebrow">PLAN BY PLAN</text>
        <text class="plans-title">我的计划</text>
      </view>
      <view class="new-button" @click="openCreate">
        <text>＋ 新建计划本</text>
      </view>
    </view>

    <text v-if="error" class="plans-error">{{ error }} · 点击重试</text>

    <view v-if="loading && !books.length" class="plans-empty">
      <text>正在加载…</text>
    </view>
    <view v-else-if="!books.length" class="plans-empty">
      <text class="empty-icon">☑</text>
      <text class="empty-title">还没有计划本</text>
      <text class="empty-hint">点击「新建计划本」，把想做的事拆开、做完。</text>
    </view>
    <view v-else class="plans-list">
      <view v-for="book in books" :key="book.id" class="book-card" @click="openBook(book)">
        <view class="book-head">
          <text class="book-title">{{ book.title }}</text>
          <text class="book-more" @click.stop="openActions(book)">⋯</text>
        </view>
        <view class="book-progress">
          <view class="book-progress-bar">
            <view class="book-progress-fill" :style="{ width: progress(book) + '%' }" />
          </view>
          <text class="book-progress-text">{{ book.done }}/{{ book.total }}</text>
        </view>
        <view class="book-stats">
          <text class="book-stat">进行中 {{ book.doing }}</text>
          <text class="book-stat">待开始 {{ book.todo }}</text>
          <text class="book-stat">本周完成 {{ book.weekCompleted }}</text>
          <text class="book-stat">连续打卡 {{ book.streakDays }} 天</text>
          <text class="book-stat">🍅 {{ book.focusMinutes }} 分钟</text>
        </view>
        <text class="book-sub">最近活动 {{ formatDate(book.lastActivityAt) }}</text>
      </view>
    </view>

    <!-- 新建 / 重命名弹窗 -->
    <view v-if="dialog.visible" class="dialog-mask" @click="closeDialog">
      <view class="dialog" @click.stop>
        <text class="dialog-title">{{ dialog.mode === 'create' ? '新建计划本' : '重命名计划本' }}</text>
        <input
          v-model="dialog.title"
          class="dialog-input"
          :focus="true"
          :maxlength="255"
          placeholder="例如：学习路线、工作项目"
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
  </view>
</template>

<style scoped>
.plans-page {
  padding: 24rpx 32rpx 60rpx;
}

.plans-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 28rpx;
}

.plans-heading-copy {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.eyebrow {
  font-size: 20rpx;
  letter-spacing: 4rpx;
  color: #69a083;
}

.plans-title {
  font-size: 44rpx;
  font-weight: 700;
  color: #252b30;
}

.new-button {
  background: #21594d;
  color: #ffffff;
  font-size: 26rpx;
  padding: 18rpx 30rpx;
  border-radius: 16rpx;
}

.plans-error {
  display: block;
  font-size: 24rpx;
  color: #b04a3e;
  background: #faeee9;
  border-radius: 12rpx;
  padding: 16rpx 20rpx;
  margin-bottom: 16rpx;
}

.plans-empty {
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

.plans-list {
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

.book-title {
  font-size: 32rpx;
  font-weight: 700;
  color: #252b30;
}

.book-more {
  font-size: 36rpx;
  color: #8da29a;
  padding: 0 10rpx;
}

.book-progress {
  display: flex;
  align-items: center;
  gap: 16rpx;
}

.book-progress-bar {
  flex: 1;
  height: 14rpx;
  border-radius: 999rpx;
  background: #eef3ef;
  overflow: hidden;
}

.book-progress-fill {
  height: 100%;
  border-radius: 999rpx;
  background: linear-gradient(90deg, #69a083, #21594d);
}

.book-progress-text {
  font-size: 22rpx;
  color: #5a7565;
  min-width: 64rpx;
  text-align: right;
}

.book-stats {
  display: flex;
  flex-wrap: wrap;
  gap: 10rpx;
}

.book-stat {
  font-size: 20rpx;
  color: #5a7565;
  background: #f4f7f4;
  border-radius: 999rpx;
  padding: 6rpx 16rpx;
}

.book-sub {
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
