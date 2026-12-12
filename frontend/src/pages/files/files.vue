<script setup>
import { computed, ref } from 'vue'
import { onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { listFiles, deleteFile } from '../../api/files'
import { uploadAttachment, saveFile } from '../../api/uploads'
import { cleanupPickedFile, chooseDocument } from '../../utils/file-picker'
import { sessionReady, requireAuth } from '../../store/session'
import { formatDate, formatFileSize } from '../../utils/format'

const files = ref([])
const loading = ref(false)
const error = ref('')
const uploading = ref(false)
const activeFilter = ref('all')

// 按文件类型筛选（客户端过滤，个人文件库数量级足够）。
const FILTERS = [
  { id: 'all', label: '全部' },
  { id: 'pdf', label: 'PDF' },
  { id: 'ppt', label: 'PPT' },
  { id: 'word', label: 'Word' },
  { id: 'text', label: '文本' },
  { id: 'other', label: '其他' },
]

function kindOf(name) {
  const lower = String(name || '').toLowerCase()
  if (lower.endsWith('.pdf')) return 'pdf'
  if (lower.endsWith('.ppt') || lower.endsWith('.pptx')) return 'ppt'
  if (lower.endsWith('.doc') || lower.endsWith('.docx')) return 'word'
  if (lower.endsWith('.md') || lower.endsWith('.markdown') || lower.endsWith('.txt')) return 'text'
  return 'other'
}

function extensionOf(name) {
  const match = String(name || '').toLowerCase().match(/\.([a-z0-9]+)$/)
  return (match ? match[1] : 'file').toUpperCase()
}

const filteredFiles = computed(() =>
  files.value.filter((file) => activeFilter.value === 'all' || kindOf(file.originalName) === activeFilter.value)
)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const list = await listFiles()
    files.value = Array.isArray(list) ? list : []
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

// ---------- 上传 ----------
async function upload() {
  if (uploading.value) return
  let picked
  try {
    picked = await chooseDocument()
  } catch (cause) {
    if (cause && cause.message === 'cancel') return
    error.value = cause.message
    return
  }
  if (picked.size && picked.size > 50 * 1024 * 1024) {
    uni.showToast({ title: '文件不能超过 50MB', icon: 'none' })
    return
  }
  uploading.value = true
  error.value = ''
  try {
    const created = await uploadAttachment(picked.filePath)
    uni.showToast({ title: '已上传', icon: 'success' })
    cleanupPickedFile(picked)
    await load()
    // 顺势进入预览，确认文件内容无误。
    uni.navigateTo({ url: `/pages/preview/preview?id=${created.id}` })
  } catch (cause) {
    error.value = cause.message
  } finally {
    uploading.value = false
  }
}

// ---------- 预览 / 下载 / 删除 ----------
function openPreview(file) {
  uni.navigateTo({ url: `/pages/preview/preview?id=${file.id}` })
}

function download(file) {
  saveFile(file.downloadUrl, file.originalName).catch((cause) => {
    uni.showToast({ title: cause.message, icon: 'none' })
  })
}

function confirmRemove(file) {
  uni.showModal({
    title: '删除文件',
    content: `确定删除「${file.originalName}」吗？如果笔记里引用过该文件，链接会失效。`,
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await deleteFile(file.id)
        uni.showToast({ title: '已删除', icon: 'success' })
        await load()
      } catch (cause) {
        error.value = cause.message
      }
    },
  })
}

function openActions(file) {
  uni.showActionSheet({
    itemList: ['在线预览', '下载打开', '删除'],
    success: (result) => {
      if (result.tapIndex === 0) openPreview(file)
      if (result.tapIndex === 1) download(file)
      if (result.tapIndex === 2) confirmRemove(file)
    },
  })
}
</script>

