<template>
  <div class="ai-tts-page">
    <div class="page-header">
      <div>
        <h2>语音合成</h2>
        <p>使用 TTS 模型把文本合成为语音，可播放、下载并管理生成历史。</p>
      </div>
    </div>

    <el-row :gutter="16">
      <el-col :xs="24" :lg="10">
        <el-card>
          <template #header>合成配置</template>
          <el-form label-position="top" @submit.prevent="generate">
            <el-form-item label="TTS 模型" required>
              <el-select v-model="modelId" filterable placeholder="请选择 TTS 模型" style="width: 100%">
                <el-option
                  v-for="model in models"
                  :key="model.id"
                  :label="model.name"
                  :value="model.id"
                  :disabled="!isModelUsable(model)"
                >
                  <span>{{ model.name }}</span>
                  <span class="option-meta">
                    {{ model.ttsModel }}{{ isModelUsable(model) ? '' : ' · 未配置 API Key' }}
                  </span>
                </el-option>
              </el-select>
              <div class="form-hint">
                audio.cpp 供应商的模型无需配置 API Key，其余模型须已配置 API Key 才可参与合成；可在「模型管理 - 语音合成（TTS）」标签页添加模型。
              </div>
            </el-form-item>
            <el-form-item label="音色（可选）">
              <el-input
                v-model="voice"
                clearable
                maxlength="64"
                placeholder="留空使用服务默认音色，例如 alloy"
              />
            </el-form-item>
            <el-form-item label="合成文本" required>
              <el-input
                v-model="text"
                type="textarea"
                :rows="8"
                maxlength="4096"
                show-word-limit
                placeholder="请输入需要转换为语音的文本内容"
              />
            </el-form-item>
            <el-form-item>
              <el-button
                type="primary"
                :icon="Microphone"
                :loading="generating"
                @click="generate"
              >
                {{ generating ? '合成中…' : '开始合成' }}
              </el-button>
            </el-form-item>
          </el-form>
        </el-card>

        <el-card v-if="current" class="result-card">
          <template #header>合成结果</template>
          <audio ref="audioRef" :src="audioUrl" controls class="audio-player" />
          <div class="result-meta">
            <span>模型：{{ current.modelName }}</span>
            <span v-if="current.voice">音色：{{ current.voice }}</span>
            <span>大小：{{ formatSize(current.audioSize) }}</span>
            <span>时间：{{ formatDateTime(current.createTime) }}</span>
          </div>
          <div class="result-text">{{ current.content }}</div>
          <div class="result-actions">
            <el-button :icon="Download" @click="downloadRecord(current)">下载音频</el-button>
          </div>
        </el-card>
      </el-col>

      <el-col :xs="24" :lg="14">
        <el-card>
          <template #header>生成历史</template>
          <div class="history-toolbar">
            <el-input
              v-model="keyword"
              clearable
              placeholder="按合成文本搜索"
              style="width: 260px"
              @keyup.enter="search"
              @clear="search"
            />
            <div>
              <el-button type="primary" :icon="Search" :loading="loading" @click="search">搜索</el-button>
              <el-button :icon="Refresh" :loading="loading" @click="resetFilters">重置</el-button>
            </div>
          </div>

          <div class="table-scroll-wrapper">
            <el-table :data="list" v-loading="loading" stripe resizable border>
              <template #empty>
                <el-empty v-if="!loading" description="暂无合成记录" />
              </template>
              <el-table-column prop="createTime" label="时间" min-width="160" resizable>
                <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
              </el-table-column>
              <el-table-column prop="modelName" label="模型" min-width="130" show-overflow-tooltip resizable />
              <el-table-column prop="voice" label="音色" width="100" show-overflow-tooltip resizable>
                <template #default="{ row }">{{ row.voice || '默认' }}</template>
              </el-table-column>
              <el-table-column prop="content" label="合成文本" min-width="220" show-overflow-tooltip resizable />
              <el-table-column prop="audioSize" label="大小" width="90" align="center" resizable>
                <template #default="{ row }">{{ formatSize(row.audioSize) }}</template>
              </el-table-column>
              <el-table-column label="操作" width="160" fixed="right" align="center" resizable>
                <template #default="{ row }">
                  <el-button link type="primary" @click="playRecord(row)">播放</el-button>
                  <el-button link type="primary" @click="downloadRecord(row)">下载</el-button>
                  <el-button link type="danger" @click="removeRecord(row)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <el-pagination
            v-if="total"
            class="pagination"
            v-model:current-page="page"
            v-model:page-size="size"
            :total="total"
            :page-sizes="[10, 15, 20, 50]"
            layout="total, sizes, prev, pager, next, jumper"
            @change="loadData"
          />
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, Microphone, Refresh, Search } from '@element-plus/icons-vue'
import {
  deleteTtsHistory,
  getTtsModels,
  ttsGenerate,
  ttsHistoryAudio,
  ttsHistoryPage
} from '@/api'
import { confirm } from '@/utils/confirm'
import { formatDateTime } from '@/utils/dateTime'
import { isAudioCppProvider } from '@/utils/modelProviders'

