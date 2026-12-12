<script setup>
import { computed, ref } from 'vue'
import { onLoad, onUnload } from '@dcloudio/uni-app'
import mpHtml from 'mp-html/dist/uni-app/components/mp-html/mp-html.vue'
import {
  getPlan, updatePlan, deletePlan,
  addChecklistItem, updateChecklistItem, deleteChecklistItem,
  addFocusLog, aiBreakdown,
} from '../../api/plans'
import { uploadImage, downloadAndOpen } from '../../api/uploads'
import { absoluteUrl, getServerBase } from '../../api/request'
import { renderMarkdown } from '../../utils/markdown'
import { formatDate } from '../../utils/format'

const STATUS_LABELS = { TODO: '待开始', DOING: '进行中', DONE: '已完成' }
const FOCUS_PRESETS = [15, 25, 45, 60]

const planId = ref(null)
const node = ref(null)
const checklist = ref([])
const ancestors = ref([])
const focusCount = ref(0)
const focusMinutes = ref(0)
const draft = ref({ title: '', note: '', startDate: '', dueDate: '' })
const editorTab = ref('write') // write：编辑；preview：预览
const newItemContent = ref('')
const loading = ref(false)
const saving = ref(false)
const uploadingImage = ref(false)
const aiHint = ref('')
const aiRunning = ref(false)
const error = ref('')
const cursorPosition = ref(0)
const serverBase = getServerBase()

// 番茄钟：null 关闭；phase 'set' 选时长，'run'/'paused' 倒计时中
const focus = ref(null)
const chosenMinutes = ref(25)
let tickHandle = null
let focusRecorded = false

const renderedNote = computed(() => renderMarkdown(draft.value.note))
const breadcrumb = computed(() => ancestors.value.map((item) => item.title).join(' / '))
const checklistDone = computed(() => checklist.value.filter((item) => item.done).length)
const checklistPercent = computed(() =>
  checklist.value.length ? Math.round((checklistDone.value / checklist.value.length) * 100) : 0
)

const countdownLabel = computed(() => {
  if (!focus.value) return ''
  const total = Math.max(0, focus.value.remaining)
  const pad = (value) => String(value).padStart(2, '0')
  return `${pad(Math.floor(total / 60))}:${pad(total % 60)}`
})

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
  // mp-html 的 tagStyle 会整条覆盖默认值（默认 pre 含 monospace + white-space:pre），
  // 因此这里必须自带 white-space:pre-wrap，否则代码块换行会全部塌掉；
  // pre-wrap 保留换行、长行自动软换行，与编辑框的软换行表现一致。
  code: 'font-family:monospace; background:#f4f7f4; padding:2px 6px; border-radius:4px; font-size:14px; word-break:break-word;',
  pre: 'font-family:monospace; white-space:pre-wrap; word-break:break-word; background:#f4f7f4; padding:12px; border-radius:8px; overflow-x:auto;',
  img: 'max-width:100%; border-radius:8px;',
}

onLoad((query) => {
  planId.value = query && query.id ? Number(query.id) : null
  loadPlan()
})

// 离开页面时，跑了一分钟以上的专注按实际时长记录，避免白专注一场
onUnload(() => {
  if (tickHandle) clearInterval(tickHandle)
  const state = focus.value
  if (state && (state.phase === 'run' || state.phase === 'paused') && state.elapsed >= 60 && !focusRecorded) {
    addFocusLog(planId.value, Math.max(1, Math.round(state.elapsed / 60))).catch(() => {})
  }
})

async function loadPlan() {
  loading.value = true
  error.value = ''
  try {
    const data = await getPlan(planId.value)
    node.value = data.node
    checklist.value = Array.isArray(data.checklist) ? data.checklist : []
    ancestors.value = Array.isArray(data.ancestors) ? data.ancestors : []
    focusCount.value = data.node.focusCount || 0
    focusMinutes.value = data.focusMinutes || 0
    draft.value = {
      title: data.node.title || '',
      note: data.node.note || '',
      startDate: data.node.startDate || '',
      dueDate: data.node.dueDate || '',
    }
    uni.setNavigationBarTitle({ title: data.node.title || '计划详情' })
  } catch (cause) {
    error.value = cause.message
  } finally {
    loading.value = false
  }
}

