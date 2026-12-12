// 导出文件：把后端生成的导出文件保存到设备。
// App 端与附件下载一致：下载后调系统预览打开，可通过分享菜单另存或分享；
// H5 端用浏览器下载（fetch + blob），保留后端给出的文件名。
import { absoluteUrl } from './request'
import { downloadAndOpen } from './uploads'

export function exportAndSave(path, fallbackName) {
  // #ifdef H5
  return h5Export(path, fallbackName)
  // #endif
  // #ifndef H5
  return downloadAndOpen(path)
  // #endif
}

async function h5Export(path, fallbackName) {
  const response = await fetch(absoluteUrl(path), { credentials: 'include' })
  if (!response.ok) throw new Error('导出失败，请稍后重试。')
  const blob = await response.blob()
  const name = fileNameFrom(response.headers.get('content-disposition')) || fallbackName
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = name
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  setTimeout(() => URL.revokeObjectURL(url), 3000)
}

// 优先取 RFC 5987 的 filename*（支持中文文件名），退回普通 filename。
function fileNameFrom(disposition) {
  if (!disposition) return ''
  const utf8 = disposition.match(/filename\*=UTF-8''([^;]+)/i)
  if (utf8) {
    try {
      return decodeURIComponent(utf8[1])
    } catch {
      return ''
    }
  }
  const plain = disposition.match(/filename="?([^";]+)"?/i)
  return plain ? plain[1] : ''
}
