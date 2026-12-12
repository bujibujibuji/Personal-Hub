// 选择文档文件（pdf/ppt/docx 等）：H5 用 uni.chooseFile；App 端官方不支持 chooseFile，
// 借助 plus.android（Native.js）调起系统文件选择器，无需原生插件。
import { IS_H5 } from '../api/request'

// H5 选择器的扩展名过滤；App 端系统选择器按 */* 打开，由用户自选。
const DOCUMENT_EXTENSIONS = ['.pdf', '.ppt', '.pptx', '.doc', '.docx', '.xls', '.xlsx', '.md', '.markdown', '.txt']
// Android startActivityForResult 的请求码，回调里用它过滤结果。
const REQUEST_CODE = 2001

export function chooseDocument() {
  // #ifdef APP-PLUS
  return chooseApp()
  // #endif
  // #ifndef APP-PLUS
  return chooseH5()
  // #endif
}

// ---------- H5 ----------
function chooseH5() {
  return new Promise((resolve, reject) => {
    if (typeof uni.chooseFile !== 'function') {
      reject(new Error('当前平台暂不支持选择文件。'))
      return
    }
    uni.chooseFile({
      count: 1,
      extension: DOCUMENT_EXTENSIONS,
      success: (result) => {
        const filePath = result.tempFilePaths && result.tempFilePaths[0]
        if (!filePath) {
          reject(new Error('cancel'))
          return
        }
        const info = (result.tempFiles && result.tempFiles[0]) || {}
        resolve({ filePath, name: info.name || '', size: info.size || 0, copied: false })
      },
      fail: () => reject(new Error('cancel')),
    })
  })
}

// ---------- App（Android）----------
// 只支持 Android；iOS 选择任意文件需要原生插件，不在本应用范围内。
function chooseApp() {
  return new Promise((resolve, reject) => {
    if (typeof plus === 'undefined' || !plus.android) {
      reject(new Error('当前设备暂不支持选择文件，请使用网页版上传。'))
      return
    }
    const main = plus.android.runtimeMainActivity()
    const Intent = plus.android.importClass('android.content.Intent')
    const Activity = plus.android.importClass('android.app.Activity')
    const intent = new Intent(Intent.ACTION_GET_CONTENT)
    intent.addCategory(Intent.CATEGORY_OPENABLE)
    intent.setType('*/*')
    // 回调绑定在主 Activity 上；再次选择时会覆盖旧回调。
    main.onActivityResult = (requestCode, resultCode, data) => {
      if (requestCode !== REQUEST_CODE) return
      try {
        if (resultCode !== Activity.RESULT_OK || !data) {
          reject(new Error('cancel'))
          return
        }
        resolve(extractAppFile(main, data))
      } catch (cause) {
        reject(new Error('读取所选文件失败，请重试或使用网页版上传。'))
      }
    }
    main.startActivityForResult(intent, REQUEST_CODE)
  })
}

// 从返回的 content:// Uri 取出可上传的本地路径与文件信息。
function extractAppFile(main, data) {
  const uri = data.getData()
  if (!uri) throw new Error('未获取到所选文件')
  plus.android.importClass(uri)
  const contentResolver = main.getContentResolver()
  plus.android.importClass(contentResolver)
  const meta = queryMeta(contentResolver, uri)
  // 多数本地文件能查到真实路径；云盘等只给 Uri 的场景复制到缓存目录再上传。
  const path = queryDataPath(contentResolver, uri)
  return {
    filePath: path || copyToCache(main, contentResolver, uri, meta.name),
    name: meta.name,
    size: meta.size,
    copied: !path,
  }
}

// 从内容提供方读取展示名与大小。
function queryMeta(contentResolver, uri) {
  const cursor = contentResolver.query(uri, ['_display_name', '_size'], null, null, null)
  plus.android.importClass(cursor)
  let name = ''
  let size = 0
  if (cursor !== null && cursor.moveToFirst()) {
    const nameIndex = cursor.getColumnIndex('_display_name')
    if (nameIndex >= 0) name = String(cursor.getString(nameIndex) || '')
    const sizeIndex = cursor.getColumnIndex('_size')
    if (sizeIndex >= 0) size = Number(cursor.getLong(sizeIndex) || 0)
    cursor.close()
  }
  if (!name) name = `file-${Date.now()}`
  return { name, size }
}

function queryDataPath(contentResolver, uri) {
  const cursor = contentResolver.query(uri, ['_data'], null, null, null)
  plus.android.importClass(cursor)
  let path = ''
  if (cursor !== null && cursor.moveToFirst()) {
    const index = cursor.getColumnIndex('_data')
    if (index >= 0) path = String(cursor.getString(index) || '')
    cursor.close()
  }
  return path
}

// Uri 不带真实路径时，把文件流复制到应用缓存目录（Android 8+ 的 java.nio 实现）。
function copyToCache(main, contentResolver, uri, name) {
  const Files = plus.android.importClass('java.nio.file.Files')
  const Paths = plus.android.importClass('java.nio.file.Paths')
  const inputStream = contentResolver.openInputStream(uri)
  plus.android.importClass(inputStream)
  if (!inputStream) throw new Error('无法读取所选文件')
  const cacheDir = main.getExternalCacheDir() || main.getCacheDir()
  plus.android.importClass(cacheDir)
  const target = Paths.get(cacheDir.getAbsolutePath(), name)
  try {
    Files.copy(inputStream, target)
  } finally {
    inputStream.close()
  }
  return String(target.toString())
}

// 上传成功后清理复制到缓存的临时文件；copied 为 false（真实路径）时不做处理。
export function cleanupPickedFile(picked) {
  // #ifdef APP-PLUS
  if (!picked || !picked.copied || typeof plus === 'undefined' || !plus.android) return
  try {
    const File = plus.android.importClass('java.io.File')
    new File(picked.filePath).delete()
  } catch { /* 缓存文件清理失败可忽略，系统会随缓存目录回收 */ }
  // #endif
}
