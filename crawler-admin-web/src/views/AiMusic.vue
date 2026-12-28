<template>
  <div class="ai-music-page">
    <div class="page-header">
      <div>
        <h2>音乐生成</h2>
        <p>使用 ACE music 服务根据风格描述与歌词生成音乐，可播放、下载并管理生成历史。</p>
      </div>
    </div>

    <el-row :gutter="16">
      <el-col :xs="24" :lg="10">
        <el-card>
          <template #header>
            <div
              class="card-header-row"
              style="display: flex; align-items: center; justify-content: space-between; width: 100%"
            >
              <span>生成配置</span>
              <el-button
                type="primary"
                size="small"
                :icon="MagicStick"
                title="根据风格描述一键生成名称、描述和歌词"
                @click="openAssistAll"
              >
                一键生成
              </el-button>
            </div>
          </template>
          <el-form label-position="top" @submit.prevent="generate">
            <el-form-item label="AI 模型">
              <el-select
                v-model="selectedChatModelId"
                placeholder="选择聊天模型"
                clearable
                filterable
                style="width: 100%"
              >
                <el-option
                  v-for="model in chatModels"
                  :key="model.id"
                  :label="model.name + (model.defaultModel ? '（默认）' : '')"
                  :value="String(model.id)"
                />
              </el-select>
              <div class="form-hint">用于 AI 生成名称、描述和歌词；留空则使用系统默认模型</div>
            </el-form-item>
            <el-form-item label="名称（可选）">
              <el-input
                v-model="name"
                clearable
                maxlength="128"
                placeholder="留空则按风格描述自动命名，生成后可重命名"
              >
                <template #append>
                  <el-button
                    :icon="MagicStick"
                    :loading="assistLoading === 'name'"
                    title="AI 生成名称"
                    @click="assist('name')"
                  />
                </template>
              </el-input>
            </el-form-item>
            <el-form-item label="音乐风格描述" required>
              <el-input
                v-model="prompt"
                type="textarea"
                :rows="5"
                maxlength="2000"
                show-word-limit
                placeholder="例如：Chinese ancient style (Gufeng), solemn male choir, guqin, bianzhong, steady ceremonial rhythm…"
              />
              <div class="ai-assist-row">
                <el-button
                  link
                  type="primary"
                  size="small"
                  :icon="MagicStick"
                  :loading="assistLoading === 'description'"
                  @click="assist('description')"
                >
                  AI 生成描述
                </el-button>
              </div>
            </el-form-item>
            <el-form-item label="歌词（可选）">
              <el-input
                v-model="lyrics"
                type="textarea"
                :rows="8"
                maxlength="20000"
                show-word-limit
                placeholder="留空表示纯音乐；支持 [前奏]/[主歌]/[副歌] 等段落标记"
              />
              <div class="ai-assist-row">
                <el-button
                  link
                  type="primary"
                  size="small"
                  :icon="MagicStick"
                  :loading="assistLoading === 'lyrics'"
                  @click="assist('lyrics')"
                >
                  AI 生成歌词
                </el-button>
              </div>
            </el-form-item>
            <el-row :gutter="12">
              <el-col :span="12">
                <el-form-item label="时长（秒）">
                  <el-input-number v-model="durationSec" :min="1" :max="600" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="随机种子">
                  <el-input-number v-model="seed" :min="0" :max="2147483647" style="width: 100%" />
                </el-form-item>
              </el-col>
            </el-row>
            <el-row :gutter="12">
              <el-col :span="12">
                <el-form-item label="推理步数">
                  <el-input-number v-model="steps" :min="1" :max="50" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="循环深度">
                  <el-input-number v-model="loopDepth" :min="1" :max="8" style="width: 100%" />
                </el-form-item>
              </el-col>
            </el-row>
            <el-row :gutter="12">
              <el-col :span="12">
                <el-form-item label="采样器模式">
                  <el-input v-model="samplerMode" clearable maxlength="32" placeholder="默认 ab3" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="语言">
                  <el-input v-model="language" clearable maxlength="16" placeholder="默认 auto" />
                </el-form-item>
              </el-col>
            </el-row>
            <el-form-item>
              <el-button
                type="primary"
                :icon="Headset"
                :loading="generating"
                @click="generate"
              >
                {{ generating ? '生成中…' : '开始生成' }}
              </el-button>
              <span class="form-hint inline-hint">长时长歌曲可能需要数分钟，生成会在后台继续，完成后可在历史中查看结果</span>
            </el-form-item>
          </el-form>
        </el-card>

        <el-card v-if="current" class="result-card">
          <template #header>生成结果</template>
          <div class="result-meta">
            <span>名称：{{ current.name }}</span>
            <span>模型：{{ current.modelName }}</span>
            <span>时长：{{ current.durationSec }} 秒</span>
            <span>Seed：{{ current.seed }}</span>
            <span v-if="current.sampleRate">采样率：{{ current.sampleRate }} Hz</span>
            <span v-if="current.channels">声道：{{ current.channels }}</span>
            <span>大小：{{ formatSize(current.audioSize) }}</span>
            <span v-if="current.elapsedMs">耗时：{{ formatDuration(current.elapsedMs) }}</span>
            <span>时间：{{ formatDateTime(current.createTime) }}</span>
          </div>
          <div class="result-label">风格描述</div>
          <div class="result-text">{{ current.prompt }}</div>
          <template v-if="current.lyrics">
            <div class="result-label">歌词</div>
            <div class="result-text">{{ current.lyrics }}</div>
          </template>
          <div class="result-actions">
            <el-button :icon="Download" @click="downloadRecord(current)">下载音频</el-button>
            <el-button v-if="current.lyrics" :icon="Document" @click="openLyricsPreview(current)">歌词</el-button>
            <el-button :icon="RefreshRight" :disabled="generating" @click="regenerate(current)">再次生成</el-button>
          </div>
        </el-card>

        <el-card v-else-if="generatingRecord" class="result-card">
          <template #header>生成中</template>
          <div class="result-meta">
            <span>名称：{{ generatingRecord.name }}</span>
            <span>时长：{{ generatingRecord.durationSec }} 秒</span>
            <span>Seed：{{ generatingRecord.seed }}</span>
            <span>时间：{{ formatDateTime(generatingRecord.createTime) }}</span>
          </div>
          <div class="result-label">风格描述</div>
          <div class="result-text">{{ generatingRecord.prompt }}</div>
          <div class="generating-hint">
            <el-icon class="is-loading"><Loading /></el-icon>
            生成仍在后台进行，完成后自动显示结果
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
              placeholder="按风格描述搜索"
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
                <el-empty v-if="!loading" description="暂无生成记录" />
              </template>
              <el-table-column prop="name" label="名称" min-width="150" show-overflow-tooltip resizable>
                <template #default="{ row }">
                  {{ row.name }}
                  <el-tag v-if="row.status === 'GENERATING'" size="small" type="warning">生成中</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="createTime" label="时间" min-width="180" resizable>
                <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
              </el-table-column>
              <el-table-column prop="modelName" label="模型" min-width="110" show-overflow-tooltip resizable />
              <el-table-column prop="prompt" label="风格描述" min-width="200" show-overflow-tooltip resizable />
              <el-table-column prop="durationSec" label="时长" width="80" align="center" resizable>
                <template #default="{ row }">{{ row.durationSec }}s</template>
              </el-table-column>
              <el-table-column prop="seed" label="Seed" width="90" align="center" show-overflow-tooltip resizable />
              <el-table-column prop="audioSize" label="大小" width="90" align="center" resizable>
                <template #default="{ row }">{{ row.status === 'GENERATING' ? '—' : formatSize(row.audioSize) }}</template>
              </el-table-column>
              <el-table-column label="操作" width="180" fixed="right" align="center" resizable>
                <template #default="{ row }">
                  <el-button link type="primary" :disabled="row.status === 'GENERATING'" @click="playRecord(row)">播放</el-button>
                  <el-button link type="primary" :disabled="generating" @click="regenerate(row)">再次生成</el-button>
                  <el-dropdown trigger="click" popper-class="music-row-operation-menu"
                    @command="(command: string) => handleRowCommand(command, row)">
                    <el-button link class="action-more-btn" title="更多操作"><el-icon><MoreFilled /></el-icon></el-button>
                    <template #dropdown>
                      <el-dropdown-menu>
                        <el-dropdown-item command="download" :icon="Download" :disabled="row.status === 'GENERATING'">下载音频</el-dropdown-item>
                        <el-dropdown-item v-if="row.lyrics" command="lyrics" :icon="Document">歌词</el-dropdown-item>
                        <el-dropdown-item command="add-playlist" :icon="FolderAdd" :disabled="row.status === 'GENERATING'">加入播放列表</el-dropdown-item>
                        <el-dropdown-item command="rename" :icon="EditPen">重命名</el-dropdown-item>
                        <el-dropdown-item command="delete" :icon="Delete" divided class="is-danger">删除</el-dropdown-item>
                      </el-dropdown-menu>
                    </template>
                  </el-dropdown>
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

    <MusicPlayer
      ref="playerRef"
      :track="currentTrack"
      @clear="currentTrack = null"
      @track-change="handleTrackChange"
    />

    <el-dialog v-model="lyricsDialogVisible" title="歌词预览" width="680px">
      <template v-if="lyricsRecord">
        <div class="lyrics-dialog-meta">
          <span>名称：{{ lyricsRecord.name || `曲目 #${lyricsRecord.id}` }}</span>
          <span>时间：{{ formatDateTime(lyricsRecord.createTime) }}</span>
          <span>时长：{{ lyricsRecord.durationSec }} 秒</span>
          <span>字数：{{ [...(lyricsRecord.lyrics || '')].length }}</span>
        </div>
        <div class="lyrics-dialog-text">{{ lyricsRecord.lyrics }}</div>
      </template>
      <template #footer>
        <el-button @click="lyricsDialogVisible = false">关闭</el-button>
        <el-button :icon="CopyDocument" @click="copyLyrics(lyricsRecord)">复制歌词</el-button>
        <el-button type="primary" :icon="Download" @click="downloadLyrics(lyricsRecord)">下载歌词</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="assistAllDialogVisible"
      title="AI 一键生成"
      width="720px"
      :close-on-click-modal="false"
      append-to-body
    >
      <el-form label-position="top">
        <el-form-item label="音乐风格描述" required>
          <el-input
            v-model="assistAllPrompt"
            type="textarea"
            :rows="4"
            maxlength="2000"
            show-word-limit
            placeholder="描述你想要的歌曲风格、情绪、意境、乐器…"
          />
        </el-form-item>
        <el-form-item label="AI 模型">
          <el-select
            v-model="selectedChatModelId"
            placeholder="选择聊天模型"
            clearable
            filterable
            style="width: 100%"
          >
            <el-option
              v-for="model in chatModels"
              :key="model.id"
              :label="model.name + (model.defaultModel ? '（默认）' : '')"
              :value="String(model.id)"
            />
          </el-select>
        </el-form-item>
      </el-form>

      <div v-if="assistAllResult" class="assist-all-result">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="名称">{{ assistAllResult.name || '—' }}</el-descriptions-item>
          <el-descriptions-item label="风格描述">{{ assistAllResult.description || '—' }}</el-descriptions-item>
          <el-descriptions-item label="歌词">
            <pre class="assist-all-lyrics">{{ assistAllResult.lyrics || '（纯音乐）' }}</pre>
          </el-descriptions-item>
        </el-descriptions>
      </div>
      <el-empty v-else :image-size="72" description="输入描述后点击「开始生成」，结果将展示在这里" />

      <template #footer>
        <el-button @click="assistAllDialogVisible = false">关闭</el-button>
        <el-button type="primary" :icon="MagicStick" :loading="assistAllLoading" @click="runAssistAll">
          {{ assistAllResult ? '重新生成' : '开始生成' }}
        </el-button>
        <el-button v-if="assistAllResult" type="success" @click="applyAssistAll">应用到表单</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CopyDocument, Delete, Download, Document, EditPen, FolderAdd, Headset, Loading, MagicStick, MoreFilled, Refresh, RefreshRight, Search } from '@element-plus/icons-vue'