<template>
  <view class="files-page">
    <view class="files-heading">
      <view class="files-heading-copy">
        <text class="eyebrow">YOUR FILE SPACE</text>
        <text class="files-title">我的文件</text>
      </view>
      <view class="new-button" :class="{ disabled: uploading }" @click="upload">
        <text>{{ uploading ? '上传中…' : '＋ 上传文件' }}</text>
      </view>
    </view>

    <view class="filter-bar">
      <view
        v-for="filter in FILTERS"
        :key="filter.id"
        class="filter-chip"
        :class="{ active: activeFilter === filter.id }"
        @click="activeFilter = filter.id"
      >
        <text>{{ filter.label }}</text>
      </view>
    </view>

    <text v-if="error" class="files-error">{{ error }} · 点击重试</text>
    <text v-if="error" class="retry" @click="load">重试</text>

    <view v-if="loading && !files.length" class="files-empty">
      <text>正在加载…</text>
    </view>
    <view v-else-if="!filteredFiles.length" class="files-empty">
      <text class="empty-icon">▧</text>
      <text class="empty-title">{{ files.length ? '该分类下还没有文件' : '还没有文件' }}</text>
      <text class="empty-hint">上传 PDF、PPT、Word 等资料，随时回来看。</text>
    </view>
    <view v-else class="files-list">
      <view v-for="file in filteredFiles" :key="file.id" class="file-item" @click="openPreview(file)">
        <view class="file-badge" :class="kindOf(file.originalName)">
          <text>{{ extensionOf(file.originalName) }}</text>
        </view>
        <view class="file-info">
          <text class="file-name">{{ file.originalName }}</text>
          <text class="file-meta">{{ formatFileSize(file.size) }} · 上传于 {{ formatDate(file.createdAt) }}</text>
        </view>
        <text class="file-more" @click.stop="openActions(file)">⋯</text>
      </view>
      <view v-if="files.length" class="files-count">
        <text>共 {{ files.length }} 个文件</text>
      </view>
    </view>
  </view>
</template>

<style scoped>
.files-page {
  padding: 24rpx 32rpx 60rpx;
}

.files-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 24rpx;
}

.files-heading-copy {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.eyebrow {
  font-size: 20rpx;
  letter-spacing: 4rpx;
  color: #69a083;
}

.files-title {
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

.new-button.disabled {
  opacity: 0.6;
}

.filter-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 12rpx;
  margin-bottom: 24rpx;
}

.filter-chip {
  padding: 10rpx 26rpx;
  border-radius: 999rpx;
  background: #ffffff;
  border: 1px solid #e9eeea;
  font-size: 22rpx;
  color: #5a7565;
}

.filter-chip.active {
  background: #21594d;
  border-color: #21594d;
  color: #ffffff;
}

.files-error {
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

.files-empty {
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

.files-list {
  display: flex;
  flex-direction: column;
  gap: 20rpx;
}

.file-item {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 26rpx 30rpx;
  display: flex;
  align-items: center;
  gap: 22rpx;
}

.file-badge {
  flex: none;
  width: 88rpx;
  height: 88rpx;
  border-radius: 20rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20rpx;
  font-weight: 700;
  color: #ffffff;
  letter-spacing: 1rpx;
}

.file-badge.pdf {
  background: #c7453a;
}

.file-badge.ppt {
  background: #d96c2f;
}

.file-badge.word {
  background: #3468c0;
}

.file-badge.text {
  background: #21594d;
}

.file-badge.other {
  background: #8da29a;
}

.file-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.file-name {
  font-size: 28rpx;
  font-weight: 600;
  color: #252b30;
  word-break: break-all;
}

.file-meta {
  font-size: 20rpx;
  color: #aebbb4;
}

.file-more {
  flex: none;
  font-size: 36rpx;
  color: #8da29a;
  padding: 0 10rpx;
}

.files-count {
  margin-top: 4rpx;
  display: flex;
  justify-content: center;
  font-size: 22rpx;
  color: #aebbb4;
}
</style>