// ---------- 状态 ----------
async function setStatus(status) {
  if (!node.value || node.value.status === status) return
  try {
    const updated = await updatePlan(planId.value, { status })
    node.value = updated
    focusCount.value = updated.focusCount || 0
    uni.showToast({ title: `已标记为${STATUS_LABELS[status]}`, icon: 'none' })
  } catch (cause) {
    error.value = cause.message
  }
}

// ---------- 计划清单 ----------
async function addItem() {
  const content = newItemContent.value.trim()
  if (!content) return
  try {
    const item = await addChecklistItem(planId.value, content)
    checklist.value.push(item)
    newItemContent.value = ''
  } catch (cause) {
    error.value = cause.message
  }
}

async function toggleItem(item) {
  try {
    const updated = await updateChecklistItem(item.id, { done: !item.done })
    const index = checklist.value.findIndex((entry) => entry.id === item.id)
    if (index >= 0) checklist.value.splice(index, 1, updated)
  } catch (cause) {
    error.value = cause.message
  }
}

async function removeItem(item) {
  try {
    await deleteChecklistItem(item.id)
    const index = checklist.value.findIndex((entry) => entry.id === item.id)
    if (index >= 0) checklist.value.splice(index, 1)
  } catch (cause) {
    error.value = cause.message
  }
}

// ---------- 日期 ----------
function onStartDate(event) {
  const value = event && event.detail && event.detail.value
  if (value) draft.value.startDate = value
}

function onDueDate(event) {
  const value = event && event.detail && event.detail.value
  if (value) draft.value.dueDate = value
}

// ---------- Markdown 编辑 ----------
function trackCursor(event) {
  if (event && event.detail && typeof event.detail.cursor === 'number') {
    cursorPosition.value = event.detail.cursor
  }
}

function insertMarkdown(before, after = '', placeholder = '文字') {
  const content = draft.value.note || ''
  const position = Math.min(Math.max(cursorPosition.value, 0), content.length)
  const snippet = before + placeholder + after
  draft.value.note = content.slice(0, position) + snippet + content.slice(position)
  cursorPosition.value = position + snippet.length
}

function chooseImage() {
  uni.chooseImage({
    count: 1,
    sizeType: ['original'],
    success: async (result) => {
      const filePath = result.tempFilePaths && result.tempFilePaths[0]
      if (!filePath) return
      const info = result.tempFiles && result.tempFiles[0]
      if (info && info.size > 10 * 1024 * 1024) {
        error.value = '图片不能超过 10MB。'
        return
      }
      uploadingImage.value = true
      error.value = ''
      try {
        const uploaded = await uploadImage(filePath)
        const alt = String(uploaded.originalName || '图片').replace(/[[\]\r\n]/g, '')
        insertMarkdown('![', `](${uploaded.url})`, alt)
        editorTab.value = 'write'
      } catch (cause) {
        error.value = cause.message
      } finally {
        uploadingImage.value = false
      }
    },
    fail: () => { /* 用户取消选择 */ },
  })
}

