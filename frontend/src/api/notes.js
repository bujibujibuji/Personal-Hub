// 笔记 CRUD 与导出 API。
import { apiJson } from './request'

// filter: { bookId } 按笔记本筛选 / { unfiled: true } 只看未分类 / 缺省为全部
export function listNotes(filter = {}) {
  const params = []
  if (filter.bookId != null) params.push(`bookId=${filter.bookId}`)
  if (filter.unfiled) params.push('unfiled=true')
  const query = params.length ? `?${params.join('&')}` : ''
  return apiJson(`/api/notes${query}`)
}

export function getNote(id) {
  return apiJson(`/api/notes/${id}`)
}

// note 可带 bookId：新建时直接归入对应笔记本。
export function createNote(note) {
  return apiJson('/api/notes', { method: 'POST', data: note })
}

export function updateNote(id, note) {
  return apiJson(`/api/notes/${id}`, { method: 'PUT', data: note })
}

// 移动笔记到别的笔记本；bookId 传 null 表示移回「未分类」。
export function moveNote(id, bookId) {
  return apiJson(`/api/notes/${id}/book`, { method: 'PUT', data: { bookId } })
}

export function deleteNote(id) {
  return apiJson(`/api/notes/${id}`, { method: 'DELETE' })
}

// 导出地址（配合 api/exporter.js 下载打开）；format：md / html / txt
export function noteExportPath(id, format) {
  return `/api/notes/${id}/export?format=${format}`
}

// 导出全部笔记或仅未分类笔记的合并文件。
export function allNotesExportPath(format, unfiled = false) {
  return `/api/notes/export?format=${format}${unfiled ? '&unfiled=true' : ''}`
}
