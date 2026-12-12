<script setup>
import { computed, getCurrentInstance, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import mpHtml from 'mp-html/dist/uni-app/components/mp-html/mp-html.vue'
import { getNote, createNote, updateNote, deleteNote, moveNote, noteExportPath } from '../../api/notes'
import { listNoteBooks } from '../../api/notebooks'
import { exportAndSave } from '../../api/exporter'
import { uploadImage, uploadAttachment, downloadAndOpen } from '../../api/uploads'
import { absoluteUrl, getServerBase } from '../../api/request'
import { renderMarkdown } from '../../utils/markdown'
import { formatDate } from '../../utils/format'

const noteId = ref(null)
const note = ref(null)
const createBookId = ref(null) // 新建时所在的笔记本（从笔记本页进入时带上）
const books = ref([]) // 笔记本列表：展示所属笔记本 + 移动对话框用
const mode = ref('view') // view：阅读；edit：编辑
const draft = ref({ title: '', content: '' })
const editorTab = ref('write') // write：编辑；preview：预览
const contentType = ref('markdown') // markdown：Markdown 源码；richtext：富文本备忘录
const richCtx = ref(null) // editor 组件上下文，用于格式化、插入图片、取 HTML
const loading = ref(false)
const saving = ref(false)
const uploadingImage = ref(false)
const uploadingFile = ref(false)
const error = ref('')
const cursorPosition = ref(0)
const serverBase = getServerBase()
const pageInstance = getCurrentInstance()

const isRich = computed(() => contentType.value === 'richtext')
const canPickType = computed(() => !noteId.value) // 只有新建时可选编写方式，保存后固定
const bookTitle = computed(() => {
  if (!note.value) return ''
  if (note.value.bookId == null) return '未分类'
  const found = books.value.find((item) => item.id === note.value.bookId)
  return found ? found.title : '未分类'
})
const renderedNote = computed(() => {
  if (!note.value) return ''
  return isRichNote(note.value) ? richHtmlOrEmpty(note.value.content) : renderMarkdown(note.value.content)
})
const renderedDraft = computed(() => {
  return isRich.value ? richHtmlOrEmpty(draft.value.content) : renderMarkdown(draft.value.content)
})
const editorHelp = computed(() => {
  if (isRich.value) {
    return canPickType.value
      ? '图片最大 10MB；需要代码块、附件请改用 Markdown 方式'
      : '图片最大 10MB；富文本笔记暂不支持附件'
  }
  return '图片最大 10MB，附件最大 50MB；上传后会自动插入链接'
})

function isRichNote(target) {
  return Boolean(target && target.contentType === 'richtext')
}

function richHtmlOrEmpty(html) {
  const value = String(html || '').trim()
  if (!value || value === '<br>' || value === '<br/>' || value === '<p><br></p>') {
    return '<p class="markdown-empty">暂无正文</p>'
  }
  return value
}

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
  noteId.value = query && query.id ? Number(query.id) : null
  createBookId.value = query && query.bookId ? Number(query.bookId) : null
  if (noteId.value) {
    loadNote()
  } else {
    startEdit()
  }
})

async function loadNote() {
  loading.value = true
  error.value = ''
  try {
    note.value = await getNote(noteId.value)
    mode.value = 'view'
    uni.setNavigationBarTitle({ title: note.value.title || '笔记详情' })
    loadBooks()
  } catch (cause) {
    error.value = cause.message
  } finally {
    loading.value = false
  }
}

// 笔记本列表用于展示所属笔记本与移动对话框；失败时只影响展示，不阻塞阅读。
async function loadBooks() {
  try {
    books.value = await listNoteBooks()
  } catch {
    books.value = []
  }
}

function startEdit() {
  draft.value = {
    title: note.value?.title || '',
    content: note.value?.content || '',
  }
  contentType.value = isRichNote(note.value) ? 'richtext' : 'markdown'
  richCtx.value = null
  editorTab.value = 'write'
  error.value = ''
  mode.value = 'edit'
}

function cancelEdit() {
  if (noteId.value) {
    mode.value = 'view'
    error.value = ''
  } else {
    goBack()
  }
}

function trackCursor(event) {
  if (event && event.detail && typeof event.detail.cursor === 'number') {
    cursorPosition.value = event.detail.cursor
  }
}

function insertMarkdown(before, after = '', placeholder = '文字') {
  const content = draft.value.content || ''
  const position = Math.min(Math.max(cursorPosition.value, 0), content.length)
  const snippet = before + placeholder + after
  draft.value.content = content.slice(0, position) + snippet + content.slice(position)
  cursorPosition.value = position + snippet.length
}

