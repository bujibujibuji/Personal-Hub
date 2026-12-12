// 日常（私人朋友圈）CRUD API。
import { apiJson } from './request'

export function listMoments() {
  return apiJson('/api/moments')
}

export function createMoment(moment) {
  return apiJson('/api/moments', { method: 'POST', data: moment })
}

export function deleteMoment(id) {
  return apiJson(`/api/moments/${id}`, { method: 'DELETE' })
}
