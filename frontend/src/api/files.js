// 文件模式：文件库列表与删除；上传/预览/下载复用 uploads.js 里的接口。
import { apiJson } from './request'

export function listFiles() {
  return apiJson('/api/files')
}

export function deleteFile(id) {
  return apiJson(`/api/files/${id}`, { method: 'DELETE' })
}
