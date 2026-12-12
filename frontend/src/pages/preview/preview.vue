<script setup>
import { computed, ref } from 'vue'
import { onLoad, onUnload } from '@dcloudio/uni-app'
import mpHtml from 'mp-html/dist/uni-app/components/mp-html/mp-html.vue'
import { getAttachment, getAttachmentPreview, downloadAndOpen, saveFile } from '../../api/uploads'
import { absoluteUrl, getServerBase, rawRequest, IS_H5, handleUnauthorized, UnauthorizedError } from '../../api/request'
import { renderMarkdown } from '../../utils/markdown'

const attachmentId = ref(null)
const attachment = ref(null)
// previewType：markdown / html / text / pdf / unsupported / download-only（含加载失败）
const previewType = ref('')
const content = ref('')
const pdfUrl = ref('')
const loading = ref(false)
const error = ref('')
const serverBase = getServerBase()

const renderedContent = computed(() =>
  previewType.value === 'markdown' ? renderMarkdown(content.value) : content.value
)

const markdownTagStyle = {
  p: 'line-height:1.75; margin:0 0 14px 0;',
  a: 'color:#21594d; text-decoration:underline;',
  h1: 'font-size:24px; font-weight:700; margin:18px 0 12px;',
  h2: 'font-size:21px; font-weight:700; margin:16px 0 10px;',
  h3: 'font-size:18px; font-weight:700; margin:14px 0 8px;',
  ul: 'margin:0 0 14px 0; padding-left:22px;',
  ol: 'margin:0 0 14px 0; padding-left:22px;',
  li: 'line-height:1.7;',
  blockquote: 'margin:0 0 14px 0; padding:8px 14px; border-left:3px solid #86b7a3; color:#5a7565; background:#f4f7f4;',
  code: 'background:#f4f7f4; padding:2px 6px; border-radius:4px; font-size:14px;',
  pre: 'background:#f4f7f4; padding:12px; border-radius:8px; overflow:auto;',
  table: 'border-collapse:collapse; width:100%; margin:0 0 14px 0;',
  th: 'border:1px solid #d8e2dc; padding:6px 10px; background:#f4f7f4; font-size:14px;',
  td: 'border:1px solid #d8e2dc; padding:6px 10px; font-size:14px;',
  img: 'max-width:100%; border-radius:8px;',
}

onLoad((query) => {
  attachmentId.value = query && query.id ? Number(query.id) : null
  if (attachmentId.value) load()
})

onUnload(() => {
  // 释放内嵌 PDF 的 Blob 内存。
  if (pdfUrl.value) {
    URL.revokeObjectURL(pdfUrl.value)
    pdfUrl.value = ''
  }
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    const meta = await getAttachment(attachmentId.value)
    attachment.value = meta
    uni.setNavigationBarTitle({ title: meta.originalName || '附件预览' })
    const preview = await getAttachmentPreview(attachmentId.value)
    previewType.value = preview.type
    content.value = preview.content || ''
    if (preview.type === 'pdf') {
      if (IS_H5) {
        await loadPdfInline()
      } else {
        // App 端调起系统应用（WPS / 系统 PDF 查看器）打开完整版式。
        openSystemPreview()
      }
    } else if (preview.type === 'unsupported') {
      error.value = '该文件类型暂不支持在线预览，可下载后打开。'
    }
  } catch (cause) {
    // 文件过大 / 解析失败等：给出提示并保留下载按钮。
    previewType.value = 'download-only'
    error.value = cause.message
  } finally {
    loading.value = false
  }
}

// ---------- PDF 预览 ----------
// H5：带会话下载二进制并转 Blob，交给浏览器自带的 PDF 查看器内嵌展示。
async function loadPdfInline() {
  try {
    const response = await rawRequest(attachment.value.downloadUrl, { responseType: 'arraybuffer' })
    if (response.statusCode === 401) {
      handleUnauthorized()
      throw new UnauthorizedError()
    }
    if (response.statusCode !== 200) throw new Error('文件下载失败，请稍后重试。')
    const blob = new Blob([response.data], { type: 'application/pdf' })
    pdfUrl.value = URL.createObjectURL(blob)
  } catch (cause) {
    previewType.value = 'download-only'
    error.value = cause.message
  }
}

// App：下载后调用系统预览打开；失败时保留“打开预览”按钮供重试。
const systemOpened = ref(false)

function openSystemPreview() {
  systemOpened.value = false
  downloadAndOpen(attachment.value.downloadUrl)
    .then(() => { systemOpened.value = true })
    .catch((cause) => {
      previewType.value = 'download-only'
      error.value = cause.message
    })
}

function download() {
  if (!attachment.value) return
  saveFile(attachment.value.downloadUrl, attachment.value.originalName).catch((cause) => {
    uni.showToast({ title: cause.message, icon: 'none' })
  })
}

