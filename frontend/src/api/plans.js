// 计划模式 API：计划本、节点树、计划清单、专注记录与 AI 拆解。
import { apiJson } from './request'

// ---------- 计划本 ----------
export function listBooks() {
  return apiJson('/api/plan-books')
}

export function getBook(id) {
  return apiJson(`/api/plan-books/${id}`)
}

export function createBook(title) {
  return apiJson('/api/plan-books', { method: 'POST', data: { title } })
}

export function renameBook(id, title) {
  return apiJson(`/api/plan-books/${id}`, { method: 'PUT', data: { title } })
}

export function deleteBook(id) {
  return apiJson(`/api/plan-books/${id}`, { method: 'DELETE' })
}

// ---------- 回收站 ----------
export function listTrash(bookId) {
  return apiJson(`/api/plan-books/${bookId}/trash`)
}

export function emptyTrash(bookId) {
  return apiJson(`/api/plan-books/${bookId}/trash/empty`, { method: 'POST' })
}

// ---------- 计划节点 ----------
export function listNodes(bookId) {
  return apiJson(`/api/plans/book/${bookId}/nodes`)
}

export function getPlan(id) {
  return apiJson(`/api/plans/${id}`)
}

export function createPlan(payload) {
  return apiJson('/api/plans', { method: 'POST', data: payload })
}

// 部分更新：只传需要修改的字段，日期用 clearStartDate / clearDueDate 清除。
export function updatePlan(id, payload) {
  return apiJson(`/api/plans/${id}`, { method: 'PUT', data: payload })
}

export function movePlan(id, direction) {
  return apiJson(`/api/plans/${id}/move`, { method: 'POST', data: { direction } })
}

export function deletePlan(id) {
  return apiJson(`/api/plans/${id}`, { method: 'DELETE' })
}

export function restorePlan(id) {
  return apiJson(`/api/plans/${id}/restore`, { method: 'POST' })
}

export function purgePlan(id) {
  return apiJson(`/api/plans/${id}/purge`, { method: 'DELETE' })
}

// ---------- 计划清单 ----------
export function addChecklistItem(planId, content) {
  return apiJson(`/api/plans/${planId}/items`, { method: 'POST', data: { content } })
}

export function updateChecklistItem(itemId, payload) {
  return apiJson(`/api/plans/items/${itemId}`, { method: 'PUT', data: payload })
}

export function deleteChecklistItem(itemId) {
  return apiJson(`/api/plans/items/${itemId}`, { method: 'DELETE' })
}

// ---------- 专注记录 ----------
export function addFocusLog(planId, minutes) {
  return apiJson(`/api/plans/${planId}/focus`, { method: 'POST', data: { minutes } })
}

// ---------- AI 拆解 ----------
export function aiBreakdown(planId, hint) {
  return apiJson(`/api/plans/${planId}/ai-breakdown`, { method: 'POST', data: { hint }, timeout: 70000 })
}
