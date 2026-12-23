<template>
  <div class="file-page">
    <el-card v-loading="deleting" element-loading-text="正在删除文件及 MinIO 对象...">
      <el-form :inline="true" @submit.prevent>
        <el-form-item>
          <el-input v-model="filterTitle" placeholder="搜索标题" clearable style="width: 200px" @keyup.enter="refresh" @clear="refresh" />
        </el-form-item>
        <el-form-item>
          <el-input v-model="filterFileName" placeholder="搜索文件名" clearable style="width: 200px" @keyup.enter="refresh" @clear="refresh" />
        </el-form-item>
        <el-form-item>
          <el-input v-model="filterSource" placeholder="搜索源地址" clearable style="width: 240px" @keyup.enter="refresh" @clear="refresh" />
        </el-form-item>
        <el-form-item>
          <el-input v-model="filterReferrer" placeholder="搜索来源地址" clearable style="width: 240px" @keyup.enter="refresh" @clear="refresh" />
        </el-form-item>
        <el-form-item>
          <el-select v-model="filterCategory" placeholder="全部分类" clearable style="width: 140px" @change="refresh">
            <el-option label="HTML" value="html" />
            <el-option label="JavaScript" value="js" />
            <el-option label="CSS" value="css" />
            <el-option label="图片" value="image" />
            <el-option label="文档" value="document" />
            <el-option label="文件" value="file" />
            <el-option label="其他" value="other" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select v-model="filterSpider" placeholder="全部爬虫" clearable filterable style="width: 160px" @change="syncSpiderFilter">
            <el-option v-for="spider in spiders" :key="spider.id" :label="spider.name" :value="spider.id" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="deleting" @click="openUploadDialog">
            <el-icon><Upload /></el-icon>上传文件
          </el-button>
          <el-button type="primary" :disabled="deleting" @click="refresh">
            <el-icon><Refresh /></el-icon>刷新
          </el-button>
          <el-button :disabled="deleting" @click="resetFilters">重置</el-button>
        </el-form-item>
        <el-form-item>
          <el-button type="danger" plain :disabled="deleting || selectedRows.length === 0" @click="removeSelected">
            批量删除<span v-if="selectedRows.length">（{{ selectedRows.length }}）</span>
          </el-button>
        </el-form-item>
        <el-form-item>
          <el-button type="danger" plain :disabled="deleting || !hasFilters" @click="removeByCondition">删除筛选结果</el-button>
        </el-form-item>
      </el-form>

      <div class="table-scroll-wrapper">
      <el-table :data="tableData" v-loading="loading" stripe @selection-change="selectedRows = $event" resizable border>
        <el-table-column type="selection" width="48"  resizable />
        <el-table-column prop="title" label="标题" min-width="500" show-overflow-tooltip resizable />
        <el-table-column label="源地址" min-width="600" show-overflow-tooltip resizable>
          <template #default="{ row }">
            <el-link v-if="row.source" :href="row.source" target="_blank" rel="noopener noreferrer" type="primary">
              {{ row.source }}
            </el-link>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="来源地址" min-width="600" show-overflow-tooltip resizable>
          <template #default="{ row }">
            <el-link v-if="row.referrer" :href="row.referrer" target="_blank" rel="noopener noreferrer" type="primary">
              {{ row.referrer }}
            </el-link>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column prop="crawlerName" label="所属爬虫" min-width="140" show-overflow-tooltip resizable>
          <template #default="{ row }">
            <a v-if="row.crawlerName" class="crawler-link" href="javascript:void(0)" @click="goToSpider(row)">{{ row.crawlerName }}</a>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column prop="category" label="分类" min-width="100" resizable>
          <template #default="{ row }">{{ categoryLabel(row.category) }}</template>
        </el-table-column>
        <el-table-column prop="fileSize" label="大小" min-width="110" resizable>
          <template #default="{ row }">{{ formatSize(row.fileSize) }}</template>
        </el-table-column>
        <el-table-column prop="contentType" label="类型" min-width="160" show-overflow-tooltip  resizable />
        <el-table-column prop="createTime" label="上传时间" min-width="170" resizable>
          <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
        </el-table-column>
        <el-table-column prop="fileName" label="文件名" min-width="200" show-overflow-tooltip  resizable />
        <el-table-column prop="objectName" label="对象名" min-width="200" show-overflow-tooltip  resizable />
        <el-table-column prop="bucket" label="存储桶" min-width="120"  resizable />
        <el-table-column label="操作" width="70" fixed="right" align="center" resizable>
          <template #default="{ row }">
            <TableRowActions :items="getRowActions(row)" @command="command => handleRowAction(command, row)" />
          </template>
        </el-table-column>
      </el-table>
      </div>

      <div class="pagination">
        <el-pagination
          v-model:current-page="page.current"
          v-model:page-size="page.size"
          :total="page.total"
          :page-sizes="[10, 15, 20, 50, 100]"
          layout="total, sizes, prev, pager, next, jumper"
          @size-change="loadData"
          @current-change="loadData"
        />
      </div>
    </el-card>

    <el-dialog v-model="previewVisible" :title="previewRow?.title || '图片预览'" width="820px" @closed="clearPreview">
      <div v-loading="previewLoading" class="preview-body">
        <el-image
          v-if="previewUrl && !previewError"
          :src="previewUrl"
          :alt="previewRow?.fileName || '图片预览'"
          fit="contain"
          class="preview-image"
          :preview-src-list="[previewUrl]"
          preview-teleported
          hide-on-click-modal
          @error="previewError = true"
        />
        <el-empty v-else-if="previewError" description="图片加载失败，请重新尝试" />
        <el-empty v-else description="暂无预览内容" />
      </div>
      <div v-if="previewRow && !previewError" class="preview-meta">
        <span>{{ previewRow.fileName || previewRow.objectName }}</span>
        <el-button link type="primary" size="small" @click="download(previewRow)">下载原图</el-button>
      </div>
    </el-dialog>

    <ContentPreviewDialog
      v-model:visible="htmlPreviewVisible"
      :title="htmlPreviewTitle"
      :html="htmlPreviewHtml"
      :source="htmlPreviewSource"
      :loading="htmlPreviewLoading"
      :source-url="htmlPreviewBaseUrl"
      v-model:localize="htmlLocalizeResources"
      v-model:show-source="htmlShowSource"
      @localize-change="toggleHtmlLocalize"
      @closed="clearHtmlPreview"
    />

    <MarkdownPreviewDialog
      v-model:visible="mdPreviewVisible"
      :title="mdPreviewTitle"
      :source="mdPreviewSource"
      :loading="mdPreviewLoading"
    />

    <el-dialog v-model="pdfPreviewVisible" :title="pdfPreviewRow?.title || pdfPreviewRow?.fileName || 'PDF 预览'" width="80%" top="5vh" destroy-on-close @closed="clearPdfPreview">
      <div v-if="pdfPreviewUrl" class="pdf-preview-body">
        <iframe class="pdf-preview-frame" :src="pdfPreviewUrl" title="PDF 预览"></iframe>
      </div>
      <div v-if="pdfPreviewRow" class="preview-meta">
        <span>{{ pdfPreviewRow.fileName || pdfPreviewRow.objectName }}</span>
        <div class="preview-meta-actions">
          <el-button link type="primary" size="small" @click="openPdfInNewTab">新窗口打开</el-button>
          <el-button link type="primary" size="small" @click="download(pdfPreviewRow)">下载</el-button>
        </div>
      </div>
    </el-dialog>

    <el-dialog v-model="uploadDialogVisible" title="上传文件" width="560px" :close-on-click-modal="false" @closed="resetUploadForm">
      <el-form label-width="90px" @submit.prevent>
        <el-form-item label="选择文件">
          <el-upload
            v-model:file-list="uploadFileList"
            :auto-upload="false"
            :multiple="true"
            :limit="20"
            accept=".pdf,.md,.markdown"
            :on-exceed="handleUploadExceed"
          >
            <el-button><el-icon><Upload /></el-icon>选择文件</el-button>
            <template #tip>
              <div class="upload-tip">支持 PDF、Markdown（.pdf / .md / .markdown）格式，单个文件不超过 100MB，一次最多 20 个</div>
            </template>
          </el-upload>
        </el-form-item>
        <el-form-item label="所属爬虫">
          <el-select v-model="uploadSpiderId" placeholder="可选：关联到指定爬虫" clearable filterable style="width: 100%">
            <el-option v-for="spider in spiders" :key="spider.id" :label="spider.name" :value="spider.id" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="uploadDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="uploading" :disabled="uploadFileList.length === 0" @click="submitUpload">
          开始上传<span v-if="uploadFileList.length">（{{ uploadFileList.length }}）</span>
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted, onUnmounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type UploadUserFile } from 'element-plus'
import { confirm } from '@/utils/confirm'
import { Refresh, View, Download, Delete, Upload } from '@element-plus/icons-vue'
import { filePage, fileUpload, spiderPage } from '@/api'
import request from '@/api/request'
import { resolvePreviewHtml } from '@/utils/previewHtml'
import { formatDateTime } from '@/utils/dateTime'
import TableRowActions from '@/components/TableRowActions.vue'
import ContentPreviewDialog from '@/components/ContentPreviewDialog.vue'
import MarkdownPreviewDialog from '@/components/MarkdownPreviewDialog.vue'