// ---------- 链接处理 ----------
function onLinkTap(event) {
  const href = (event && event.detail && event.detail.attrs && event.detail.attrs.href) || ''
  if (!href) return
  const match = href.match(/^\/api\/files\/(\d+)\/download$/)
  if (match) {
    uni.navigateTo({ url: `/pages/preview/preview?id=${match[1]}` })
    return
  }
  if (/^\/api\/images\//.test(href)) {
    downloadAndOpen(href).catch((cause) => {
      uni.showToast({ title: cause.message, icon: 'none' })
    })
    return
  }
  if (/^https?:\/\//i.test(href)) {
    // #ifdef APP-PLUS
    plus.runtime.openURL(absoluteUrl(href))
    // #endif
    // #ifndef APP-PLUS
    window.open(absoluteUrl(href), '_blank')
    // #endif
  }
}
</script>

<template>
  <view class="preview-page">
    <view v-if="loading" class="preview-empty">
      <text>正在加载…</text>
    </view>

    <view v-else-if="previewType === 'markdown' || previewType === 'html'" class="preview-card">
      <text class="preview-name">{{ attachment?.originalName }}</text>
      <view class="preview-body">
        <mp-html :content="renderedContent" :domain="serverBase" :tag-style="markdownTagStyle" @linktap="onLinkTap" />
      </view>
      <text v-if="previewType === 'html'" class="preview-hint">文档以简化排版预览，图片与复杂格式请下载后查看</text>
    </view>

    <view v-else-if="previewType === 'text'" class="preview-card">
      <text class="preview-name">{{ attachment?.originalName }}</text>
      <view class="preview-body"><text class="preview-text">{{ content }}</text></view>
    </view>

    <!-- PDF：H5 用浏览器自带查看器内嵌；App 端已调起系统应用，这里留重试入口 -->
    <!-- #ifdef H5 -->
    <view v-else-if="previewType === 'pdf' && pdfUrl" class="pdf-wrap">
      <iframe :src="pdfUrl" class="pdf-frame" />
    </view>
    <!-- #endif -->
    <view v-else-if="previewType === 'pdf'" class="preview-empty">
      <text class="pdf-badge">PDF</text>
      <text v-if="attachment" class="preview-empty-name">{{ attachment.originalName }}</text>
      <text class="preview-empty-title">{{ error || (IS_H5 ? '正在加载内嵌预览…' : systemOpened ? '已调用系统应用打开，返回后可继续浏览' : '正在调用系统应用打开…') }}</text>
      <view v-if="!IS_H5" class="action-primary" @click="openSystemPreview"><text>打开预览</text></view>
    </view>

    <view v-else class="preview-empty">
      <text class="preview-empty-icon">⇩</text>
      <text class="preview-empty-title">{{ error || '该文件类型暂不支持在线预览' }}</text>
      <text v-if="attachment" class="preview-empty-name">{{ attachment.originalName }}</text>
      <view class="action-primary" @click="download"><text>下载打开</text></view>
    </view>

    <view v-if="attachment && previewType !== 'unsupported'" class="preview-actions">
      <view class="action-ghost" @click="download"><text>下载原文件</text></view>
    </view>
  </view>
</template>

<style scoped>
.preview-page {
  padding: 24rpx 32rpx 80rpx;
}

.preview-card {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 36rpx 32rpx;
  display: flex;
  flex-direction: column;
}

.preview-name {
  font-size: 24rpx;
  color: #5a7565;
  margin-bottom: 20rpx;
  word-break: break-all;
}

.preview-body {
  color: #43504b;
  font-size: 28rpx;
  word-break: break-word;
}

.preview-text {
  font-size: 28rpx;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}

.preview-hint {
  margin-top: 24rpx;
  font-size: 20rpx;
  color: #9ca6a1;
}

.pdf-wrap {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  overflow: hidden;
}

.pdf-frame {
  width: 100%;
  height: 76vh;
  border: none;
  display: block;
}

.pdf-badge {
  width: 120rpx;
  height: 64rpx;
  border-radius: 14rpx;
  background: #c7453a;
  color: #ffffff;
  font-size: 24rpx;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}

.preview-empty {
  background: #ffffff;
  border: 1px dashed #d8e2dc;
  border-radius: 24rpx;
  padding: 80rpx 32rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16rpx;
  color: #858f8b;
}

.preview-empty-icon {
  font-size: 44rpx;
  color: #86b7a3;
}

.preview-empty-title {
  font-size: 26rpx;
  color: #5a7565;
  text-align: center;
}

.preview-empty-name {
  font-size: 22rpx;
  color: #aebbb4;
  word-break: break-all;
}

.preview-actions {
  margin-top: 32rpx;
}

.action-primary {
  min-width: 240rpx;
  height: 88rpx;
  padding: 0 40rpx;
  border-radius: 18rpx;
  background: #21594d;
  color: #ffffff;
  font-size: 28rpx;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
}

.action-ghost {
  height: 88rpx;
  border-radius: 18rpx;
  background: #f4f7f4;
  color: #5a7565;
  font-size: 28rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}
</style>