const models = ref<any[]>([])
const modelId = ref('')
const voice = ref('')
const text = ref('')
const generating = ref(false)

const current = ref<any>(null)
const audioUrl = ref('')
const audioRef = ref<HTMLAudioElement | null>(null)

const list = ref<any[]>([])
const loading = ref(false)
const page = ref(1)
const size = ref(15)
const total = ref(0)
const keyword = ref('')

// audio.cpp 本地服务默认无鉴权，未配置 API Key 也可参与合成
const isModelUsable = (model: any) => model.apiKeyConfigured || isAudioCppProvider(model.ttsProvider)

const loadModels = async () => {
  try {
    const res: any = await getTtsModels()
    models.value = res.data || []
    if (!modelId.value || !models.value.some((m: any) => m.id === modelId.value)) {
      const usable = models.value.find((m: any) => isModelUsable(m))
      modelId.value = usable ? usable.id : ''
    }
  } catch {
    // 请求拦截器已提示错误
  }
}

const loadData = async () => {
  loading.value = true
  try {
    const res: any = await ttsHistoryPage({
      page: page.value,
      pageSize: size.value,
      keyword: keyword.value.trim() || undefined
    })
    const result = res.data
    list.value = result?.records || []
    total.value = Number(result?.total || 0)
  } catch {
    // 请求拦截器已提示错误
  } finally {
    loading.value = false
  }
}

const search = () => {
  page.value = 1
  loadData()
}

const resetFilters = () => {
  keyword.value = ''
  search()
}

const revokeAudioUrl = () => {
  if (audioUrl.value) {
    URL.revokeObjectURL(audioUrl.value)
    audioUrl.value = ''
  }
}

const fetchAudioBlob = async (id: string): Promise<Blob> => {
  const response: any = await ttsHistoryAudio(id)
  return response instanceof Blob ? response : response.data
}

const setAudio = async (record: any) => {
  current.value = record
  revokeAudioUrl()
  try {
    const blob = await fetchAudioBlob(record.id)
    audioUrl.value = URL.createObjectURL(blob)
    audioRef.value?.play().catch(() => {})
  } catch {
    // 请求拦截器已提示错误（如音频对象缺失或无权限）
    current.value = null
  }
}

const playRecord = (record: any) => {
  setAudio(record)
}

const downloadRecord = async (record: any) => {
  let url = ''
  let revoke = false
  try {
    if (audioUrl.value && current.value?.id === record.id) {
      url = audioUrl.value
    } else {
      const blob = await fetchAudioBlob(record.id)
      url = URL.createObjectURL(blob)
      revoke = true
    }
    const link = document.createElement('a')
    link.href = url
    link.download = `tts_${record.id}.${record.audioFormat || 'mp3'}`
    document.body.appendChild(link)
    link.click()
    link.remove()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    if (revoke && url) {
      URL.revokeObjectURL(url)
    }
  }
}

const generate = async () => {
  if (!modelId.value) {
    ElMessage.warning('请选择 TTS 模型')
    return
  }
  if (!text.value.trim()) {
    ElMessage.warning('请输入要合成的文本')
    return
  }
  generating.value = true
  try {
    const res: any = await ttsGenerate({
      modelId: modelId.value,
      text: text.value,
      voice: voice.value.trim() || undefined
    })
    ElMessage.success('合成完成')
    page.value = 1
    await loadData()
    await setAudio(res.data)
  } catch {
    // 请求拦截器已提示错误
  } finally {
    generating.value = false
  }
}

const removeRecord = async (record: any) => {
  const ok = await confirm(
    `确定删除 ${formatDateTime(record.createTime)} 的合成记录吗？对应音频文件也会删除。`,
    { danger: true }
  )
  if (!ok) return
  try {
    await deleteTtsHistory(record.id)
    ElMessage.success('已删除')
    if (current.value?.id === record.id) {
      current.value = null
      revokeAudioUrl()
    }
    if (list.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await loadData()
  } catch {
    // 请求拦截器已提示错误
  }
}

const formatSize = (bytes: any) => {
  const value = Number(bytes || 0)
  if (value >= 1024 * 1024) return `${(value / 1024 / 1024).toFixed(2)} MB`
  if (value >= 1024) return `${(value / 1024).toFixed(1)} KB`
  return `${value} B`
}

onMounted(() => {
  loadModels()
  loadData()
})

onBeforeUnmount(() => {
  revokeAudioUrl()
})
</script>

<style scoped>
.ai-tts-page { margin: 16px; }
.page-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.page-header h2 { margin: 0 0 6px; color: var(--ink-900); }
.page-header p { margin: 0; color: var(--ink-500); }

.option-meta {
  float: right;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.form-hint {
  margin-top: 4px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.result-card {
  margin-top: 16px;
}

.audio-player {
  width: 100%;
}

.result-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-top: 10px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.result-text {
  margin-top: 10px;
  max-height: 140px;
  overflow-y: auto;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-regular);
  font-size: 13px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
}

.result-actions {
  margin-top: 12px;
}

.history-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.pagination {
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