import {
  deleteMusicHistory,
  getChatModels,
  musicAssist,
  musicAssistAll,
  musicGenerate,
  musicHistoryAudio,
  musicHistoryDetail,
  musicHistoryLyrics,
  musicHistoryPage,
  renameMusicHistory
} from '@/api'
import MusicPlayer from '@/components/MusicPlayer.vue'
import { confirm } from '@/utils/confirm'
import { formatDateTime } from '@/utils/dateTime'

const name = ref('')
const prompt = ref('')
const lyrics = ref('')
const durationSec = ref(30)
const seed = ref(42)
const steps = ref(15)
const samplerMode = ref('ab3')
const loopDepth = ref(2)
const language = ref('auto')
const generating = ref(false)

const current = ref<any>(null)
const currentTrack = ref<any>(null)
const playerRef = ref<InstanceType<typeof MusicPlayer> | null>(null)

const list = ref<any[]>([])
const loading = ref(false)
const page = ref(1)
const size = ref(15)
const total = ref(0)
const keyword = ref('')

const chatModels = ref<any[]>([])
const selectedChatModelId = ref<string>('')

const loadChatModels = async () => {
  try {
    const res: any = await getChatModels()
    const list = res?.data || []
    chatModels.value = list
    if (selectedChatModelId.value) return
    const def = list.find((m: any) => m.defaultModel)
    if (def) selectedChatModelId.value = String(def.id)
    else if (list.length) selectedChatModelId.value = String(list[0].id)
  } catch {
    // 请求拦截器已提示错误
  }
}

