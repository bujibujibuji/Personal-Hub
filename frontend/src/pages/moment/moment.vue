<script setup>
import { computed, ref } from 'vue'
import { createMoment } from '../../api/moments'
import { uploadImage, uploadMomentMedia } from '../../api/uploads'

const MAX_ITEMS = 9
const MAX_VIDEO_SIZE = 50 * 1024 * 1024
const MAX_LIVE_DURATION = 6 // 实况小视频时长上限（秒），与微信实况的 3 秒量级接近

const content = ref('')
const items = ref([]) // { type: image|video|live, localPath, localVideoPath, url, videoUrl, duration, uploading }
const publishing = ref(false)
const error = ref('')

const uploadingCount = computed(() => items.value.filter((item) => item.uploading).length)

function fail(message) {
  error.value = message
  uni.showToast({ title: message, icon: 'none' })
}

function pickerFail(result) {
  // 用户主动取消时静默；权限缺失（安卓 13+ 需要 READ_MEDIA_* 权限）或系统选择器异常时给出提示。
  const message = String((result && result.errMsg) || '')
  if (/cancel/i.test(message)) return
  fail(`选择失败：${message || '未知原因，请在系统设置里允许本应用访问照片和视频'}`)
}

// ---------- 添加媒体 ----------
function addImages() {
  const remaining = MAX_ITEMS - items.value.length
  if (remaining <= 0) {
    fail('一条日常最多 9 张图片/视频。')
    return
  }
  uni.chooseImage({
    count: remaining,
    success: (result) => {
      const paths = (result.tempFilePaths || []).slice(0, remaining)
      paths.forEach((path) => {
        const item = { type: 'image', localPath: path, url: '', uploading: true }
        items.value.push(item)
        uploadItem(item)
      })
    },
    fail: pickerFail,
  })
}

function addVideo() {
  const remaining = MAX_ITEMS - items.value.length
  if (remaining <= 0) {
    fail('一条日常最多 9 张图片/视频。')
    return
  }
  uni.chooseVideo({
    compressed: true,
    maxDuration: 60,
    success: (result) => {
      const filePath = result.tempFilePath
      if (!filePath) return
      if (result.size && result.size > MAX_VIDEO_SIZE) {
        fail('视频不能超过 50MB。')
        return
      }
      const item = { type: 'video', localPath: filePath, url: '', duration: result.duration || 0, uploading: true }
      items.value.push(item)
      uploadItem(item)
    },
    fail: pickerFail,
  })
}

// “实况”：先选一张照片，再选一段 6 秒内的小视频，组合成点封面播放的动图。
function addLive() {
  const remaining = MAX_ITEMS - items.value.length
  if (remaining <= 0) {
    fail('一条日常最多 9 张图片/视频。')
    return
  }
  uni.chooseImage({
    count: 1,
    success: (imageResult) => {
      const imagePath = imageResult.tempFilePaths && imageResult.tempFilePaths[0]
      if (!imagePath) return
      uni.chooseVideo({
        compressed: true,
        maxDuration: 10,
        success: (videoResult) => {
          const videoPath = videoResult.tempFilePath
          if (!videoPath) return
          const duration = videoResult.duration || 0
          if (duration > MAX_LIVE_DURATION) {
            fail('实况小视频请控制在 6 秒内。')
            return
          }
          const item = {
            type: 'live',
            localPath: imagePath,
            localVideoPath: videoPath,
            url: '',
            videoUrl: '',
            duration,
            uploading: true,
          }
          items.value.push(item)
          uploadItem(item)
        },
        fail: pickerFail,
      })
    },
    fail: pickerFail,
  })
}

// App 端把照片压到 80% 质量再传：现代手机原图动辄超过 10MB 限制，压缩后基本都能过。
async function compressImageIfNeeded(path) {
  // #ifdef APP-PLUS
  try {
    const compressed = await new Promise((resolve, reject) =>
      uni.compressImage({ src: path, quality: 80, success: resolve, fail: reject })
    )
    if (compressed && compressed.tempFilePath) return compressed.tempFilePath
  } catch { /* 压缩失败时使用原图 */ }
  // #endif
  return path
}

async function uploadItem(item) {
  error.value = ''
  try {
    if (item.type === 'image' || item.type === 'live') {
      item.localPath = await compressImageIfNeeded(item.localPath)
    }
    item.url = (await uploadImage(item.localPath)).url
    if (item.type !== 'image') {
      item.videoUrl = (await uploadMomentMedia(item.localVideoPath || item.localPath)).url
    }
  } catch (cause) {
    items.value = items.value.filter((current) => current !== item)
    fail(cause.message)
  } finally {
    item.uploading = false
  }
}

function removeItem(index) {
  items.value.splice(index, 1)
}

// ---------- 发布 ----------
async function publish() {
  if (publishing.value) return
  if (uploadingCount.value) {
    fail('还在上传中，请稍等。')
    return
  }
  if (!content.value.trim() && !items.value.length) {
    fail('写点什么，或添加图片、视频吧。')
    return
  }
  publishing.value = true
  error.value = ''
  try {
    const media = items.value.map((item) => {
      if (item.type === 'image') return { type: 'image', url: item.url }
      if (item.type === 'video') return { type: 'video', url: item.url, duration: item.duration || 0 }
      return { type: 'live', url: item.url, videoUrl: item.videoUrl, duration: item.duration || 0 }
    })
    await createMoment({ content: content.value.trim(), media: JSON.stringify(media) })
    uni.showToast({ title: '已发布', icon: 'success' })
    setTimeout(() => uni.navigateBack(), 400)
  } catch (cause) {
    error.value = cause.message
  } finally {
    publishing.value = false
  }
}
</script>