// ---------- 富文本（备忘录式）编辑 ----------
function onEditorReady() {
  const query = pageInstance && pageInstance.proxy
    ? uni.createSelectorQuery().in(pageInstance.proxy)
    : uni.createSelectorQuery()
  query.select('#note-rich-editor').context((res) => {
    if (!res || !res.context) return
    richCtx.value = res.context
    // 编辑已有笔记时，把保存的 HTML（相对图片地址）回填进编辑器。
    if (isRich.value && draft.value.content) {
      richCtx.value.setContents({ html: toEditableHtml(draft.value.content) })
    }
  }).exec()
}

function onEditorInput(event) {
  if (event && event.detail) draft.value.content = String(event.detail.html || '')
}

function formatRich(name, value) {
  const ctx = richCtx.value
  if (!ctx || typeof ctx.format !== 'function') return
  if (typeof value === 'undefined') {
    ctx.format(name)
  } else {
    ctx.format(name, value)
  }
}

function richUndo() {
  const ctx = richCtx.value
  if (ctx && typeof ctx.undo === 'function') ctx.undo()
}

function richRedo() {
  const ctx = richCtx.value
  if (ctx && typeof ctx.redo === 'function') ctx.redo()
}

// 切换编写方式：只在新建时允许，切换会清空已输入的正文（两种格式互不兼容）。
function switchType(type) {
  if (!canPickType.value || type === contentType.value) return
  const apply = () => {
    draft.value.content = ''
    contentType.value = type
    cursorPosition.value = 0
  }
  const empty = !draft.value.content || /^<p><br><\/p>$|^<br\/?>$/.test(String(draft.value.content).trim())
  if (empty) {
    apply()
    return
  }
  uni.showModal({
    title: '切换编写方式',
    content: '切换后会清空当前正文，确定继续吗？',
    confirmColor: '#21594d',
    success: (result) => {
      if (result.confirm) apply()
    },
  })
}