function onLinkTap(event) {
  const href = (event && event.detail && event.detail.attrs && event.detail.attrs.href) || ''
  if (!href) return
  const fileMatch = href.match(/^\/api\/files\/(\d+)\/download$/)
  if (fileMatch) {
    uni.navigateTo({ url: `/pages/preview/preview?id=${fileMatch[1]}` })
    return
  }
  if (/^\/api\/(files|images)\//.test(href)) {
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

// ---------- 番茄钟 ----------
function openFocus() {
  focusRecorded = false
  focus.value = { phase: 'set', minutes: chosenMinutes.value, remaining: 0, elapsed: 0 }
}

function adjustMinutes(delta) {
  chosenMinutes.value = Math.min(180, Math.max(1, chosenMinutes.value + delta))
}

function chooseMinutes(value) {
  chosenMinutes.value = value
}

function startFocus() {
  const minutes = chosenMinutes.value
  focus.value = { phase: 'run', minutes, remaining: minutes * 60, elapsed: 0 }
  if (tickHandle) clearInterval(tickHandle)
  tickHandle = setInterval(tick, 1000)
}

function tick() {
  const state = focus.value
  if (!state || state.phase !== 'run') return
  state.elapsed += 1
  state.remaining -= 1
  if (state.remaining <= 0) {
    finishFocus(true)
  }
}

function togglePause() {
  const state = focus.value
  if (!state) return
  state.phase = state.phase === 'run' ? 'paused' : 'run'
}

/** 结束专注：自然完成或提前结束都按实际分钟数记录；不足 1 分钟丢弃。 */
async function finishFocus(completed) {
  if (tickHandle) {
    clearInterval(tickHandle)
    tickHandle = null
  }
  const state = focus.value
  focus.value = null
  if (!state) return
  if (state.elapsed < 60) {
    uni.showToast({ title: completed ? '专注完成！' : '不足 1 分钟，未记录', icon: 'none' })
    return
  }
  const minutes = Math.max(1, Math.round(state.elapsed / 60))
  try {
    const summary = await addFocusLog(planId.value, minutes)
    focusRecorded = true
    focusCount.value = summary.focusCount
    focusMinutes.value = summary.focusMinutes
    uni.showToast({ title: `已记录专注 ${minutes} 分钟 🍅`, icon: 'none' })
  } catch (cause) {
    uni.showToast({ title: cause.message, icon: 'none' })
  }
}

function giveUpFocus() {
  if (tickHandle) {
    clearInterval(tickHandle)
    tickHandle = null
  }
  focus.value = null
  uni.showToast({ title: '已放弃，未记录', icon: 'none' })
}

// ---------- AI 拆解 ----------
async function runAi() {
  if (aiRunning.value) return
  aiRunning.value = true
  error.value = ''
  try {
    const created = await aiBreakdown(planId.value, aiHint.value.trim())
    const count = Array.isArray(created) ? created.length : 0
    aiHint.value = ''
    uni.showToast({ title: `已生成 ${count} 个子节点，返回计划树即可查看`, icon: 'none' })
  } catch (cause) {
    error.value = cause.message
  } finally {
    aiRunning.value = false
  }
}

// ---------- 保存 / 删除 ----------
async function save() {
  if (!draft.value.title.trim()) {
    error.value = '标题不能为空。'
    return
  }
  saving.value = true
  error.value = ''
  try {
    const updated = await updatePlan(planId.value, {
      title: draft.value.title.trim(),
      note: draft.value.note,
      startDate: draft.value.startDate || null,
      dueDate: draft.value.dueDate || null,
      clearStartDate: !draft.value.startDate,
      clearDueDate: !draft.value.dueDate,
    })
    node.value = updated
    focusCount.value = updated.focusCount || 0
    uni.setNavigationBarTitle({ title: updated.title || '计划详情' })
    uni.showToast({ title: '已保存', icon: 'success' })
  } catch (cause) {
    error.value = cause.message
  } finally {
    saving.value = false
  }
}

function confirmRemove() {
  uni.showModal({
    title: '删除节点',
    content: '这个节点和它下面的子计划、清单会一起移入回收站，可在 30 天内恢复。',
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await deletePlan(planId.value)
        uni.showToast({ title: '已移入回收站', icon: 'none' })
        goBack()
      } catch (cause) {
        error.value = cause.message
      }
    },
  })
}

function goBack() {
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
  } else {
    uni.switchTab({ url: '/pages/plan/plans' })
  }
}
</script>

