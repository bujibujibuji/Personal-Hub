<script setup>
import { ref } from 'vue'
import { onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { listMoments, deleteMoment } from '../../api/moments'
import { sessionReady, requireAuth } from '../../store/session'
import { absoluteUrl } from '../../api/request'
import { formatMomentTime } from '../../utils/format'

const moments = ref([])
const loading = ref(false)
const error = ref('')
// 正在播放的实况：{ id: 动态 id, src: 视频 absoluteUrl }
const playing = ref({ id: null, src: '' })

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
  playing.value = { id: null, src: '' }
  try {
    const data = await listMoments()
    moments.value = (Array.isArray(data) ? data : []).map(decorate)
  } catch (cause) {
    error.value = cause.message
  } finally {
    loading.value = false
  }
}

// 把后端的 media JSON 字符串整理成渲染友好的结构（绝对地址）。
function decorate(raw) {
  let items = []
  try {
    const parsed = JSON.parse(raw.media || '[]')
    if (Array.isArray(parsed)) items = parsed
  } catch {
    items = []
  }
  const tiles = [] // 九宫格：普通图片 + 实况封面
  const videos = []
  const imageUrls = []
  for (const item of items) {
    if (!item || !item.url) continue
    if (item.type === 'image') {
      tiles.push({ type: 'image', abs: absoluteUrl(item.url) })
      imageUrls.push(absoluteUrl(item.url))
    } else if (item.type === 'video') {
      videos.push({ abs: absoluteUrl(item.url), duration: item.duration || 0 })
    } else if (item.type === 'live' && item.videoUrl) {
      tiles.push({ type: 'live', abs: absoluteUrl(item.url), absVideo: absoluteUrl(item.videoUrl) })
    }
  }
  return {
    id: raw.id,
    content: raw.content,
    timeText: formatMomentTime(raw.createdAt),
    tiles,
    videos,
    imageUrls,
  }
}

function onTileTap(moment, tile) {
  if (tile.type === 'live') {
    playing.value = playing.value.id === moment.id && playing.value.src === tile.absVideo
      ? { id: null, src: '' }
      : { id: moment.id, src: tile.absVideo }
    return
  }
  if (!moment.imageUrls.length) return
  uni.previewImage({ urls: moment.imageUrls, current: tile.abs })
}

function stopLive() {
  playing.value = { id: null, src: '' }
}

function startNew() {
  uni.navigateTo({ url: '/pages/moment/moment' })
}

function confirmRemove(moment) {
  uni.showModal({
    title: '删除日常',
    content: '确定删除这条日常吗？删除后无法恢复。',
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await deleteMoment(moment.id)
        uni.showToast({ title: '已删除', icon: 'success' })
        await load()
      } catch (cause) {
        error.value = cause.message
      }
    },
  })
}
</script>

<template>
  <view class="moments-page">
    <view class="moments-heading">
      <view class="moments-heading-copy">
        <text class="eyebrow">MY DAILY MOMENTS</text>
        <text class="moments-title">日常</text>
      </view>
      <view class="new-button" @click="startNew">
        <text>＋ 记录</text>
      </view>
    </view>

    <text v-if="error" class="moments-error">{{ error }} · 下拉或点击重试</text>
    <text v-if="error" class="retry" @click="load">重试</text>

    <view v-if="loading && !moments.length" class="moments-empty">
      <text>正在加载…</text>
    </view>
    <view v-else-if="!moments.length" class="moments-empty">
      <text class="empty-icon">◉</text>
      <text class="empty-title">还没有日常</text>
      <text class="empty-hint">点右上角“记录”，发一条只有自己可见的动态。</text>
    </view>
    <view v-else class="moments-list">
      <view v-for="moment in moments" :key="moment.id" class="moment-card" @longpress="confirmRemove(moment)">
        <text class="moment-time">{{ moment.timeText }}</text>
        <text v-if="moment.content" class="moment-content">{{ moment.content }}</text>

        <view v-if="moment.tiles.length" class="media-grid">
          <view
            v-for="(tile, index) in moment.tiles"
            :key="index"
            class="media-tile"
            :class="{ solo: moment.tiles.length === 1 }"
            @click.stop="onTileTap(moment, tile)"
          >
            <image class="tile-image" :src="tile.abs" mode="aspectFill" />
            <view v-if="tile.type === 'live'" class="tile-badge">
              <text>◉ 实况</text>
            </view>
          </view>
        </view>

        <view v-if="playing.id === moment.id" class="live-player">
          <video
            class="live-video"
            :src="playing.src"
            autoplay
            loop
            controls
            object-fit="contain"
          />
          <view class="live-close" @click.stop="stopLive"><text>收起 ✕</text></view>
        </view>

        <video
          v-for="(video, index) in moment.videos"
          :key="'video-' + index"
          class="moment-video"
          :src="video.abs"
          controls
          object-fit="contain"
        />
      </view>
      <text class="moments-hint">长按一条日常可以删除；实况点封面播放，再点一次收起</text>
    </view>
  </view>
</template>

<style scoped>
.moments-page {
  padding: 24rpx 32rpx 60rpx;
}

.moments-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 28rpx;
}

.moments-heading-copy {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.eyebrow {
  font-size: 20rpx;
  letter-spacing: 4rpx;
  color: #69a083;
}

.moments-title {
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

.moments-error {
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

.moments-empty {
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

.moments-list {
  display: flex;
  flex-direction: column;
  gap: 20rpx;
}

.moment-card {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 28rpx 32rpx;
  display: flex;
  flex-direction: column;
  gap: 14rpx;
}

.moment-time {
  font-size: 20rpx;
  color: #aebbb4;
}

.moment-content {
  font-size: 28rpx;
  color: #43504b;
  line-height: 1.7;
  word-break: break-word;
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

.media-tile.solo {
  width: 320rpx;
  height: 320rpx;
}

.tile-image {
  width: 100%;
  height: 100%;
  display: block;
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

.live-player {
  display: flex;
  flex-direction: column;
  gap: 10rpx;
}

.live-video {
  width: 100%;
  height: 440rpx;
  border-radius: 16rpx;
  background: #101613;
}

.live-close {
  align-self: flex-start;
  padding: 8rpx 24rpx;
  border-radius: 999rpx;
  background: #f4f7f4;
  color: #5a7565;
  font-size: 22rpx;
}

.moment-video {
  width: 100%;
  height: 440rpx;
  border-radius: 16rpx;
  background: #101613;
}

.moments-hint {
  font-size: 20rpx;
  color: #9ca6a1;
  text-align: center;
  padding: 10rpx 0 20rpx;
}
</style>