<template>
  <view class="composer-page">
    <view class="composer-card">
      <textarea
        v-model="content"
        class="composer-input"
        :maxlength="2000"
        placeholder="此刻的想法…"
        placeholder-class="field-placeholder"
      />

      <view v-if="items.length" class="media-grid">
        <view v-for="(item, index) in items" :key="index" class="media-tile">
          <image
            v-if="item.type !== 'video'"
            class="tile-image"
            :src="item.localPath"
            mode="aspectFill"
          />
          <view v-else class="tile-video">
            <text class="tile-video-icon">▶</text>
            <text class="tile-video-time">{{ item.duration ? Math.round(item.duration) + 's' : '视频' }}</text>
          </view>
          <view v-if="item.type === 'live'" class="tile-badge live"><text>◉ 实况</text></view>
          <view v-else-if="item.type === 'video'" class="tile-badge"><text>视频</text></view>
          <view class="tile-remove" @click.stop="removeItem(index)"><text>✕</text></view>
          <view v-if="item.uploading" class="tile-mask"><text>上传中…</text></view>
        </view>
      </view>

      <view v-if="items.length < 9" class="media-grid">
        <view class="media-tile add-tile" @click="addImages"><text>＋ 图片</text></view>
      </view>

      <view class="add-row">
        <view class="add-button" @click="addVideo"><text>▶ 视频</text></view>
        <view class="add-button live" @click="addLive"><text>◉ 实况</text></view>
      </view>

      <text class="composer-help">
        实况 = 一张照片 + 6 秒内的小视频，发布后点封面即可播放；单条最多 9 项，视频最大 50MB
      </text>

      <text v-if="error" class="composer-error">{{ error }}</text>
    </view>

    <view class="publish-button" :class="{ disabled: publishing || uploadingCount }" @click="publish">
      <text>{{ publishing || uploadingCount ? '发布中…' : '发布日常' }}</text>
    </view>
  </view>
</template>

<style scoped>
.composer-page {
  padding: 24rpx 32rpx 80rpx;
}

.composer-card {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 32rpx;
  display: flex;
  flex-direction: column;
  gap: 24rpx;
}

.composer-input {
  width: 100%;
  height: 300rpx;
  box-sizing: border-box;
  padding: 24rpx;
  border: 1px solid #e8ece9;
  border-radius: 16rpx;
  background: #fbfcfb;
  font-size: 28rpx;
  line-height: 1.6;
  color: #252b30;
}

.field-placeholder {
  color: #aebbb4;
}

.media-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8rpx;
}

.media-tile {
  position: relative;
  width: calc((100% - 16rpx) / 3);
  height: 200rpx;
  border-radius: 12rpx;
  overflow: hidden;
  background: #f4f7f4;
}

.tile-image {
  width: 100%;
  height: 100%;
  display: block;
}

.tile-video {
  width: 100%;
  height: 100%;
  background: #17211d;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8rpx;
  color: #dfe8e3;
}

.tile-video-icon {
  font-size: 40rpx;
}

.tile-video-time {
  font-size: 20rpx;
}

.tile-badge {
  position: absolute;
  left: 10rpx;
  top: 10rpx;
  padding: 4rpx 12rpx;
  border-radius: 999rpx;
  background: rgba(20, 32, 28, 0.62);
  color: #ffffff;
  font-size: 18rpx;
}

.tile-badge.live {
  background: rgba(33, 89, 77, 0.82);
}

.tile-remove {
  position: absolute;
  right: 8rpx;
  top: 8rpx;
  width: 44rpx;
  height: 44rpx;
  border-radius: 999rpx;
  background: rgba(20, 32, 28, 0.62);
  color: #ffffff;
  font-size: 22rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.tile-mask {
  position: absolute;
  inset: 0;
  background: rgba(251, 252, 251, 0.78);
  color: #5a7565;
  font-size: 22rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.add-tile {
  border: 1px dashed #b9cec4;
  color: #5a7565;
  font-size: 24rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.add-row {
  display: flex;
  gap: 16rpx;
}

.add-button {
  flex: 1;
  height: 80rpx;
  border-radius: 16rpx;
  background: #f4f7f4;
  color: #43504b;
  font-size: 26rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.add-button.live {
  background: #eaf3ed;
  color: #24604e;
  font-weight: 600;
}

.composer-help {
  font-size: 20rpx;
  color: #9ca6a1;
  line-height: 1.6;
}

.composer-error {
  font-size: 24rpx;
  color: #b04a3e;
  background: #faeee9;
  border-radius: 12rpx;
  padding: 16rpx 20rpx;
}

.publish-button {
  margin-top: 32rpx;
  height: 88rpx;
  border-radius: 18rpx;
  background: #21594d;
  color: #ffffff;
  font-size: 28rpx;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
}

.publish-button.disabled {
  opacity: 0.6;
}
</style>