<template>
  <view class="plan-page">
    <view v-if="loading && !node" class="plan-empty"><text>正在加载…</text></view>

    <template v-else>
      <!-- 面包屑 -->
      <view class="crumb-card">
        <text class="crumb-back" @click="goBack">‹ 返回</text>
        <text v-if="breadcrumb" class="crumb-path">{{ breadcrumb }} /</text>
        <text class="crumb-current">{{ node?.title || '计划详情' }}</text>
      </view>

      <!-- 基本信息 -->
      <view class="card">
        <text class="field-label">状态（点圆点也可切换）</text>
        <view class="status-row">
          <view
            v-for="(label, key) in STATUS_LABELS"
            :key="key"
            class="status-pill"
            :class="[key.toLowerCase(), { active: node?.status === key }]"
            @click="setStatus(key)"
          >
            <text>{{ label }}</text>
          </view>
        </view>

        <text class="field-label">标题</text>
        <input
          v-model="draft.title"
          class="field-input"
          :maxlength="255"
          placeholder="这一步要做什么？"
          placeholder-class="field-placeholder"
        >

        <view class="date-row">
          <view class="date-field">
            <text class="field-label">开始日期</text>
            <picker mode="date" :value="draft.startDate" @change="onStartDate">
              <view class="field-input picker-field">
                <text>{{ draft.startDate || '选择' }}</text>
                <text v-if="draft.startDate" class="date-clear" @click.stop="draft.startDate = ''">✕</text>
                <text v-else class="picker-arrow">▾</text>
              </view>
            </picker>
          </view>
          <view class="date-field">
            <text class="field-label">截止日期</text>
            <picker mode="date" :value="draft.dueDate" @change="onDueDate">
              <view class="field-input picker-field">
                <text>{{ draft.dueDate || '选择' }}</text>
                <text v-if="draft.dueDate" class="date-clear" @click.stop="draft.dueDate = ''">✕</text>
                <text v-else class="picker-arrow">▾</text>
              </view>
            </picker>
          </view>
        </view>
      </view>

      <!-- 计划清单 -->
      <view class="card">
        <view class="card-head">
          <text class="card-title">计划清单</text>
          <text v-if="checklist.length" class="card-sub">{{ checklistDone }}/{{ checklist.length }} · {{ checklistPercent }}%</text>
        </view>
        <view class="check-progress">
          <view class="check-progress-bar">
            <view class="check-progress-fill" :style="{ width: checklistPercent + '%' }" />
          </view>
        </view>
        <view v-if="!checklist.length" class="check-hint">把这一步拆成可勾选的小事，做一件勾一件。</view>
        <view v-for="item in checklist" :key="item.id" class="check-row">
          <view class="check-box" :class="{ done: item.done }" @click="toggleItem(item)">
            <text v-if="item.done">✓</text>
          </view>
          <text class="check-content" :class="{ done: item.done }">{{ item.content }}</text>
          <text class="check-remove" @click="removeItem(item)">✕</text>
        </view>
        <view class="check-add">
          <input
            v-model="newItemContent"
            class="check-add-input"
            :maxlength="255"
            confirm-hold
            placeholder="添加清单项，回车连续添加"
            placeholder-class="field-placeholder"
            @confirm="addItem"
          >
          <text class="mini-button" @click="addItem">添加</text>
        </view>
      </view>

      <!-- 详细计划 -->
      <view class="card">
        <text class="card-title">详细计划</text>
        <view class="editor-tabs">
          <view class="tab" :class="{ active: editorTab === 'write' }" @click="editorTab = 'write'"><text>编辑</text></view>
          <view class="tab" :class="{ active: editorTab === 'preview' }" @click="editorTab = 'preview'"><text>预览</text></view>
        </view>
        <view v-show="editorTab === 'write'" class="editor-write">
          <view class="toolbar">
            <view class="tool" @click="insertMarkdown('## ', '', '标题')"><text>H2</text></view>
            <view class="tool" @click="insertMarkdown('**', '**', '粗体文字')"><text class="bold">B</text></view>
            <view class="tool" @click="insertMarkdown('- ', '', '列表项')"><text>≡</text></view>
            <view class="tool" @click="insertMarkdown('> ', '', '引用内容')"><text>❞</text></view>
            <view class="tool" @click="insertMarkdown('`', '`', '代码')"><text>&lt;/&gt;</text></view>
            <view class="tool" @click="insertMarkdown('[', '](https://)', '链接文字')"><text>↗</text></view>
            <view class="tool file-tool" :class="{ disabled: uploadingImage }" @click="chooseImage">
              <text>{{ uploadingImage ? '上传中…' : '▧ 图片' }}</text>
            </view>
          </view>
          <textarea
            v-model="draft.note"
            class="editor-textarea"
            :maxlength="-1"
            placeholder="怎么做、注意什么、验收标准…&#10;&#10;支持 Markdown，点击“▧ 图片”可上传图片。"
            placeholder-class="field-placeholder"
            @input="trackCursor"
            @blur="trackCursor"
          />
        </view>
        <view v-show="editorTab === 'preview'" class="editor-preview">
          <mp-html :content="renderedNote" :domain="serverBase" :tag-style="markdownTagStyle" @linktap="onLinkTap" />
        </view>
        <text class="editor-help">图片最大 10MB，上传后会自动插入正文</text>
      </view>

      <!-- 番茄钟 -->
      <view class="card">
        <view class="card-head">
          <text class="card-title">专注</text>
          <text v-if="focusCount" class="card-sub">🍅 ×{{ focusCount }} · 累计 {{ focusMinutes }} 分钟</text>
        </view>
        <view class="focus-entry" @click="openFocus">
          <text class="focus-entry-text">▶ 开始专注</text>
          <text class="focus-entry-hint">自定义时长，1~180 分钟</text>
        </view>
      </view>

      <!-- AI 拆解 -->
      <view class="card">
        <text class="card-title">🤖 AI 拆解</text>
        <text class="ai-hint">让 AI 把这个节点拆成可执行的子任务树，生成后挂在本节点下面。</text>
        <view class="ai-row">
          <input
            v-model="aiHint"
            class="ai-input"
            :maxlength="500"
            placeholder="补充要求（可留空），如“按 3 个月规划”"
            placeholder-class="field-placeholder"
          >
          <view class="mini-button wide" :class="{ disabled: aiRunning }" @click="runAi">
            <text>{{ aiRunning ? '拆解中…' : '开始拆解' }}</text>
          </view>
        </view>
      </view>

      <text v-if="error" class="plan-error">{{ error }}</text>
      <text v-if="node?.completedAt" class="plan-done-info">✓ 于 {{ formatDate(node.completedAt) }} 完成该计划</text>

      <view class="plan-actions">
        <view class="action-primary" :class="{ disabled: saving || uploadingImage }" @click="save">
          <text>{{ saving ? '保存中…' : '保存' }}</text>
        </view>
        <view class="action-danger" @click="confirmRemove"><text>删除</text></view>
      </view>
    </template>

    <!-- 番茄钟浮层 -->
    <view v-if="focus" class="focus-mask">
      <view class="focus-panel">
        <template v-if="focus.phase === 'set'">
          <text class="focus-title">专注时长</text>
          <view class="focus-presets">
            <view
              v-for="preset in FOCUS_PRESETS"
              :key="preset"
              class="focus-preset"
              :class="{ active: chosenMinutes === preset }"
              @click="chooseMinutes(preset)"
            >
              <text>{{ preset }} 分钟</text>
            </view>
          </view>
          <view class="focus-stepper">
            <text class="stepper-button" @click="adjustMinutes(-5)">−5</text>
            <text class="stepper-value">{{ chosenMinutes }} 分钟</text>
            <text class="stepper-button" @click="adjustMinutes(5)">＋5</text>
          </view>
          <view class="focus-actions">
            <view class="action-ghost" @click="focus = null"><text>取消</text></view>
            <view class="action-primary" @click="startFocus"><text>开始专注</text></view>
          </view>
        </template>

        <template v-else>
          <text class="focus-title">{{ focus.phase === 'run' ? '专注中…' : '已暂停' }}</text>
          <text class="focus-countdown">{{ countdownLabel }}</text>
          <text class="focus-sub">计划 {{ focus.minutes }} 分钟 · 已专注 {{ Math.floor(focus.elapsed / 60) }} 分钟</text>
          <view class="focus-actions">
            <view class="action-ghost" @click="giveUpFocus"><text>放弃</text></view>
            <view class="action-secondary" @click="togglePause">
              <text>{{ focus.phase === 'run' ? '暂停' : '继续' }}</text>
            </view>
            <view class="action-primary" @click="finishFocus(false)"><text>结束并记录</text></view>
          </view>
        </template>
      </view>
    </view>
  </view>