const loadData = async () => {
  loading.value = true
  try {
    const res: any = await musicHistoryPage({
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

const fetchAudioBlob = async (id: string): Promise<Blob> => {
  const response: any = await musicHistoryAudio(id)
  return response instanceof Blob ? response : response.data
}

/** 播放历史记录：新曲目交给底部播放器加载；重复点击同一曲目则从头播放。 */
const playRecord = (record: any) => {
  current.value = record
  if (currentTrack.value?.id === record.id) {
    playerRef.value?.restart()
    return
  }
  currentTrack.value = record
}

/** 播放器内部切换曲目（点击播放列表项/自动播下一首）时同步页面选中状态。 */
const handleTrackChange = (track: any) => {
  currentTrack.value = track
  if (track) {
    current.value = track
  }
}

const downloadRecord = async (record: any) => {
  let url = ''
  try {
    const blob = await fetchAudioBlob(record.id)
    url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `music_${record.id}.${record.audioFormat || 'wav'}`
    document.body.appendChild(link)
    link.click()
    link.remove()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    if (url) {
      URL.revokeObjectURL(url)
    }
  }
}

const downloadLyrics = async (record: any) => {
  try {
    const res: any = await musicHistoryLyrics(record.id)
    const blob = new Blob([res.data ?? ''], { type: 'text/plain;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `music_${record.id}_lyrics.txt`
    document.body.appendChild(link)
    link.click()
    link.remove()
    URL.revokeObjectURL(url)
  } catch {
    // 请求拦截器已提示错误
  }
}

/** 复制歌词到剪贴板：优先异步 Clipboard API，非安全上下文（http+IP 访问）回退 execCommand */
const copyLyrics = async (record: any) => {
  const text = record?.lyrics || ''
  if (!text) {
    ElMessage.warning('暂无歌词可复制')
    return
  }
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text)
    } else {
      const textarea = document.createElement('textarea')
      textarea.value = text
      textarea.style.position = 'fixed'
      textarea.style.opacity = '0'
      document.body.appendChild(textarea)
      textarea.select()
      document.execCommand('copy')
      document.body.removeChild(textarea)
    }
    ElMessage.success('歌词已复制')
  } catch {
    ElMessage.error('复制失败，请手动选择复制')
  }
}

const lyricsDialogVisible = ref(false)
const lyricsRecord = ref<any>(null)

/** 打开歌词在线预览弹窗；歌词文本随历史接口返回，无需额外请求。 */
const openLyricsPreview = (record: any) => {
  lyricsRecord.value = record
  lyricsDialogVisible.value = true
}

const randomSeed = () => Math.floor(Math.random() * 2147483647)

/** 再次生成：用该记录的参数回填表单并重新随机种子（同种子会生成完全相同的音频）；不自动提交，由用户调整后点击「开始生成」。 */
const regenerate = (record: any) => {
  if (generating.value) {
    ElMessage.warning('当前有生成任务进行中，请稍后再试')
    return
  }
  const originalSeed = record.seed
  name.value = record.name || ''
  prompt.value = record.prompt || ''
  lyrics.value = record.lyrics || ''
  durationSec.value = record.durationSec || 30
  steps.value = record.steps || 15
  samplerMode.value = record.samplerMode || 'ab3'
  loopDepth.value = record.loopDepth || 2
  language.value = record.language || 'auto'
  const newSeed = randomSeed()
  seed.value = newSeed
  ElMessage.info(`已回填参数并重新随机种子：${newSeed}（原种子 ${originalSeed}），可调整后点击「开始生成」`)
}

const assistLoading = ref<'name' | 'description' | 'lyrics' | null>(null)

/** AI 辅助生成：复用项目聊天模型，结合当前表单上下文（名称/描述/歌词）生成目标字段 */
const assist = async (type: 'name' | 'description' | 'lyrics') => {
  if (assistLoading.value) return
  assistLoading.value = type
  try {
    const res: any = await musicAssist({
      type,
      name: name.value.trim() || undefined,
      prompt: prompt.value.trim() || undefined,
      lyrics: lyrics.value || undefined,
      chatModelId: selectedChatModelId.value || undefined
    })
    const content = String(res?.data ?? '').trim()
    if (!content) {
      ElMessage.warning('AI 未返回内容，请重试')
      return
    }
    if (type === 'name') name.value = content
    else if (type === 'description') prompt.value = content
    else lyrics.value = content
    ElMessage.success('AI 生成完成')
  } catch {
    // 请求拦截器已提示错误
  } finally {
    assistLoading.value = null
  }
}

const assistAllLoading = ref(false)
const assistAllDialogVisible = ref(false)
const assistAllPrompt = ref('')
const assistAllResult = ref<{ name?: string; description?: string; lyrics?: string } | null>(null)

/** 打开一键生成弹窗：重置内部内容（清空描述输入与上次生成结果），AI 模型沿用当前选择 */
const openAssistAll = () => {
  assistAllPrompt.value = ''
  assistAllResult.value = null
  assistAllDialogVisible.value = true
}

/** 弹窗内生成：单次 AI 调用同时产出名称/描述/歌词，结果展示在弹窗中（不直接改表单） */
const runAssistAll = async () => {
  if (!assistAllPrompt.value.trim()) {
    ElMessage.warning('请先输入音乐风格描述')
    return
  }
  if (assistAllLoading.value) return
  assistAllLoading.value = true
  try {
    const res: any = await musicAssistAll({
      name: name.value.trim() || undefined,
      prompt: assistAllPrompt.value.trim(),
      lyrics: lyrics.value || undefined,
      chatModelId: selectedChatModelId.value || undefined
    })
    const data = res?.data
    if (!data || (!data.name && !data.description && !data.lyrics)) {
      ElMessage.warning('AI 未返回内容，请重试')
      return
    }
    assistAllResult.value = data
  } catch {
    // 请求拦截器已提示错误
  } finally {
    assistAllLoading.value = false
  }
}

/** 将弹窗生成结果应用到表单名称/描述/歌词 */
const applyAssistAll = () => {
  const data = assistAllResult.value
  if (!data) return
  if (data.description) prompt.value = data.description
  if (data.name) name.value = data.name
  if (data.lyrics) lyrics.value = data.lyrics
  assistAllDialogVisible.value = false
  ElMessage.success('已应用到表单')
}

/**
 * 生成任务完成后交给播放器：若播放器已有歌曲（播放或暂停中），不打断它，
 * 只把新歌加入播放列表；播放器空闲时才加载并播放新歌。结果卡片始终显示最新结果。
 */
const handleGeneratedTrack = (record: any) => {
  current.value = record
  if (currentTrack.value) {
    playerRef.value?.addToPlaylist(record)
  } else {
    currentTrack.value = record
  }
}

const generate = async () => {
  if (!prompt.value.trim()) {
    ElMessage.warning('请输入音乐风格描述')
    return
  }
  generating.value = true
  try {
    const res: any = await musicGenerate({
      name: name.value.trim() || undefined,
      prompt: prompt.value.trim(),
      lyrics: lyrics.value || undefined,
      durationSec: durationSec.value,
      seed: seed.value,
      steps: steps.value,
      samplerMode: samplerMode.value.trim() || undefined,
      loopDepth: loopDepth.value,
      language: language.value.trim() || undefined
    })
    ElMessage.success('生成完成')
    page.value = 1
    await loadData()
    handleGeneratedTrack(res.data)
  } catch {
    // 请求拦截器已提示错误
  } finally {
    generating.value = false
  }
}

/** 被跟踪的进行中任务（页面刷新后回显）：用于在结果区显示「生成中」卡片 */
const generatingRecord = ref<any>(null)
let pollingTimer: ReturnType<typeof setInterval> | null = null

const stopPolling = () => {
  if (pollingTimer) {
    clearInterval(pollingTimer)
    pollingTimer = null
  }
}

/**
 * 轮询进行中任务的状态（页面刷新后回显用）：记录完成时展示结果；
 * 记录已不存在（生成失败被清理或用户取消）时结束进行中状态。
 */
const pollRecord = (record: any) => {
  stopPolling()
  generatingRecord.value = record
  generating.value = true
  pollingTimer = setInterval(async () => {
    try {
      const res: any = await musicHistoryDetail(String(record.id))
      const data = res?.data
      if (data && data.status !== 'GENERATING') {
        stopPolling()
        generating.value = false
        generatingRecord.value = null
        ElMessage.success(`《${data.name}》生成完成`)
        handleGeneratedTrack(data)
        await loadData()
      }
    } catch (e: any) {
      // 仅当记录已不存在时结束状态；网络抖动等临时错误继续轮询
      if (String(e?.message || '').includes('不存在')) {
        stopPolling()
        generating.value = false
        generatingRecord.value = null
        ElMessage.warning('生成任务已结束（失败或已取消）')
        await loadData()
      }
    }
  }, 5000)
}

const removeRecord = async (record: any) => {
  const ok = await confirm(
    `确定删除 ${formatDateTime(record.createTime)} 的生成记录吗？对应音频文件也会删除。`,
    { danger: true }
  )
  if (!ok) return
  try {
    await deleteMusicHistory(record.id)
    ElMessage.success('已删除')
    if (current.value?.id === record.id) {
      current.value = null
    }
    if (currentTrack.value?.id === record.id) {
      currentTrack.value = null
    }
    playerRef.value?.removeFromPlaylist(record.id)
    if (list.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await loadData()
  } catch {
    // 请求拦截器已提示错误
  }
}

/** 历史行「更多」下拉菜单命令分发。 */
const handleRowCommand = (command: string, record: any) => {
  if (command === 'download') {
    downloadRecord(record)
  } else if (command === 'lyrics') {
    openLyricsPreview(record)
  } else if (command === 'add-playlist') {
    playerRef.value?.addToPlaylist(record)
  } else if (command === 'rename') {
    renameRecord(record)
  } else if (command === 'delete') {
    removeRecord(record)
  }
}

/** 重命名历史记录：沿用对话列表的命名交互（ElMessageBox.prompt）。 */
const renameRecord = async (record: any) => {
  let newName: string
  try {
    const result = await ElMessageBox.prompt('请输入新的名称', '重命名', {
      inputValue: record.name || '',
      inputPlaceholder: '记录名称',
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputValidator: value => {
        if (!value?.trim()) return '名称不能为空'
        return value.trim().length <= 128 || '名称不能超过 128 个字符'
      }
    })
    newName = result.value.trim()
  } catch {
    return
  }
  if (!newName || newName === record.name) return
  try {
    const res: any = await renameMusicHistory(record.id, newName)
    if (!res) return
    record.name = res.data
    if (current.value?.id === record.id) {
      current.value.name = res.data
    }
    if (currentTrack.value?.id === record.id) {
      currentTrack.value.name = res.data
    }
    ElMessage.success('名称已更新')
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

const formatDuration = (ms: any) => {
  const value = Number(ms || 0)
  if (value >= 1000) return `${(value / 1000).toFixed(1)} 秒`
  return `${value} 毫秒`
}

onMounted(async () => {
  await Promise.all([loadData(), loadChatModels()])
  // 页面刷新回显：存在生成中的任务时继续显示并轮询其结果
  const generatingRow = list.value.find((row: any) => row.status === 'GENERATING')
  if (generatingRow) {
    pollRecord(generatingRow)
  }
})

onUnmounted(() => {
  stopPolling()
})
</script>

<style scoped>
.ai-music-page { margin: 16px; }
.page-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.page-header h2 { margin: 0 0 6px; color: var(--ink-900); }
.page-header p { margin: 0; color: var(--ink-500); }

.form-hint {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.inline-hint {
  margin-left: 10px;
}

.result-card {
  margin-top: 16px;
}

.result-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-top: 10px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.result-label {
  margin-top: 10px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.result-text {
  margin-top: 4px;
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

.generating-hint {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 12px;
  color: var(--el-color-warning);
  font-size: 13px;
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

.action-more-btn {
  margin-left: 8px;
  font-weight: 700;
}

:global(.music-row-operation-menu .el-dropdown-menu__item.is-danger:not(.is-disabled)) {
  color: var(--el-color-danger);
}

:global(.music-row-operation-menu .el-dropdown-menu__item.is-danger:not(.is-disabled):hover) {
  color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
}

.lyrics-dialog-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-bottom: 10px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.lyrics-dialog-text {
  max-height: 55vh;
  overflow-y: auto;
  padding: 12px 14px;
  border-radius: 6px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-regular);
  font-size: 14px;
  line-height: 1.9;
  white-space: pre-wrap;
  word-break: break-all;
}

/* textarea 字数统计移到输入框下方（Element Plus is-outside 样式），
   避免默认定位在右下角、带不透明背景挡住文字 */
:deep(.el-textarea .el-input__count) {
  top: 100%;
  right: 0;
  bottom: unset;
  background: transparent;
  padding-top: 2px;
}

/* 卡片标题行：标题左、操作按钮右 */
.card-header-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

/* AI 生成按钮行：右对齐；textarea 场景留出字数统计的高度，避免重叠 */
.ai-assist-row {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 18px;
}

/* AI 一键生成弹窗：结果展示 */
.assist-all-result {
  margin-top: 4px;
}
.assist-all-lyrics {
  margin: 0;
  max-height: 260px;
  overflow-y: auto;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: inherit;
  font-size: 13px;
  line-height: 1.7;
}
</style>
