<template>
  <div class="ai-music-page">
    <div class="page-header">
      <div>
        <h2>音乐生成</h2>
        <p>使用 ACE music 服务根据风格描述与歌词生成音乐，可播放、下载并管理音乐列表。</p>
      </div>
    </div>

    <el-card>
      <template #header>
        <div class="card-header-row">
          <span>音乐列表</span>
          <el-button type="primary" :icon="Headset" @click="openConfigDrawer">新建生成</el-button>
        </div>
      </template>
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
          <el-table-column prop="elapsedMs" label="耗时" width="110" align="center">
            <template #default="{ row }">{{ row.elapsedMs ? formatElapsed(row.elapsedMs) : '—' }}</template>
          </el-table-column>
          <el-table-column prop="seed" label="Seed" width="90" align="center" show-overflow-tooltip resizable />
          <el-table-column prop="audioSize" label="大小" width="90" align="center" resizable>
            <template #default="{ row }">{{ row.status === 'GENERATING' ? '—' : formatSize(row.audioSize) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="180" fixed="right" align="center" resizable>
            <template #default="{ row }">
              <el-button link type="primary" :disabled="row.status === 'GENERATING'" @click="playRecord(row)">播放</el-button>
              <el-button link type="primary" @click="regenerate(row)">再次生成</el-button>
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
        <el-form-item label="音乐风格">
          <el-select
            v-model="assistAllStyle"
            filterable
            clearable
            placeholder="选择音乐风格，或留空由下方描述决定"
            style="width: 100%"
          >
            <el-option-group v-for="group in MUSIC_STYLE_GROUPS" :key="group.label" :label="group.label">
              <el-option v-for="style in group.styles" :key="style" :label="style" :value="style" />
            </el-option-group>
          </el-select>
          <div class="form-hint">AI 将围绕所选风格创作；也可不选风格，仅用描述指定</div>
        </el-form-item>
        <el-form-item label="音乐风格描述">
          <el-input
            v-model="assistAllPrompt"
            type="textarea"
            :rows="4"
            maxlength="2000"
            show-word-limit
            placeholder="可选：补充情绪、意境、乐器、节奏等细节…"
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
      <el-empty v-else :image-size="72" description="选择风格或输入描述后点击「开始生成」，结果将展示在这里" />

      <template #footer>
        <el-button @click="assistAllDialogVisible = false">关闭</el-button>
        <el-button type="primary" :icon="MagicStick" :loading="assistAllLoading" @click="runAssistAll">
          {{ assistAllResult ? '重新生成' : '开始生成' }}
        </el-button>
        <el-button v-if="assistAllResult" type="success" @click="applyAssistAll">应用到表单</el-button>
      </template>
    </el-dialog>

    <el-drawer
      v-model="configDrawerVisible"
      direction="rtl"
      size="min(560px, 94vw)"
      :show-close="false"
      :close-on-click-modal="false"
      append-to-body
      class="music-config-drawer"
    >
      <template #header>
        <div class="drawer-header-row">
          <strong class="drawer-title">生成配置</strong>
          <div class="drawer-header-actions">
            <el-button
              type="primary"
              size="small"
              :icon="MagicStick"
              title="根据风格描述一键生成名称、描述和歌词"
              @click="openAssistAll"
            >
              一键生成
            </el-button>
            <el-button link aria-label="关闭生成配置" title="关闭" @click="configDrawerVisible = false">
              <el-icon><Close /></el-icon>
            </el-button>
          </div>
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
      </el-form>

      <template #footer>
        <div class="drawer-footer">
          <span class="form-hint">长时长歌曲可能需要数分钟，生成会在后台继续，完成后可在音乐列表中查看结果</span>
          <el-button type="primary" :icon="Headset" @click="generate">开始生成</el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Close, CopyDocument, Delete, Download, Document, EditPen, FolderAdd, Headset, MagicStick, MoreFilled, Refresh, Search } from '@element-plus/icons-vue'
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
import { useMusicPlayerStore } from '@/stores/musicPlayer'
import { confirm } from '@/utils/confirm'
import { formatDateTime } from '@/utils/dateTime'

/** 随机种子：生成 [0, 2147483647) 内的随机整数 */
const randomSeed = () => Math.floor(Math.random() * 2147483647)

const name = ref('')
const prompt = ref('')
const lyrics = ref('')
const durationSec = ref(200)
const seed = ref(randomSeed())
const steps = ref(15)
const samplerMode = ref('ab3')
const loopDepth = ref(2)
const language = ref('auto')