</template>

<style scoped>
.plan-page {
  padding: 24rpx 32rpx 80rpx;
}

.plan-empty {
  background: #ffffff;
  border: 1px dashed #d8e2dc;
  border-radius: 24rpx;
  padding: 80rpx 32rpx;
  display: flex;
  justify-content: center;
  color: #858f8b;
  font-size: 26rpx;
}

.crumb-card {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-bottom: 20rpx;
  padding: 0 6rpx;
}

.crumb-back {
  font-size: 26rpx;
  color: #5a7565;
  margin-right: 8rpx;
}

.crumb-path {
  font-size: 24rpx;
  color: #8da29a;
}

.crumb-current {
  font-size: 24rpx;
  color: #252b30;
  font-weight: 600;
}

.card {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 28rpx 32rpx;
  margin-bottom: 20rpx;
  display: flex;
  flex-direction: column;
  gap: 14rpx;
}

.card-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.card-title {
  font-size: 30rpx;
  font-weight: 700;
  color: #252b30;
}

.card-sub {
  font-size: 22rpx;
  color: #8da29a;
}

.field-label {
  font-size: 24rpx;
  color: #5a7565;
}

.field-input {
  height: 84rpx;
  padding: 0 24rpx;
  border: 1px solid #e8ece9;
  border-radius: 16rpx;
  background: #fbfcfb;
  font-size: 28rpx;
  color: #252b30;
}

