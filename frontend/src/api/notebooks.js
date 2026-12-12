// 笔记本（一组笔记的容器）API。
import { apiJson } from './request'

export function listNoteBooks() {
  return apiJson('/api/note-books')
}

export function getNoteBook(id) {
  return apiJson(`/api/note-books/${id}`)
}

export function createNoteBook(title) {
  return apiJson('/api/note-books', { method: 'POST', data: { title } })
}

export function renameNoteBook(id, title) {
  return apiJson(`/api/note-books/${id}`, { method: 'PUT', data: { title } })
}

// 删除笔记本：里面的笔记会移回「未分类」，不会丢失。
export function deleteNoteBook(id) {
  return apiJson(`/api/note-books/${id}`, { method: 'DELETE' })
}

// 导出地址（配合 api/exporter.js 下载打开）；format：md / html / txt
export function noteBookExportPath(id, format) {
  return `/api/note-books/${id}/export?format=${format}`
}