// 编辑器里用绝对地址展示图片，保存前换回相对地址，和 Markdown 笔记的存储格式保持一致。
function toEditableHtml(html) {
  if (!serverBase || !html) return html || ''
  return String(html).replace(/(src|href)="\/api\//g, '$1="' + serverBase + '/api/')
}

function toStorableHtml(html) {
  if (!serverBase || !html) return html || ''
  const base = serverBase.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  return String(html).replace(new RegExp('(src|href)="' + base + '/api/', 'g'), '$1="/api/')
}

// 保存时从编辑器取最新 HTML（输入事件可能滞后），取不到则退回输入同步的内容。
function getRichHtml() {
  return new Promise((resolve) => {
    const ctx = richCtx.value
    if (!ctx || typeof ctx.getHtml !== 'function') {
      resolve(toStorableHtml(draft.value.content || ''))
      return
    }
    ctx.getHtml({
      success: (res) => resolve(toStorableHtml(String((res && res.html) || ''))),
      fail: () => resolve(toStorableHtml(draft.value.content || '')),
    })
  })
}

// ---------- 图片上传 ----------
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
        const result2 = await uploadImage(filePath)
        if (isRich.value) {
          const ctx = richCtx.value
          if (ctx && typeof ctx.insertImage === 'function') {
            ctx.insertImage({ src: absoluteUrl(result2.url) })
          } else {
            error.value = '编辑器尚未就绪，请稍后再试。'
          }
        } else {
          const alt = String(result2.originalName || '图片').replace(/[[\]\r\n]/g, '')
          insertMarkdown('![', `](${result2.url})`, alt)
        }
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

// ---------- 附件上传 ----------
function chooseFile() {
  if (isRich.value) {
    error.value = '富文本笔记暂不支持附件，可改用 Markdown 方式后添加。'
    return
  }
  if (typeof uni.chooseFile !== 'function') {
    error.value = '当前设备暂不支持选择附件，可先在网页版上传。'
    return
  }
  uni.chooseFile({
    count: 1,
    success: async (result) => {
      const filePath = result.tempFilePaths && result.tempFilePaths[0]
      if (!filePath) return
      const info = result.tempFiles && result.tempFiles[0]
      if (info && info.size > 50 * 1024 * 1024) {
        error.value = '附件不能超过 50MB。'
        return
      }
      uploadingFile.value = true
      error.value = ''
      try {
        const result2 = await uploadAttachment(filePath)
        const label = String(result2.originalName || '下载附件').replace(/[[\]\r\n]/g, '')
        insertMarkdown('[', `](${result2.downloadUrl})`, label)
        editorTab.value = 'write'
      } catch (cause) {
        error.value = cause.message
      } finally {
        uploadingFile.value = false
      }
    },
    fail: () => { /* 用户取消选择 */ },
  })
}

// ---------- 保存与删除 ----------
async function save() {
  if (!draft.value.title.trim()) {
    error.value = '请填写笔记标题。'
    return
  }
  saving.value = true
  error.value = ''
  try {
    const content = isRich.value ? await getRichHtml() : draft.value.content
    const payload = {
      title: draft.value.title.trim(),
      content,
      contentType: contentType.value,
    }
    // 新建时带上所在笔记本；编辑不传 bookId，归属调整走移动入口。
    if (!noteId.value && createBookId.value != null) payload.bookId = createBookId.value
    const saved = noteId.value ? await updateNote(noteId.value, payload) : await createNote(payload)
    note.value = saved
    mode.value = 'view'
    uni.setNavigationBarTitle({ title: saved.title || '笔记详情' })
    uni.showToast({ title: '已保存', icon: 'success' })
    goBack()
  } catch (cause) {
    error.value = cause.message
  } finally {
    saving.value = false
  }
}

function confirmRemove() {
  if (!note.value) return
  uni.showModal({
    title: '删除笔记',
    content: `确定删除“${note.value.title}”吗？删除后无法恢复。`,
    confirmColor: '#b04a3e',
    success: async (result) => {
      if (!result.confirm) return
      try {
        await deleteNote(noteId.value)
        uni.showToast({ title: '已删除', icon: 'success' })
        goBack()
      } catch (cause) {
        error.value = cause.message
      }
    },
  })
}

// ---------- 移动与导出 ----------
// 移动目标 = 全部笔记本 + 未分类，排除当前所在笔记本
const moveDialog = ref({ visible: false, moving: false })
const moveTargets = computed(() => {
  if (!note.value) return []
  const targets = books.value
    .filter((item) => item.id !== note.value.bookId)
    .map((item) => ({ id: item.id, title: item.title }))
  if (note.value.bookId != null) targets.unshift({ id: null, title: '不放入笔记本' })
  return targets
})

function openMoveDialog() {
  if (!moveTargets.value.length) {
    uni.showToast({ title: '先去新建一个笔记本', icon: 'none' })
    return
  }
  moveDialog.value = { visible: true, moving: false }
}

async function confirmMove(target) {
  if (moveDialog.value.moving) return
  moveDialog.value.moving = true
  try {
    const saved = await moveNote(noteId.value, target.id)
    note.value = { ...note.value, bookId: saved.bookId }
    moveDialog.value.visible = false
    uni.showToast({ title: '已移动', icon: 'success' })
  } catch (cause) {
    error.value = cause.message
  } finally {
    moveDialog.value.moving = false
  }
}

async function exportCurrent() {
  try {
    const format = await new Promise((resolve, reject) => {
      uni.showActionSheet({
        itemList: ['Markdown 文件 (.md)', '网页文件 (.html)', '纯文本 (.txt)'],
        success: (result) => resolve(['md', 'html', 'txt'][result.tapIndex] || 'md'),
        fail: () => reject(new Error('cancel')),
      })
    })
    await exportAndSave(noteExportPath(noteId.value, format), `${note.value.title}.md`)
    uni.showToast({ title: '已导出', icon: 'success' })
  } catch (cause) {
    if (cause && cause.message === 'cancel') return
    error.value = cause.message
  }
}

// ---------- 链接处理 ----------
function onLinkTap(event) {
  const href = (event && event.detail && event.detail.attrs && event.detail.attrs.href) || ''
  if (!href) return
  const fileMatch = href.match(/^\/api\/files\/(\d+)\/download$/)
  if (fileMatch) {
    // 附件（doc/md/txt 等）跳转到预览页；预览页里也能下载。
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

function goBack() {
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
  } else {
    uni.switchTab({ url: '/pages/notes/notes' })
  }
}
</script>

<template>
  <view class="note-page">
    <view v-if="loading" class="note-empty">
      <text>正在加载…</text>
    </view>

    <!-- 阅读模式 -->
    <view v-else-if="mode === 'view' && note" class="note-view">
      <text class="note-meta">{{ bookTitle }} · 更新于 {{ formatDate(note.updatedAt) }}</text>
      <text class="note-title">{{ note.title }}</text>
      <view class="note-body">
        <mp-html :content="renderedNote" :domain="serverBase" :tag-style="markdownTagStyle" @linktap="onLinkTap" />
      </view>
      <view class="note-actions">
        <view class="action-primary" @click="startEdit"><text>编辑</text></view>
        <view class="action-danger" @click="confirmRemove"><text>删除</text></view>
      </view>
      <view class="note-actions secondary">
        <view class="action-ghost" @click="openMoveDialog"><text>移动到笔记本</text></view>
        <view class="action-ghost" @click="exportCurrent"><text>导出</text></view>
      </view>
    </view>

    <!-- 编辑模式 -->
    <view v-else-if="mode === 'edit'" class="note-editor">
      <view class="field">
        <text class="field-label">标题</text>
        <input v-model="draft.title" class="field-input" :maxlength="255" placeholder="给笔记起个标题" placeholder-class="field-placeholder">
      </view>

      <view class="field">
        <text class="field-label">编写方式</text>
        <view class="type-switch">
          <view class="type-option" :class="{ active: !isRich }" @click="switchType('markdown')">
            <text>Markdown</text>
          </view>
          <view class="type-option" :class="{ active: isRich }" @click="switchType('richtext')">
            <text>富文本备忘录</text>
          </view>
        </view>
        <text v-if="!canPickType" class="field-hint">笔记创建后编写方式固定，不可切换</text>
      </view>

      <view class="editor-tabs">
        <view class="tab" :class="{ active: editorTab === 'write' }" @click="editorTab = 'write'"><text>编辑</text></view>
        <view class="tab" :class="{ active: editorTab === 'preview' }" @click="editorTab = 'preview'"><text>预览</text></view>
      </view>

      <view v-show="editorTab === 'write'" class="editor-write">
        <view v-if="isRich" class="toolbar">
          <view class="tool bold" @click="formatRich('bold')"><text>B</text></view>
          <view class="tool italic" @click="formatRich('italic')"><text>I</text></view>
          <view class="tool underline" @click="formatRich('underline')"><text>U</text></view>
          <view class="tool strike" @click="formatRich('strike')"><text>S</text></view>
          <view class="tool" @click="formatRich('header', 'H2')"><text>H2</text></view>
          <view class="tool" @click="formatRich('list', 'bullet')"><text>≡</text></view>
          <view class="tool" @click="formatRich('list', 'ordered')"><text>1.</text></view>
          <view class="tool" @click="formatRich('align', 'center')"><text>⇔</text></view>
          <view class="tool" @click="richUndo"><text>↶</text></view>
          <view class="tool" @click="richRedo"><text>↷</text></view>
          <view class="tool file-tool" :class="{ disabled: uploadingImage }" @click="chooseImage">
            <text>{{ uploadingImage ? '上传中…' : '▧ 图片' }}</text>
          </view>
        </view>
        <view v-else class="toolbar">
          <view class="tool" @click="insertMarkdown('## ', '', '标题')"><text>H2</text></view>
          <view class="tool" @click="insertMarkdown('**', '**', '粗体文字')"><text class="bold">B</text></view>
          <view class="tool" @click="insertMarkdown('- ', '', '列表项')"><text>≡</text></view>
          <view class="tool" @click="insertMarkdown('> ', '', '引用内容')"><text>❞</text></view>
          <view class="tool" @click="insertMarkdown('`', '`', '代码')"><text>&lt;/&gt;</text></view>
          <view class="tool" @click="insertMarkdown('[', '](https://)', '链接文字')"><text>↗</text></view>
          <view class="tool file-tool" :class="{ disabled: uploadingImage || uploadingFile }" @click="chooseImage">
            <text>{{ uploadingImage ? '上传中…' : '▧ 图片' }}</text>
          </view>
          <view class="tool file-tool" :class="{ disabled: uploadingImage || uploadingFile }" @click="chooseFile">
            <text>{{ uploadingFile ? '上传中…' : '⇩ 附件' }}</text>
          </view>
        </view>

        <editor
          v-if="isRich"
          id="note-rich-editor"
          class="rich-editor"
          placeholder="记点什么…"
          @ready="onEditorReady"
          @input="onEditorInput"
        />
        <textarea
          v-else
          v-model="draft.content"
          class="editor-textarea"
          :maxlength="-1"
          placeholder="# 标题&#10;&#10;从这里开始写 Markdown…"
          placeholder-class="field-placeholder"
          @input="trackCursor"
          @blur="trackCursor"
        />
      </view>

      <view v-show="editorTab === 'preview'" class="editor-preview">
        <mp-html :content="renderedDraft" :domain="serverBase" :tag-style="markdownTagStyle" @linktap="onLinkTap" />
      </view>

      <text class="editor-help">{{ editorHelp }}</text>

      <text v-if="error" class="editor-error">{{ error }}</text>

      <view class="note-actions">
        <view class="action-primary" :class="{ disabled: saving || uploadingImage || uploadingFile }" @click="save">
          <text>{{ saving ? '保存中…' : '保存笔记' }}</text>
        </view>
        <view class="action-ghost" @click="cancelEdit"><text>取消</text></view>
      </view>
    </view>

    <view v-else class="note-empty">
      <text v-if="error">{{ error }}</text>
      <text v-else>这篇笔记不存在，可能已被删除。</text>
      <view class="action-ghost back" @click="goBack"><text>返回</text></view>
    </view>

    <!-- 移动到笔记本弹窗 -->
    <view v-if="moveDialog.visible" class="dialog-mask" @click="moveDialog.visible = false">
      <view class="dialog" @click.stop>
        <text class="dialog-title">移动到笔记本</text>
        <text class="dialog-hint">「{{ note ? note.title : '' }}」要归入哪里？</text>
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
  </view>
</template>

<style scoped>
.note-page {
  padding: 24rpx 32rpx 80rpx;
}

.note-empty {
  background: #ffffff;
  border: 1px dashed #d8e2dc;
  border-radius: 24rpx;
  padding: 80rpx 32rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 20rpx;
  color: #858f8b;
}

.note-view {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 36rpx 32rpx;
  display: flex;
  flex-direction: column;
}

.note-meta {
  font-size: 22rpx;
  color: #aebbb4;
  margin-bottom: 12rpx;
}

.note-title {
  font-size: 40rpx;
  font-weight: 700;
  color: #252b30;
  line-height: 1.4;
  margin-bottom: 24rpx;
}

.note-body {
  color: #43504b;
  font-size: 28rpx;
  word-break: break-word;
}

.note-actions {
  display: flex;
  gap: 20rpx;
  margin-top: 40rpx;
}

.note-actions.secondary {
  margin-top: 16rpx;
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

.action-ghost.back {
  margin-top: 10rpx;
  min-width: 240rpx;
  flex: none;
  padding: 0 40rpx;
}

.note-editor {
  background: #ffffff;
  border: 1px solid #e9eeea;
  border-radius: 24rpx;
  padding: 36rpx 32rpx;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 12rpx;
  margin-bottom: 28rpx;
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

.type-switch {
  display: flex;
  gap: 12rpx;
}

.type-option {
  padding: 14rpx 28rpx;
  border: 1px solid #e8ece9;
  border-radius: 16rpx;
  background: #fbfcfb;
  color: #5a7565;
  font-size: 26rpx;
}

.type-option.active {
  border-color: #21594d;
  background: #eaf3ed;
  color: #24604e;
  font-weight: 600;
}

.field-hint {
  font-size: 20rpx;
  color: #9ca6a1;
}

.editor-tabs {
  display: flex;
  gap: 12rpx;
  margin-bottom: 20rpx;
}

.tab {
  padding: 12rpx 32rpx;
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
  margin-bottom: 16rpx;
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

.tool.italic {
  font-style: italic;
}

.tool.underline {
  text-decoration: underline;
}

.tool.strike {
  text-decoration: line-through;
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
  height: 560rpx;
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

.rich-editor {
  width: 100%;
  height: 560rpx;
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
.rich-editor {
  height: 62vh;
  min-height: 320rpx;
  resize: vertical;
  overflow: auto;
}
/* #endif */

.editor-preview {
  min-height: 300rpx;
  padding: 24rpx;
  border: 1px solid #e8ece9;
  border-radius: 16rpx;
  background: #fbfcfb;
  color: #43504b;
  font-size: 28rpx;
  word-break: break-word;
}

.editor-help {
  display: block;
  margin-top: 16rpx;
  font-size: 20rpx;
  color: #9ca6a1;
}

.editor-error {
  display: block;
  margin-top: 16rpx;
  font-size: 24rpx;
  color: #b04a3e;
  background: #faeee9;
  border-radius: 12rpx;
  padding: 16rpx 20rpx;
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

.dialog-button.ghost {
  background: #f4f7f4;
  color: #5a7565;
}
</style>