.field-placeholder {
  color: #aebbb4;
}

.status-row {
  display: flex;
  gap: 14rpx;
}

.status-pill {
  flex: 1;
  height: 72rpx;
  border-radius: 14rpx;
  background: #f4f7f4;
  color: #5a7565;
  font-size: 26rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.status-pill.todo.active {
  background: #eef3ef;
  color: #43504b;
  font-weight: 700;
}

.status-pill.doing.active {
  background: #e6f0f8;
  color: #2c6da3;
  font-weight: 700;
}

.status-pill.done.active {
  background: #eaf3ed;
  color: #24604e;
  font-weight: 700;
}

.date-row {
  display: flex;
  gap: 20rpx;
}

.date-field {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 10rpx;
}

.picker-field {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10rpx;
}

.picker-arrow {
  color: #9aa3a0;
}

.date-clear {
  color: #b04a3e;
  font-size: 26rpx;
  padding: 0 8rpx;
}

.check-progress-bar {
  height: 12rpx;
  border-radius: 999rpx;
  background: #eef3ef;
  overflow: hidden;
}

.check-progress-fill {
  height: 100%;
  border-radius: 999rpx;
  background: linear-gradient(90deg, #69a083, #21594d);
}

.check-hint {
  font-size: 24rpx;
  color: #9aa3a0;
}

.check-row {
  display: flex;
  align-items: center;
  gap: 14rpx;
  padding: 6rpx 0;
}

.check-box {
  flex: none;
  width: 40rpx;
  height: 40rpx;
  border-radius: 12rpx;
  border: 1px solid #c5cfca;
  color: #ffffff;
  font-size: 24rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.check-box.done {
  background: #4d906e;
  border-color: #4d906e;
}

.check-content {
  flex: 1;
  min-width: 0;
  font-size: 27rpx;
  color: #252b30;
  word-break: break-all;
}

.check-content.done {
  color: #9aa3a0;
  text-decoration: line-through;
}

.check-remove {
  flex: none;
  color: #b8c3bd;
  font-size: 24rpx;
  padding: 8rpx;
}

.check-add {
  display: flex;
  align-items: center;
  gap: 12rpx;
  margin-top: 8rpx;
}

.check-add-input {
  flex: 1;
  min-width: 0;
  height: 68rpx;
  padding: 0 20rpx;
  border: 1px solid #e8ece9;
  border-radius: 14rpx;
  background: #fbfcfb;
  font-size: 26rpx;
  color: #252b30;
}

.mini-button {
  flex: none;
  font-size: 24rpx;
  color: #ffffff;
  background: #21594d;
  border-radius: 999rpx;
  padding: 10rpx 26rpx;
}

.mini-button.wide {
  padding: 10rpx 30rpx;
}

.mini-button.disabled {
  opacity: 0.6;
}

.editor-tabs {
  display: flex;
  gap: 12rpx;
}

.tab {
  padding: 10rpx 30rpx;
  border-radius: 999rpx;
  background: #f4f7f4;
  color: #5a7565;
  font-size: 24rpx;
}

.tab.active {
  background: #eaf3ed;
  color: #24604e;
  font-weight: 600;
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 12rpx;
}

.tool {
  min-width: 72rpx;
  height: 64rpx;
  padding: 0 18rpx;
  border-radius: 12rpx;
  background: #f4f7f4;
  color: #43504b;
  font-size: 24rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.tool.bold {
  font-weight: 700;
}

.tool.file-tool {
  background: #eaf3ed;
  color: #24604e;
}

.tool.disabled {
  opacity: 0.6;
}

.editor-textarea {
  width: 100%;
  height: 480rpx;
  box-sizing: border-box;
  padding: 24rpx;
  border: 1px solid #e8ece9;
  border-radius: 16rpx;
  background: #fbfcfb;
  font-size: 28rpx;
  line-height: 1.6;
  color: #252b30;
}

/* #ifndef MP */
/* 网页与 App：编辑框占大半屏适配屏幕，网页端右下角可拖动自由拉大/缩小 */
.editor-textarea {
  height: 62vh;
  min-height: 320rpx;
  resize: vertical;
  overflow: auto;
}
/* #endif */

.editor-preview {
  min-height: 240rpx;
  max-height: 720rpx;
  overflow: auto;
  padding: 24rpx;
  border: 1px solid #e8ece9;
  border-radius: 16rpx;
  background: #fbfcfb;
  color: #43504b;
  font-size: 28rpx;
  word-break: break-word;
}

.editor-help {
  font-size: 20rpx;
  color: #9ca6a1;
}

.focus-entry {
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: #f4f7f4;
  border-radius: 16rpx;
  padding: 24rpx;
}

.focus-entry-text {
  font-size: 28rpx;
  font-weight: 600;
  color: #21594d;
}

.focus-entry-hint {
  font-size: 22rpx;
  color: #9aa3a0;
}

.ai-hint {
  font-size: 24rpx;
  color: #858f8b;
  line-height: 1.5;
}

.ai-row {
  display: flex;
  align-items: center;
  gap: 12rpx;
}

.ai-input {
  flex: 1;
  min-width: 0;
  height: 68rpx;
  padding: 0 20rpx;
  border: 1px solid #e8ece9;
  border-radius: 14rpx;
  background: #fbfcfb;
  font-size: 26rpx;
  color: #252b30;
}

.plan-error {
  display: block;
  font-size: 24rpx;
  color: #b04a3e;
  background: #faeee9;
  border-radius: 12rpx;
  padding: 16rpx 20rpx;
  margin-bottom: 16rpx;
}

.plan-done-info {
  display: block;
  font-size: 24rpx;
  color: #4d906e;
  margin-bottom: 16rpx;
}

.plan-actions {
  display: flex;
  gap: 20rpx;
  margin-top: 10rpx;
}

.action-primary {
  flex: 1;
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

.action-primary.disabled {
  opacity: 0.6;
}

.action-danger {
  flex: 1;
  height: 88rpx;
  border-radius: 18rpx;
  background: #faeee9;
  color: #b04a3e;
  font-size: 28rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.action-ghost {
  flex: 1;
  height: 88rpx;
  border-radius: 18rpx;
  background: #f4f7f4;
  color: #5a7565;
  font-size: 28rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.action-secondary {
  flex: 1;
  height: 88rpx;
  border-radius: 18rpx;
  background: #e6f0f8;
  color: #2c6da3;
  font-size: 28rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.focus-mask {
  position: fixed;
  inset: 0;
  background: rgba(20, 32, 27, 0.55);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 99;
}

.focus-panel {
  width: 640rpx;
  background: #ffffff;
  border-radius: 28rpx;
  padding: 44rpx 36rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 24rpx;
}

.focus-title {
  font-size: 30rpx;
  font-weight: 700;
  color: #252b30;
}

.focus-countdown {
  font-size: 96rpx;
  font-weight: 700;
  color: #21594d;
  font-variant-numeric: tabular-nums;
}

.focus-sub {
  font-size: 24rpx;
  color: #858f8b;
}

.focus-presets {
  display: flex;
  flex-wrap: wrap;
  gap: 14rpx;
  justify-content: center;
}

.focus-preset {
  padding: 14rpx 30rpx;
  border-radius: 999rpx;
  background: #f4f7f4;
  color: #5a7565;
  font-size: 26rpx;
}

.focus-preset.active {
  background: #eaf3ed;
  color: #24604e;
  font-weight: 700;
}

.focus-stepper {
  display: flex;
  align-items: center;
  gap: 30rpx;
}

.stepper-button {
  min-width: 96rpx;
  height: 64rpx;
  border-radius: 14rpx;
  background: #f4f7f4;
  color: #43504b;
  font-size: 26rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}

.stepper-value {
  min-width: 160rpx;
  text-align: center;
  font-size: 30rpx;
  font-weight: 700;
  color: #252b30;
}

.focus-actions {
  display: flex;
  gap: 16rpx;
  width: 100%;
}
</style>