const route = useRoute()
const router = useRouter()
const loading = ref(false)
const tableData = ref<any[]>([])
const selectedRows = ref<any[]>([])
const filterCategory = ref('')
const filterSpider = ref<number | null>(null)
const filterFileName = ref('')
const filterTitle = ref('')
const filterSource = ref('')
const filterReferrer = ref('')
const spiders = ref<any[]>([])
const page = reactive({ current: 1, size: 15, total: 0 })
const previewVisible = ref(false)
const previewLoading = ref(false)
const previewUrl = ref('')
const previewRow = ref<any>(null)
const previewError = ref(false)
const deleting = ref(false)

// HTML 预览
const htmlPreviewVisible = ref(false)
const htmlPreviewLoading = ref(false)
const htmlPreviewTitle = ref('')
const htmlPreviewHtml = ref('')
const htmlPreviewSource = ref('')
const htmlPreviewBaseUrl = ref('')
const htmlLocalizeResources = ref(true)
const htmlShowSource = ref(false)

// 上传文档（PDF / Markdown）
const uploadDialogVisible = ref(false)
const uploadFileList = ref<UploadUserFile[]>([])
const uploadSpiderId = ref<number | null>(null)
const uploading = ref(false)

// PDF 预览（浏览器内置 PDF 阅读器，iframe 内联展示）
const pdfPreviewVisible = ref(false)
const pdfPreviewRow = ref<any>(null)
const pdfPreviewUrl = computed(() => {
  const row = pdfPreviewRow.value
  if (!row) return ''
  return `/api/file/preview?bucket=${encodeURIComponent(row.bucket)}&objectName=${encodeURIComponent(row.objectName)}`
})