/** 生成配置抽屉显隐：由「音乐列表」卡片右上角「新建生成」或历史记录「再次生成」触发 */
const configDrawerVisible = ref(false)

/** 打开生成配置抽屉：先清空为默认配置，「新建生成」始终从空白开始（「再次生成」流程不走本函数，直接回填参数） */
const openConfigDrawer = () => {
  name.value = ''
  prompt.value = ''
  lyrics.value = ''
  durationSec.value = 200
  seed.value = randomSeed()
  steps.value = 15
  samplerMode.value = 'ab3'
  loopDepth.value = 2
  language.value = 'auto'
  configDrawerVisible.value = true
}

/** 全局播放器：挂载在 Layout.vue，跨页面持续播放 */
const musicPlayerStore = useMusicPlayerStore()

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

/** 播放历史记录：曲目交给全局播放器加载；重复点击同一曲目则从头播放。 */
const playRecord = (record: any) => {
  musicPlayerStore.play(record)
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

/** 再次生成：用该记录的参数回填表单并重新随机种子（同种子会生成完全相同的音频）；打开生成配置抽屉，不自动提交，由用户调整后点击「开始生成」。 */
const regenerate = (record: any) => {
  const originalSeed = record.seed
  name.value = record.name || ''
  prompt.value = record.prompt || ''
  lyrics.value = record.lyrics || ''
  durationSec.value = record.durationSec || 200
  steps.value = record.steps || 15
  samplerMode.value = record.samplerMode || 'ab3'
  loopDepth.value = record.loopDepth || 2
  language.value = record.language || 'auto'
  const newSeed = randomSeed()
  seed.value = newSeed
  configDrawerVisible.value = true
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
/** 一键生成可选的音乐风格（按大类分组）：值即风格名，随请求传给后端 AI 创作 */
const MUSIC_STYLE_GROUPS: Array<{ label: string; styles: string[] }> = [
  { label: '流行/都市', styles: ['流行 Pop', '说唱 Rap', '嘻哈 Hip-Hop', 'R&B', '灵魂乐 Soul', '放克 Funk'] },
  { label: '摇滚', styles: ['摇滚 Rock', '朋克 Punk', '金属 Metal'] },
  { label: '电子', styles: ['电子 Electronic', '舞曲 Dance/EDM', '氛围 Ambient', '新世纪 New Age'] },
  { label: '爵士/蓝调', styles: ['爵士 Jazz', '蓝调 Blues'] },
  { label: '古典/严肃', styles: ['古典 Classical', '歌剧 Opera'] },
  { label: '民谣/乡村', styles: ['民谣 Folk', '乡村 Country'] },
  { label: '世界音乐', styles: ['雷鬼 Reggae', '拉丁 Latin', '波萨诺瓦 Bossa Nova', '探戈 Tango'] },
  { label: '中国风', styles: ['古风 Chinese ancient style', '国风 Chinese style', '民族 Chinese ethnic folk', '戏曲 Chinese opera'] },
  { label: '功能/其他', styles: ['轻音乐 Easy Listening', '影视游戏原声 Soundtrack', '儿童 Children'] }
]
const assistAllStyle = ref('')
const assistAllPrompt = ref('')
const assistAllResult = ref<{ name?: string; description?: string; lyrics?: string } | null>(null)

/** 打开一键生成弹窗：重置内部内容（清空风格、描述输入与上次生成结果），AI 模型沿用当前选择 */
const openAssistAll = () => {
  assistAllStyle.value = ''
  assistAllPrompt.value = ''
  assistAllResult.value = null
  assistAllDialogVisible.value = true
}

/** 弹窗内生成：单次 AI 调用同时产出名称/描述/歌词，结果展示在弹窗中（不直接改表单） */
const runAssistAll = async () => {
  const style = assistAllStyle.value.trim()
  const desc = assistAllPrompt.value.trim()
  if (!style && !desc) {
    ElMessage.warning('请先选择音乐风格或输入风格描述')
    return
  }
  if (assistAllLoading.value) return
  assistAllLoading.value = true
  try {
    const res: any = await musicAssistAll({
      name: name.value.trim() || undefined,
      style: style || undefined,
      prompt: desc || undefined,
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
 * 生成任务完成后交给播放器：一律先加入播放列表（播放器内去重并提示）；
 * 若播放器已有歌曲（播放或暂停中）不打断它，播放器空闲时才加载并播放新歌。
 */
const handleGeneratedTrack = (record: any) => {
  musicPlayerStore.addToPlaylist(record)
  if (!musicPlayerStore.currentTrack) {
    musicPlayerStore.play(record)
  }
}

const generate = async () => {
  if (!prompt.value.trim()) {
    ElMessage.warning('请输入音乐风格描述')
    return
  }
  // 提交生成请求后立即关闭抽屉：后端异步生成、请求即时返回，可连续提交多个任务排队；完成状态由轮询跟踪
  configDrawerVisible.value = false
  page.value = 1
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
    // 后端即时返回「生成中」记录：刷新列表显示条目，并加入轮询跟踪直至完成/失败
    await loadData()
    if (res?.data?.id != null) {
      trackRecord(res.data)
    }
  } catch {
    // 请求拦截器已提示错误（提交阶段失败）；重新打开抽屉并保留已填配置，便于用户修正后直接重试
    configDrawerVisible.value = true
  }
}

let pollingTimer: ReturnType<typeof setInterval> | null = null

/** 进行中的生成任务 ID（含排队）：共享一个轮询定时器，逐个查询直至完成或失败 */
const pendingRecordIds = new Set<string>()

const stopPolling = () => {
  if (pollingTimer) {
    clearInterval(pollingTimer)
    pollingTimer = null
  }
}

const pollPendingRecords = async () => {
  await Promise.all([...pendingRecordIds].map(async (id) => {
    try {
      const res: any = await musicHistoryDetail(id)
      const data = res?.data
      if (data && data.status !== 'GENERATING') {
        pendingRecordIds.delete(id)
        ElMessage.success(`《${data.name}》生成完成`)
        handleGeneratedTrack(data)
        void loadData()
      }
    } catch (e: any) {
      // 仅当记录已不存在时结束（生成失败被清理或用户取消）；网络抖动等临时错误继续轮询
      if (String(e?.message || '').includes('不存在')) {
        pendingRecordIds.delete(id)
        ElMessage.warning('生成任务已结束（失败或已取消）')
        void loadData()
      }
    }
  }))
  if (pendingRecordIds.size === 0) {
    stopPolling()
  }
}

/**
 * 跟踪一个生成任务（会话内提交与页面刷新后回显共用）：加入待处理集合并启动共享轮询；
 * 记录完成时展示结果并交给播放器，记录已不存在（生成失败被清理或用户取消）时结束跟踪。
 */
const trackRecord = (record: any) => {
  const id = String(record.id)
  if (pendingRecordIds.has(id)) return
  pendingRecordIds.add(id)
  if (!pollingTimer) {
    pollingTimer = setInterval(() => {
      void pollPendingRecords()
    }, 5000)
  }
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
    if (musicPlayerStore.currentTrack?.id === record.id) {
      musicPlayerStore.clearTrack()
    }
    musicPlayerStore.removeFromPlaylist(record.id)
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
    musicPlayerStore.addToPlaylist(record)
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
    const playerTrack = musicPlayerStore.currentTrack
    if (playerTrack && playerTrack.id === record.id) {
      playerTrack.name = res.data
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

/** 格式化生成耗时：不足 1 秒按毫秒、不足 1 分钟按秒、1 分钟及以上按「X 分 Y 秒」；生成中（0）由列模板显示「—」 */
const formatElapsed = (ms: any) => {
  const value = Math.max(0, Math.round(Number(ms || 0)))
  if (value < 1000) return `${value} 毫秒`
  const seconds = value / 1000
  if (seconds < 60) return `${seconds.toFixed(1)} 秒`
  const minutes = Math.floor(seconds / 60)
  return `${minutes} 分 ${Math.round(seconds - minutes * 60)} 秒`
}

onMounted(async () => {
  await Promise.all([loadData(), loadChatModels()])
  // 页面刷新回显：跟踪所有生成中/排队的任务（完成后提示、交给播放器并刷新列表）
  list.value.forEach((row: any) => {
    if (row.status === 'GENERATING') {
      trackRecord(row)
    }
  })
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

/* 卡片标题行：标题左、操作按钮右（音乐列表右上角「新建生成」触发抽屉） */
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

/* 生成配置抽屉：头部标题左、操作右；底部提示左、生成按钮右 */
.drawer-header-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  width: 100%;
}

.drawer-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--ink-900);
}

.drawer-header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.drawer-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}

.drawer-footer .form-hint {
  flex: 1;
  text-align: left;
}

:global(.music-config-drawer .el-drawer__header) {
  margin-bottom: 16px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--chrome-line);
}
</style>