// Markdown 预览（拉取原文后前端渲染）
const mdPreviewVisible = ref(false)
const mdPreviewLoading = ref(false)
const mdPreviewTitle = ref('')
const mdPreviewSource = ref('')

const hasFilters = computed(() => Boolean(filterCategory.value || filterSpider.value || filterFileName.value.trim()
  || filterTitle.value.trim() || filterSource.value.trim() || filterReferrer.value.trim()))

const categoryLabel = (category: string) => ({
  html: 'HTML',
  js: 'JavaScript',
  css: 'CSS',
  image: '图片',
  document: '文档',
  file: '文件',
  other: '其他'
}[category] || category || '-')

const formatSize = (bytes: number) => {
  if (!bytes && bytes !== 0) return '-'
  if (bytes < 1024) return bytes + ' B'
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB'
  if (bytes < 1024 * 1024 * 1024) return (bytes / 1024 / 1024).toFixed(1) + ' MB'
  return (bytes / 1024 / 1024 / 1024).toFixed(1) + ' GB'
}

const loadData = async () => {
  loading.value = true
  try {
    const params: any = { current: page.current, size: page.size }
    if (filterCategory.value) params.category = filterCategory.value
    if (filterSpider.value) params.spiderId = filterSpider.value
    if (filterFileName.value.trim()) params.fileName = filterFileName.value.trim()
    if (filterTitle.value.trim()) params.title = filterTitle.value.trim()
    if (filterSource.value.trim()) params.source = filterSource.value.trim()
    if (filterReferrer.value.trim()) params.referrer = filterReferrer.value.trim()
    const res: any = await filePage(params)
    tableData.value = res?.data?.records || []
    page.total = res?.data?.total || 0
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
}

const refresh = () => {
  page.current = 1
  loadData()
}

const syncSpiderFilter = () => {
  const currentSpiderId = Array.isArray(route.query.spiderId)
    ? route.query.spiderId[0]
    : route.query.spiderId
  const nextSpiderId = filterSpider.value ? String(filterSpider.value) : undefined
  if (currentSpiderId === nextSpiderId) {
    refresh()
    return
  }
  router.replace({
    query: {
      ...route.query,
      spiderId: nextSpiderId
    }
  })
}

const resetFilters = () => {
  filterTitle.value = ''
  filterFileName.value = ''
  filterSource.value = ''
  filterReferrer.value = ''
  filterCategory.value = ''
  filterSpider.value = null
  syncSpiderFilter()
}

// 跳转爬虫页并带上爬虫 ID 和名字
const goToSpider = (row: any) => {
  const query: Record<string, string> = {}
  if (row.spiderId) query.spiderId = String(row.spiderId)
  if (row.crawlerName) query.keyword = row.crawlerName
  router.push({ path: '/spider', query })
}

const download = (row: any) => {
  const url = `/api/file/download?bucket=${encodeURIComponent(row.bucket)}&objectName=${encodeURIComponent(row.objectName)}`
  window.open(url, '_blank')
}

const canPreviewImage = (row: any) => row.category === 'image' || row.contentType?.startsWith('image/')
const canPreviewHtml = (row: any) => row.category === 'html' || row.contentType?.includes('html')

const rowExtension = (row: any): string => {
  const name = String(row.fileName || row.objectName || '')
  return name.includes('.') ? name.substring(name.lastIndexOf('.') + 1).toLowerCase() : ''
}
const canPreviewPdf = (row: any) => rowExtension(row) === 'pdf' || row.contentType === 'application/pdf'
const canPreviewMarkdown = (row: any) => ['md', 'markdown'].includes(rowExtension(row)) || row.contentType === 'text/markdown'

const getRowActions = (row: any) => [
  ...(canPreviewImage(row) ? [{ command: 'previewImage', label: '预览', icon: View }] : []),
  ...(canPreviewHtml(row) ? [{ command: 'previewHtml', label: '预览', icon: View }] : []),
  ...(canPreviewPdf(row) ? [{ command: 'previewPdf', label: '预览', icon: View }] : []),
  ...(canPreviewMarkdown(row) ? [{ command: 'previewMarkdown', label: '预览', icon: View }] : []),
  { command: 'download', label: '下载', icon: Download },
  { command: 'delete', label: '删除', icon: Delete, disabled: deleting.value, danger: true }
]

const preview = async (row: any) => {
  previewRow.value = row
  previewVisible.value = true
  previewLoading.value = true
  previewError.value = false
  try {
    const response: any = await request.get('/file/image', {
      params: { bucket: row.bucket, objectName: row.objectName },
      responseType: 'blob'
    })
    const blob = response instanceof Blob ? response : response.data
    previewUrl.value = URL.createObjectURL(blob)
  } catch (e) {
    console.error(e)
  } finally {
    previewLoading.value = false
  }
}

const clearPreview = () => {
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = ''
  previewRow.value = null
  previewError.value = false
}

const deleteRows = async (rows: any[]) => {
  await Promise.all(rows.map(row => request.delete('/file', {
    params: { bucket: row.bucket, objectName: row.objectName }
  })))
}

const remove = async (row: any) => {
  try {
    if (!await confirm('确定删除该文件？', { danger: true })) return
    deleting.value = true
    await request.delete('/file', {
      params: { bucket: row.bucket, objectName: row.objectName }
    })
    ElMessage.success('删除成功')
    loadData()
  } catch (e: any) {
    if (e !== 'cancel') console.error(e)
  } finally {
    deleting.value = false
  }
}

const previewHtml = async (row: any) => {
  htmlPreviewVisible.value = true
  htmlPreviewLoading.value = true
  htmlPreviewTitle.value = row.title || row.fileName || 'HTML 预览'
  htmlPreviewHtml.value = ''
  htmlPreviewSource.value = ''
  htmlPreviewBaseUrl.value = row.source || ''
  htmlLocalizeResources.value = true
  htmlShowSource.value = false
  try {
    const response: any = await request.get('/file/download', {
      params: { bucket: row.bucket, objectName: row.objectName },
      responseType: 'blob'
    })
    const blob = response instanceof Blob ? response : response.data
    const text = await blob.text()
    htmlPreviewSource.value = text
    htmlPreviewHtml.value = resolvePreviewHtml(text, htmlPreviewBaseUrl.value, htmlLocalizeResources.value)
  } catch (e) {
    console.error(e)
    htmlPreviewHtml.value = '加载失败'
    htmlPreviewSource.value = '加载失败'
  } finally {
    htmlPreviewLoading.value = false
  }
}

const toggleHtmlLocalize = (enabled: string | number | boolean) => {
  if (!htmlPreviewSource.value || htmlPreviewSource.value === '加载失败') return
  htmlPreviewHtml.value = resolvePreviewHtml(htmlPreviewSource.value, htmlPreviewBaseUrl.value, Boolean(enabled))
}

const clearHtmlPreview = () => {
  htmlPreviewHtml.value = ''
  htmlPreviewSource.value = ''
  htmlPreviewBaseUrl.value = ''
  htmlPreviewTitle.value = ''
}

const UPLOAD_EXT_RE = /\.(pdf|md|markdown)$/i
const UPLOAD_MAX_SIZE = 100 * 1024 * 1024

const openUploadDialog = () => {
  uploadDialogVisible.value = true
}

const resetUploadForm = () => {
  uploadFileList.value = []
  uploadSpiderId.value = null
}

const handleUploadExceed = () => {
  ElMessage.warning('一次最多上传 20 个文件')
}

const submitUpload = async () => {
  const files: File[] = []
  for (const item of uploadFileList.value) {
    if (item.raw) files.push(item.raw)
  }
  if (!files.length) {
    ElMessage.warning('请先选择文件')
    return
  }
  const invalid = files.find((file) => !UPLOAD_EXT_RE.test(file.name))
  if (invalid) {
    ElMessage.error(`仅支持 PDF、Markdown 文件：${invalid.name}`)
    return
  }
  const tooBig = files.find((file) => file.size > UPLOAD_MAX_SIZE)
  if (tooBig) {
    ElMessage.error(`单个文件不能超过 100MB：${tooBig.name}`)
    return
  }
  uploading.value = true
  try {
    for (const file of files) {
      await fileUpload(file, { category: 'document', spiderId: uploadSpiderId.value })
    }
    ElMessage.success(`已上传 ${files.length} 个文件`)
    uploadDialogVisible.value = false
    page.current = 1
    loadData()
  } catch (e) {
    console.error(e)
  } finally {
    uploading.value = false
  }
}

const previewPdf = (row: any) => {
  pdfPreviewRow.value = row
  pdfPreviewVisible.value = true
}

const openPdfInNewTab = () => {
  if (pdfPreviewUrl.value) window.open(pdfPreviewUrl.value, '_blank')
}

const clearPdfPreview = () => {
  pdfPreviewRow.value = null
}

const previewMarkdown = async (row: any) => {
  mdPreviewTitle.value = row.title || row.fileName || 'Markdown 预览'
  mdPreviewSource.value = ''
  mdPreviewVisible.value = true
  mdPreviewLoading.value = true
  try {
    const response: any = await request.get('/file/preview', {
      params: { bucket: row.bucket, objectName: row.objectName },
      responseType: 'blob'
    })
    const blob = response instanceof Blob ? response : response.data
    mdPreviewSource.value = await blob.text()
  } catch (e) {
    console.error(e)
    mdPreviewVisible.value = false
  } finally {
    mdPreviewLoading.value = false
  }
}

const handleRowAction = (command: string, row: any) => {
  if (command === 'previewImage') preview(row)
  if (command === 'previewHtml') previewHtml(row)
  if (command === 'previewPdf') previewPdf(row)
  if (command === 'previewMarkdown') previewMarkdown(row)
  if (command === 'download') download(row)
  if (command === 'delete') remove(row)
}

const removeSelected = async () => {
  const rows = [...selectedRows.value]
  try {
    if (!await confirm(`确定删除选中的 ${rows.length} 个文件？`, { danger: true })) return
    deleting.value = true
    await deleteRows(rows)
    selectedRows.value = []
    ElMessage.success('批量删除成功')
    loadData()
  } catch (e: any) {
    if (e !== 'cancel') console.error(e)
  } finally {
    deleting.value = false
  }
}

const removeByCondition = async () => {
  if (!hasFilters.value) return
  try {
    if (!await confirm('确定删除当前筛选条件下的全部文件？此操作不可恢复。', { title: '危险操作', confirmText: '删除全部', danger: true })) return
    deleting.value = true
    const res: any = await request.delete('/file/condition', {
      params: {
        category: filterCategory.value || undefined,
        spiderId: filterSpider.value || undefined,
        fileName: filterFileName.value.trim() || undefined,
        title: filterTitle.value.trim() || undefined,
        source: filterSource.value.trim() || undefined,
        referrer: filterReferrer.value.trim() || undefined
      }
    })
    ElMessage.success(`已删除 ${res?.data || 0} 个文件`)
    selectedRows.value = []
    refresh()
  } catch (e: any) {
    if (e !== 'cancel') console.error(e)
  } finally {
    deleting.value = false
  }
}

watch(
  () => route.query.spiderId,
  (value) => {
    const id = Number(Array.isArray(value) ? value[0] : value)
    filterSpider.value = Number.isInteger(id) && id > 0 ? id : null
    refresh()
  },
  { immediate: true }
)

onMounted(async () => {
  try {
    const res: any = await spiderPage({ current: 1, size: 100 })
    spiders.value = res?.data?.records || []
  } catch (e) {
    console.error(e)
  }
})
onUnmounted(() => {
  clearPreview()
  clearHtmlPreview()
})
</script>

<style scoped>
.pagination { margin-top: 18px; display: flex; justify-content: center; }
.crawler-link { color: var(--teal); text-decoration: none; }
.crawler-link:hover { color: var(--teal-dark); text-decoration: underline; }
.pagination :deep(.el-pagination) { margin-top: 0; }
.preview-body { min-height: 240px; display: flex; align-items: center; justify-content: center; }
.preview-image { display: block; width: 100%; height: min(62vh, 620px); }
.preview-meta { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-top: 12px; padding-top: 12px; border-top: 1px solid var(--line); color: var(--ink-700); font-size: 13px; }
.preview-meta-actions { display: inline-flex; gap: 4px; }
.pdf-preview-body { height: 72vh; }
.pdf-preview-frame { display: block; width: 100%; height: 100%; border: 1px solid var(--preview-line); border-radius: 4px; background: #fff; }
.upload-tip { margin-top: 4px; color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.6; }

/* 预览弹窗样式已抽到 ContentPreviewDialog 组件 */
</style>
