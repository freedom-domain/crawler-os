<template>
  <audio
    v-if="track"
    ref="audioRef"
    :src="audioUrl"
    preload="auto"
    @timeupdate="onTimeUpdate"
    @loadedmetadata="onLoadedMetadata"
    @ended="onEnded"
    @error="onAudioError"
    @play="onPlay"
    @pause="onPause"
  />
  <!-- 收起态：整体缩小为右下角悬浮方框，点击展开；audio 元素在条件分支之外，收起不中断播放 -->
  <div
    v-if="collapsed && (track || playlist.length)"
    class="music-player-mini"
    :title="track ? `展开播放器：${track.name}` : '展开播放器'"
    @click="toggleCollapsed"
  >
    <el-icon><VideoPause v-if="playing" /><VideoPlay v-else /></el-icon>
  </div>
  <!-- 展开态：完整播放器条 -->
  <div v-else-if="track || playlist.length" class="music-player">
    <div class="player-info">
      <div class="player-title" :title="error || undefined">
        <el-icon v-if="loading" class="is-loading"><Loading /></el-icon>
        <span>{{ playerTitle }}</span>
      </div>
      <div class="player-sub">
        <template v-if="track">
          <span v-if="track.durationSec">时长 {{ track.durationSec }} 秒</span>
          <span v-if="track.createTime">{{ formatDateTime(track.createTime) }}</span>
          <span v-if="!loading && !error">格式 {{ String(track.audioFormat || 'wav').toUpperCase() }}</span>
        </template>
        <span v-else>共 {{ playlist.length }} 首，点击播放从列表首曲开始</span>
        <span v-if="remotePlaying" class="remote-hint">正在其他窗口播放</span>
      </div>
    </div>
    <div class="player-controls">
      <el-button
        circle
        text
        :disabled="!playlist.length"
        title="上一首"
        @click="playPrevious"
      >
        <el-icon><DArrowLeft /></el-icon>
      </el-button>
      <el-button
        circle
        type="primary"
        :disabled="loading || !!error || (!track && !playlist.length)"
        :title="playing ? '暂停' : '播放'"
        @click="onPlayPauseClick"
      >
        <el-icon><VideoPause v-if="playing" /><VideoPlay v-else /></el-icon>
      </el-button>
      <el-button
        circle
        text
        :disabled="!playlist.length"
        title="下一首"
        @click="playNext"
      >
        <el-icon><DArrowRight /></el-icon>
      </el-button>
      <el-button
        circle
        text
        class="player-mode-btn"
        :title="`播放模式：${playModeLabel}（点击切换）`"
        @click="cyclePlayMode"
      >
        <el-icon>
          <ArrowRight v-if="playMode === 'sequential'" />
          <RefreshRight v-else />
        </el-icon>
        <span v-if="playMode === 'singleLoop'" class="mode-one">1</span>
      </el-button>
      <span class="player-time">{{ formatTime(currentTime) }}</span>
      <el-slider
        class="player-progress"
        size="small"
        :model-value="currentTime"
        :max="duration || 0"
        :step="1"
        :show-tooltip="false"
        :disabled="loading || !duration || !!error"
        @input="onSeek"
      />
      <span class="player-time">{{ formatTime(duration) }}</span>
      <el-icon class="player-volume-icon" title="音量"><Headset /></el-icon>
      <el-slider
        class="player-volume"
        size="small"
        :model-value="volume"
        :min="0"
        :max="100"
        :step="1"
        :show-tooltip="false"
        @input="onVolumeChange"
      />
      <!-- 同步歌词面板：当前行随播放进度高亮并居中滚动，点击行跳转到该行开始时间 -->
      <el-popover
        v-model:visible="lyricsVisible"
        placement="top-end"
        trigger="click"
        :width="460"
        popper-class="music-lyrics-popover"
      >
        <template #reference>
          <el-button circle text title="同步歌词" :disabled="!track">
            <el-icon><Document /></el-icon>
          </el-button>
        </template>
        <div class="lyrics-panel">
          <div class="lyrics-header">
            <span class="lyrics-title">同步歌词</span>
            <span class="lyrics-hint">{{ lyricsHint }}</span>
          </div>
          <div v-if="lyricsLoading" class="lyrics-state">歌词加载中…</div>
          <div v-else-if="lyricsError" class="lyrics-state">{{ lyricsError }}</div>
          <div v-else-if="!lyricLines.length" class="lyrics-state">该曲目没有歌词（纯音乐）</div>
          <div v-else ref="lyricsListRef" class="lyrics-list">
            <div
              v-for="(line, index) in timedLyrics"
              :key="index"
              class="lyric-line"
              :class="{ 'is-section': line.isSection, 'is-active': index === activeLyricIndex }"
              :title="lyricDuration > 0 ? '点击跳转到该行' : undefined"
              @click="seekToLyric(index)"
            >{{ line.text }}</div>
          </div>
        </div>
      </el-popover>
      <el-popover placement="top-end" trigger="click" :width="380" popper-class="music-playlist-popover">
        <template #reference>
          <el-badge :value="playlist.length" :max="99" :hidden="!playlist.length" class="player-playlist-badge">
            <el-button circle text title="播放列表">
              <el-icon><List /></el-icon>
            </el-button>
          </el-badge>
        </template>
        <div class="playlist-panel">
          <div class="playlist-header">
            <span class="playlist-title">播放列表（{{ playlist.length }} 首）</span>
            <el-button v-if="playlist.length" link type="danger" size="small" @click="clearPlaylist">清空</el-button>
          </div>
          <div class="playlist-items">
            <el-empty
              v-if="!playlist.length"
              description="暂无歌曲：在历史记录「更多」菜单中选择「加入播放列表」"
              :image-size="56"
            />
            <div
              v-for="(item, index) in playlist"
              :key="`${item.id}-${index}`"
              class="playlist-item"
              :class="{ 'is-current': track && String(item.id) === String(track.id) }"
              @click="playPlaylistItem(item)"
            >
              <span class="playlist-index">{{ index + 1 }}</span>
              <div class="playlist-item-info">
                <div class="playlist-item-name">{{ item.name || `曲目 #${item.id}` }}</div>
                <div class="playlist-item-meta">
                  <span v-if="item.durationSec">{{ item.durationSec }} 秒</span>
                  <span v-if="item.createTime">{{ formatDateTime(item.createTime) }}</span>
                </div>
              </div>
              <el-button link type="danger" title="从播放列表移除" @click.stop="removeAt(index)">
                <el-icon><CircleClose /></el-icon>
              </el-button>
            </div>
          </div>
        </div>
      </el-popover>
      <el-button circle text title="收起播放器" @click="toggleCollapsed">
        <el-icon><ArrowDown /></el-icon>
      </el-button>
      <el-button circle text title="关闭播放器" @click="handleClose">
        <el-icon><CircleClose /></el-icon>
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { ArrowDown, ArrowRight, CircleClose, DArrowLeft, DArrowRight, Document, Headset, List, Loading, RefreshRight, VideoPause, VideoPlay } from '@element-plus/icons-vue'
import { musicHistoryDetail } from '@/api'
import { useUserStore } from '@/stores/user'
import { useMusicPlayerStore } from '@/stores/musicPlayer'
import { formatDateTime } from '@/utils/dateTime'
import { buildTimeline, findActiveIndex, parseLyrics } from '@/utils/lyricsSync'

/** 播放器曲目信息：来自音乐生成历史记录。 */
export interface MusicPlayerTrack {
  id: string | number
  name?: string
  durationSec?: number
  createTime?: string
  audioFormat?: string
  /** 歌词文本：历史列表/详情接口随记录返回；空字符串表示纯音乐；缺省时按需请求详情接口 */
  lyrics?: string
}

const props = defineProps<{ track: MusicPlayerTrack | null }>()
const emit = defineEmits<{
  clear: []
  /** 播放器内部切换当前曲目（点击播放列表项/自动播下一首）时通知父页面同步选中状态 */
  'track-change': [track: MusicPlayerTrack | null]
}>()

/** 全局播放器 store：组件挂载时把自身方法注册进去，供页面跨路由调用 */
const musicPlayerStore = useMusicPlayerStore()

const VOLUME_STORAGE_KEY = 'crawler-music-player-volume'
const PLAYLIST_STORAGE_KEY = 'crawler-music-playlist'
const CURRENT_STORAGE_KEY = 'crawler-music-current'
const COLLAPSED_STORAGE_KEY = 'crawler-music-player-collapsed'
const MODE_STORAGE_KEY = 'crawler-music-player-mode'

const audioRef = ref<HTMLAudioElement | null>(null)
const audioUrl = ref('')
const playing = ref(false)
const loading = ref(false)
const error = ref('')
const currentTime = ref(0)
const duration = ref(0)
const pendingPlay = ref(false)
/** 当前 pendingPlay 是否为「刷新/新标签恢复」的自动续播：决定 onLoadedMetadata 是否跟随探测结果续播 */
const pendingPlayIsRestore = ref(false)
const volume = ref(loadVolume())

function loadVolume() {
  const saved = Number(localStorage.getItem(VOLUME_STORAGE_KEY))
  return Number.isFinite(saved) && saved >= 0 && saved <= 100 ? saved : 70
}

const loadStoredPlaylist = (): MusicPlayerTrack[] => {
  try {
    const raw = localStorage.getItem(PLAYLIST_STORAGE_KEY)
    if (!raw) return []
    const parsed = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    return parsed.filter(item => item && item.id != null)
  } catch {
    return []
  }
}

const playlist = ref<MusicPlayerTrack[]>(loadStoredPlaylist())

const persistPlaylist = () => {
  try {
    localStorage.setItem(PLAYLIST_STORAGE_KEY, JSON.stringify(playlist.value))
  } catch {
    // 存储失败不影响播放（如隐私模式）
  }
}

/** 持久化的当前曲目、播放位置与播放状态：刷新后恢复播放器用 */
interface PersistedCurrent {
  track: MusicPlayerTrack
  position: number
  playing: boolean
}

const loadPersistedCurrent = (): PersistedCurrent | null => {
  try {
    const raw = localStorage.getItem(CURRENT_STORAGE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw)
    if (!parsed?.track || parsed.track.id == null) return null
    const position = Number(parsed.position)
    return {
      track: parsed.track,
      position: Number.isFinite(position) && position > 0 ? position : 0,
      playing: parsed.playing === true
    }
  } catch {
    return null
  }
}

const persistCurrent = (track: MusicPlayerTrack | null, position: number, playing: boolean) => {
  try {
    if (!track) {
      localStorage.removeItem(CURRENT_STORAGE_KEY)
      return
    }
    localStorage.setItem(CURRENT_STORAGE_KEY, JSON.stringify({
      track,
      position: Math.max(0, Math.floor(position || 0)),
      playing
    }))
  } catch {
    // 存储失败不影响播放（如隐私模式）
  }
}

/** 刷新恢复后的续播位置：仅恢复加载时生效一次，之后切曲从头播放 */
let resumePosition = 0

/** 刷新恢复后是否自动续播（还原刷新前的播放状态）；watch 消费一次后复位 */
let restoreAutoPlay: boolean | null = null

/** 自动播放被浏览器策略拦截时，等待用户首次交互（点击/按键/触摸）再续播 */
let pendingGestureResume = false
const GESTURE_EVENTS = ['pointerdown', 'keydown', 'touchstart']

const stopGestureResume = () => {
  pendingGestureResume = false
  GESTURE_EVENTS.forEach(ev =>
    document.removeEventListener(ev, onFirstGesture, { capture: true })
  )
}

const onFirstGesture = () => {
  GESTURE_EVENTS.forEach(ev =>
    document.removeEventListener(ev, onFirstGesture, { capture: true })
  )
  if (!pendingGestureResume) return
  pendingGestureResume = false
  const audio = audioRef.value
  // 用户首次交互：仍是主动标签、仍暂停且无错误时，从续播位置继续播放（已让位给其他标签则不续播）
  if (audio && props.track && audio.paused && !error.value && isPrimary.value) {
    audio.play().catch(() => {})
  }
}

const enableGestureResume = () => {
  if (pendingGestureResume) return
  pendingGestureResume = true
  GESTURE_EVENTS.forEach(ev =>
    document.addEventListener(ev, onFirstGesture, { capture: true })
  )
}

/* ------------------------------ 跨标签单例协调 ------------------------------
 * 多个浏览器标签是各自独立的 JS 上下文（各有 <audio>），若各播各的会出现「每个标签都在放歌」。
 * 用 BroadcastChannel 协调出一个「主动播放标签」：只有它出声；其余标签检测到别处在播放时自动让位暂停。
 * 新标签加载并按持久化状态续播前会先探测：存在活动标签就让位，不再重复播放。
 */
const TAB_ID = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`
/** 本标签是否为主动播放标签：唯一允许出声的一方 */
const isPrimary = ref(false)
/** 其他标签正在播放：本标签已让位（本地不出声），用于提示展示 */
const remotePlaying = ref(false)
let playerChannel: BroadcastChannel | null = null

type PlayerMessage =
  | { t: 'play'; id: string; track: MusicPlayerTrack | null }
  | { t: 'stop'; id: string }
  | { t: 'probe'; id: string }

const postPlayerMessage = (msg: PlayerMessage) => {
  try {
    playerChannel?.postMessage(msg)
  } catch {
    // 通道已关闭等发送失败忽略
  }
}

/** 认领主动播放权（本标签即将出声前调用） */
const claimPlayback = () => {
  isPrimary.value = true
  remotePlaying.value = false
}

/** 让位主动播放权：暂停本地音频，声音由另一标签产生 */
const yieldPlayback = () => {
  isPrimary.value = false
  remotePlaying.value = true
  const audio = audioRef.value
  if (audio && !audio.paused) audio.pause()
  playing.value = false
}

/** 广播「已停止播放」：主动标签暂停/播完/关闭时调用，清除其他标签的让位提示 */
const broadcastStopped = () => {
  if (isPrimary.value) postPlayerMessage({ t: 'stop', id: TAB_ID })
}

/* -- 刷新/新标签续播探测：短暂等待其他活动标签应答，无应答才接管续播 -- */
let restoreProbeTimer: ReturnType<typeof setTimeout> | null = null
let restoreProbing = false
let restoreAudioReady = false

const finishRestoreProbe = (claim: boolean) => {
  if (restoreProbeTimer) {
    clearTimeout(restoreProbeTimer)
    restoreProbeTimer = null
  }
  if (!restoreProbing) return
  restoreProbing = false
  if (claim) {
    claimPlayback()
    if (restoreAudioReady) {
      restoreAudioReady = false
      const audio = audioRef.value
      if (audio && props.track) audio.play().catch(() => enableGestureResume())
    }
  } else {
    isPrimary.value = false
    remotePlaying.value = true
    restoreAudioReady = false
  }
}

const startRestoreProbe = () => {
  restoreProbing = true
  postPlayerMessage({ t: 'probe', id: TAB_ID })
  if (restoreProbeTimer) clearTimeout(restoreProbeTimer)
  restoreProbeTimer = setTimeout(() => {
    restoreProbeTimer = null
    // 超时无活动播放方应答：本标签接管续播
    finishRestoreProbe(true)
  }, 250)
}

const onPlayerMessage = (event: MessageEvent) => {
  const msg = event.data as PlayerMessage | null
  if (!msg || typeof msg !== 'object' || !('t' in msg) || msg.id === TAB_ID) return
  if (msg.t === 'play') {
    // 其他标签在播放：本标签让位（若正在探测续播则放弃接管）
    finishRestoreProbe(false)
    yieldPlayback()
  } else if (msg.t === 'stop') {
    remotePlaying.value = false
  } else if (msg.t === 'probe') {
    // 新标签探测当前活动播放方：本标签正在播放则应答宣示
    if (isPrimary.value && playing.value) {
      postPlayerMessage({ t: 'play', id: TAB_ID, track: props.track })
    }
  }
}

function loadCollapsed() {
  try {
    return localStorage.getItem(COLLAPSED_STORAGE_KEY) === '1'
  } catch {
    return false
  }
}

/** 播放器收起状态：持久化，刷新后保持 */
const collapsed = ref(loadCollapsed())

const toggleCollapsed = () => {
  collapsed.value = !collapsed.value
  try {
    localStorage.setItem(COLLAPSED_STORAGE_KEY, collapsed.value ? '1' : '0')
  } catch {
    // 存储失败忽略（如隐私模式）
  }
}

/** 播放模式：sequential 顺序播放（末曲停止）/ listLoop 列表循环 / singleLoop 单曲循环 */
type PlayMode = 'sequential' | 'listLoop' | 'singleLoop'

function loadPlayMode(): PlayMode {
  try {
    const mode = localStorage.getItem(MODE_STORAGE_KEY)
    if (mode === 'listLoop' || mode === 'singleLoop') return mode
  } catch {
    // 存储失败用默认
  }
  return 'sequential'
}

const playMode = ref<PlayMode>(loadPlayMode())

const playModeLabel = computed(() => {
  if (playMode.value === 'listLoop') return '列表循环'
  if (playMode.value === 'singleLoop') return '单曲循环'
  return '顺序播放'
})

const cyclePlayMode = () => {
  const order: PlayMode[] = ['sequential', 'listLoop', 'singleLoop']
  const index = order.indexOf(playMode.value)
  playMode.value = order[(index + 1) % order.length]
  try {
    localStorage.setItem(MODE_STORAGE_KEY, playMode.value)
  } catch {
    // 存储失败忽略（如隐私模式）
  }
}

// 同步播放状态到全局 store：音乐生成等页面据此判断「没有正在播放」（无曲目或已暂停）时接续播放新曲目
watch(playing, (value) => {
  musicPlayerStore.setPlaying(value)
}, { immediate: true })

const playerTitle = computed(() => {
  if (loading.value) return '音频加载中…'
  if (error.value) return error.value
  if (props.track) return props.track.name || `曲目 #${props.track.id}`
  return '播放列表'
})

const formatTime = (seconds: number) => {
  const total = Math.max(0, Math.floor(seconds || 0))
  const m = Math.floor(total / 60)
  const s = total % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
}

/**
 * 构造带令牌的音频流地址：<audio> 无法携带 Authorization 头，
 * 网关仅对音乐音频路径放行 ?token= 鉴权（见 AuthGlobalFilter）。
 */
const buildAudioUrl = (id: string | number) => {
  const token = useUserStore().token || ''
  return `/api/ai/music/history/${id}/audio?token=${encodeURIComponent(token)}`
}

/* ---------------------------------------- 同步歌词 ---------------------------------------- */

/** 歌词面板显隐（popover）；列表容器用于当前行居中滚动 */
const lyricsVisible = ref(false)
const lyricsListRef = ref<HTMLElement | null>(null)
/** 当前曲目歌词文本：空字符串表示纯音乐（无歌词） */
const lyricsText = ref('')
const lyricsLoading = ref(false)
const lyricsError = ref('')

/** 歌词缓存：曲目 ID → 歌词文本（空字符串为纯音乐）；失败不缓存，下次打开面板重试 */
const lyricsCache = new Map<string, string>()

/** 按需拉取歌词：曲目对象未携带 lyrics 字段时（如旧版本持久化到 localStorage 的数据） */
const fetchLyrics = async (track: MusicPlayerTrack) => {
  const key = String(track.id)
  const cached = lyricsCache.get(key)
  if (cached !== undefined) {
    lyricsText.value = cached
    return
  }
  lyricsLoading.value = true
  lyricsError.value = ''
  try {
    const res: any = await musicHistoryDetail(String(track.id))
    const text = typeof res?.data?.lyrics === 'string' ? res.data.lyrics : ''
    lyricsCache.set(key, text)
    // 请求期间若已切曲，只写缓存不回写面板
    if (props.track && String(props.track.id) === key) lyricsText.value = text
  } catch {
    // 请求拦截器已提示错误；面板内仅展示空态文案
    if (props.track && String(props.track.id) === key) lyricsError.value = '歌词加载失败'
  } finally {
    if (props.track && String(props.track.id) === key) lyricsLoading.value = false
  }
}

// 切曲时重置并加载歌词：优先用曲目自带字段，缺省时请求详情接口
watch(() => props.track, (track) => {
  lyricsText.value = ''
  lyricsLoading.value = false
  lyricsError.value = ''
  if (!track) return
  if (typeof track.lyrics === 'string') {
    lyricsText.value = track.lyrics
    lyricsCache.set(String(track.id), track.lyrics)
    return
  }
  void fetchLyrics(track)
}, { immediate: true })

/** 解析后的歌词行 */
const lyricLines = computed(() => parseLyrics(lyricsText.value))
/** 是否含 LRC 时间戳：决定提示文案（精确同步 / 估算） */
const hasLrcTimestamps = computed(() => lyricLines.value.some(line => line.timestamp !== null))
/** 歌词时间轴用的总时长：优先音频实际时长，未加载时退回曲目配置时长 */
const lyricDuration = computed(() => duration.value || Number(props.track?.durationSec) || 0)
/** 带时间轴的歌词行 */
const timedLyrics = computed(() => buildTimeline(lyricLines.value, lyricDuration.value))
/** 当前高亮的歌词行下标：时长未知（-1）时不高亮 */
const activeLyricIndex = computed(() =>
  lyricDuration.value > 0 ? findActiveIndex(timedLyrics.value, currentTime.value) : -1
)

const lyricsHint = computed(() => {
  if (!lyricLines.value.length) return ''
  if (lyricDuration.value <= 0) return '音频加载完成后即可生成时间轴'
  return hasLrcTimestamps.value
    ? '含时间戳歌词，按时间戳精确同步；点击行可跳转'
    : '歌词无时间戳，时间轴按字符权重估算；点击行可跳转'
})

/** 当前行变化时把歌词列表滚动到居中位置（仅面板打开时，避免无谓渲染） */
watch(activeLyricIndex, (index) => {
  if (!lyricsVisible.value || index < 0) return
  void nextTick(() => {
    const list = lyricsListRef.value
    if (!list) return
    const element = list.children[index] as HTMLElement | undefined
    if (!element) return
    const target = element.offsetTop - list.clientHeight / 2 + element.clientHeight / 2
    list.scrollTo({ top: Math.max(0, target), behavior: 'smooth' })
  })
})

/** 点击歌词行：跳转到该行开始时间（时间轴已构建时可用） */
const seekToLyric = (index: number) => {
  const audio = audioRef.value
  const line = timedLyrics.value[index]
  if (!audio || !line || lyricDuration.value <= 0) return
  const audioDuration = Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : lyricDuration.value
  const target = Math.min(Math.max(line.start, 0), Math.max(0, audioDuration - 0.2))
  audio.currentTime = target
  currentTime.value = target
  // 跳转后立即持久化位置，刷新时从新位置恢复
  if (props.track) {
    lastPersistedSec = Math.floor(target)
    persistCurrent(props.track, target, playing.value)
  }
}

/** 切换曲目：直接交给 <audio> 流式加载（渐进播放 + Range 续传），不再预先下载完整文件。 */
const loadTrack = (track: MusicPlayerTrack | null) => {
  audioRef.value?.pause()
  playing.value = false
  currentTime.value = 0
  duration.value = 0
  error.value = ''
  lastPersistedSec = -1
  if (!track) {
    audioUrl.value = ''
    loading.value = false
    return
  }
  loading.value = true
  audioUrl.value = buildAudioUrl(track.id)
}

const togglePlay = () => {
  const audio = audioRef.value
  if (!audio || !audioUrl.value) return
  if (audio.paused) {
    // 本标签主动播放：先认领主动权（若正让位给其他标签，此处接管）
    claimPlayback()
    audio.play().catch(() => {})
  } else {
    audio.pause()
  }
}

/** 主播放按钮：有当前曲目时播放/暂停；仅有播放列表时从首曲开始。 */
const onPlayPauseClick = () => {
  if (!props.track) {
    if (playlist.value.length) {
      emit('track-change', playlist.value[0])
    }
    return
  }
  togglePlay()
}

/** 从头播放当前曲目（供父组件在重复点击同一曲目时调用）。 */
const restart = () => {
  const audio = audioRef.value
  if (!audio || !audioUrl.value) return
  audio.currentTime = 0
  claimPlayback()
  audio.play().catch(() => {})
}

/** 播放位置持久化的节流标记：每 5 秒最多写一次 localStorage，避免 timeupdate 高频写入 */
let lastPersistedSec = -1
const POSITION_PERSIST_INTERVAL_SEC = 5

const onTimeUpdate = () => {
  const audio = audioRef.value
  if (!audio) return
  currentTime.value = audio.currentTime
  // 播放中周期性持久化位置：否则位置停留在上次播放/暂停时刻，刷新后总是从头开始
  const sec = Math.floor(audio.currentTime)
  if (sec !== lastPersistedSec && sec % POSITION_PERSIST_INTERVAL_SEC === 0 && props.track) {
    lastPersistedSec = sec
    persistCurrent(props.track, audio.currentTime, playing.value)
  }
}

const onLoadedMetadata = () => {
  const audio = audioRef.value
  if (!audio) return
  duration.value = Number.isFinite(audio.duration) ? audio.duration : 0
  audio.volume = volume.value / 100
  loading.value = false
  // 刷新恢复：从上次播放位置续播（仅恢复加载时生效一次）
  if (resumePosition > 0 && resumePosition < duration.value) {
    audio.currentTime = resumePosition
    currentTime.value = resumePosition
  }
  resumePosition = 0
  if (pendingPlay.value) {
    pendingPlay.value = false
    if (pendingPlayIsRestore.value) {
      // 刷新/新标签恢复：仅当探测认领到主动权才续播；已让位或探测未决则暂不播放
      if (restoreProbing) {
        restoreAudioReady = true // 音频已就绪，等探测结果
      } else if (isPrimary.value) {
        audio.play().catch(() => enableGestureResume())
      }
    } else {
      // 用户点歌/列表切歌：认领主动权并播放
      claimPlayback()
      // 浏览器可能拦截无手势的自动播放：被拦截时等待用户首次交互再续播
      audio.play().catch(() => enableGestureResume())
    }
  }
}

/** 播放时保存播放状态；刷新后据此自动续播 */
const onPlay = () => {
  playing.value = true
  // 主动标签在音频真正开始时广播：其他标签收到后让位
  if (isPrimary.value) postPlayerMessage({ t: 'play', id: TAB_ID, track: props.track })
  if (props.track) {
    persistCurrent(props.track, currentTime.value, true)
  }
}

/** 暂停时保存播放位置与暂停状态，供刷新后恢复 */
const onPause = () => {
  playing.value = false
  // 主动标签暂停：广播停止，清除其他标签的让位提示（让位方 isPrimary 已为 false，不会误播）
  broadcastStopped()
  if (props.track) {
    persistCurrent(props.track, currentTime.value, false)
  }
}

/** 播放结束：按当前播放模式切歌——单曲循环重播、列表循环末曲回首曲、顺序播放末曲停止。 */
const onEnded = () => {
  playing.value = false
  currentTime.value = 0
  const current = props.track
  if (!current) return
  persistCurrent(current, 0, false)

  // 单曲循环：从头重播当前曲目
  if (playMode.value === 'singleLoop') {
    restart()
    return
  }

  const index = playlist.value.findIndex(item => String(item.id) === String(current.id))
  if (index < 0) {
    broadcastStopped()
    return
  }
  if (index < playlist.value.length - 1) {
    // 还有下一首：顺序播放 / 列表循环都直接切下一首
    emit('track-change', playlist.value[index + 1])
    return
  }
  if (playMode.value === 'listLoop') {
    // 列表循环：末曲回到首曲
    emit('track-change', playlist.value[0])
    return
  }
  // 顺序播放：末曲播完即停止
  broadcastStopped()
}

const onAudioError = () => {
  if (audioUrl.value) {
    error.value = '音频播放失败'
    loading.value = false
  }
}

const onSeek = (value: number | number[]) => {
  const audio = audioRef.value
  const target = Array.isArray(value) ? value[0] : value
  if (!audio || !Number.isFinite(target)) return
  audio.currentTime = target
  currentTime.value = target
  // 拖动进度后立即持久化，刷新时从新位置恢复
  if (props.track) {
    lastPersistedSec = Math.floor(target)
    persistCurrent(props.track, target, playing.value)
  }
}

const onVolumeChange = (value: number | number[]) => {
  const target = Array.isArray(value) ? value[0] : value
  volume.value = target
  if (audioRef.value) audioRef.value.volume = target / 100
  localStorage.setItem(VOLUME_STORAGE_KEY, String(target))
}

/** 加入播放列表（按 ID 去重）；供父页面在历史记录中调用。 */
const addToPlaylist = (record: MusicPlayerTrack) => {
  if (!record || record.id == null) return
  if (playlist.value.some(item => String(item.id) === String(record.id))) {
    ElMessage.info('该曲目已在播放列表中')
    return
  }
  playlist.value.push(record)
  persistPlaylist()
  ElMessage.success(`已加入播放列表（共 ${playlist.value.length} 首）`)
}

/** 确保曲目在播放列表中（静默、按 ID 去重）：播放即入列，保证自动切歌与列表连续 */
const ensureInPlaylist = (record: MusicPlayerTrack) => {
  if (!record || record.id == null) return
  if (playlist.value.some(item => String(item.id) === String(record.id))) return
  playlist.value.push(record)
  persistPlaylist()
}

const removeAt = (index: number) => {
  const [removed] = playlist.value.splice(index, 1)
  persistPlaylist()
  if (removed && props.track && String(props.track.id) === String(removed.id)) {
    emit('track-change', null)
  }
}

/** 按曲目 ID 从播放列表移除（记录被删除时由父页面调用）。 */
const removeFromPlaylist = (id: string | number) => {
  const index = playlist.value.findIndex(item => String(item.id) === String(id))
  if (index >= 0) {
    removeAt(index)
  }
}

const clearPlaylist = () => {
  playlist.value = []
  persistPlaylist()
}

/** 点击播放列表项：非当前曲目则切换播放，当前曲目则从头播放。 */
const playPlaylistItem = (item: MusicPlayerTrack) => {
  if (props.track && String(props.track.id) === String(item.id)) {
    restart()
    return
  }
  emit('track-change', item)
}

/** 播放列表中上一首（循环：第一首时回到最后一首；无当前曲目时播最后一首） */
const playPrevious = () => {
  if (!playlist.value.length) return
  const current = props.track
  const index = current
    ? playlist.value.findIndex(item => String(item.id) === String(current.id))
    : -1
  const target = playlist.value[index <= 0 ? playlist.value.length - 1 : index - 1]
  if (target) emit('track-change', target)
}

/** 播放列表中下一首（循环：最后一首时回到第一首；无当前曲目时播第一首） */
const playNext = () => {
  if (!playlist.value.length) return
  const current = props.track
  const index = current
    ? playlist.value.findIndex(item => String(item.id) === String(current.id))
    : -1
  const target = playlist.value[(index + 1) % playlist.value.length]
  if (target) emit('track-change', target)
}

/** 关闭按钮：一键完全关闭——停止播放并清空播放列表，播放器随之隐藏（曲目随时可从历史记录重新播放/入列）。 */
const handleClose = () => {
  emit('clear')
  clearPlaylist()
}

defineExpose({ restart, addToPlaylist, removeFromPlaylist })

// 在 watch 的 immediate 运行前读取持久化的当前曲目，供 onMounted 恢复
const persistedCurrent = loadPersistedCurrent()

watch(() => props.track, (track, prevTrack) => {
  // 切曲/恢复时清除上一个曲目遗留的「等待交互续播」状态
  stopGestureResume()
  // 恢复加载时按刷新前的播放状态决定是否自动续播；其余场景（用户点歌/列表切歌）自动播放
  const isRestore = restoreAutoPlay !== null
  const autoPlay = isRestore ? (restoreAutoPlay as boolean) : true
  restoreAutoPlay = null
  pendingPlay.value = !!track && autoPlay
  pendingPlayIsRestore.value = !!track && autoPlay && isRestore
  loadTrack(track)
  if (track) {
    // 播放即入列（静默去重）：保证自动切歌与播放列表连续
    ensureInPlaylist(track)
    // 恢复加载保留已持久化的位置（避免用户未播放又刷新时丢失）；切曲从 0 开始
    persistCurrent(track, isRestore ? resumePosition : 0, autoPlay)
  } else if (prevTrack !== undefined) {
    // 清空当前曲目（关闭播放器/记录被删除）：清除持久化记录；初次挂载时不删（待恢复）
    persistCurrent(null, 0, false)
  }
}, { immediate: true })

const onBeforeUnload = () => {
  if (props.track) {
    persistCurrent(props.track, currentTime.value, playing.value)
  }
}

/** 页面隐藏/关闭：广播停止，清除其他标签「正在其他窗口播放」提示 */
const onPageHideBroadcast = () => {
  broadcastStopped()
}

onMounted(() => {
  window.addEventListener('beforeunload', onBeforeUnload)
  // 注册播放器方法到全局 store，页面（如音乐生成）通过 store 调用播放/播放列表操作
  musicPlayerStore.registerControls({ restart, addToPlaylist, removeFromPlaylist })
  // 跨标签单例：建立 BroadcastChannel 监听其他标签的播放协调；页面隐藏/关闭前通知其他标签
  if (typeof BroadcastChannel !== 'undefined') {
    playerChannel = new BroadcastChannel('crawler-music-player')
    playerChannel.addEventListener('message', onPlayerMessage)
    window.addEventListener('pagehide', onPageHideBroadcast)
  }
  // 刷新恢复：把上次的当前曲目交回父页面同步选中状态，播放器随之加载并按原播放状态续播
  if (persistedCurrent) {
    resumePosition = persistedCurrent.position
    restoreAutoPlay = persistedCurrent.playing
    // 自动续播前先探测其他活动标签：存在则让位，避免多标签重复播放
    if (persistedCurrent.playing) startRestoreProbe()
    emit('track-change', persistedCurrent.track)
  }
})

onBeforeUnmount(() => {
  audioRef.value?.pause()
  window.removeEventListener('beforeunload', onBeforeUnload)
  window.removeEventListener('pagehide', onPageHideBroadcast)
  stopGestureResume()
  musicPlayerStore.registerControls(null)
  musicPlayerStore.setPlaying(false)
  // 跨标签单例：卸载前通知其他标签（清除「正在其他窗口播放」提示）并释放通道
  broadcastStopped()
  if (restoreProbeTimer) clearTimeout(restoreProbeTimer)
  if (playerChannel) {
    playerChannel.removeEventListener('message', onPlayerMessage)
    playerChannel.close()
    playerChannel = null
  }
  if (props.track) {
    persistCurrent(props.track, currentTime.value, playing.value)
  }
})
</script>

<style scoped>
/* 全局播放器底栏：Layout.vue 中 el-main 的兄弟节点，固定在内容区底部，不随页面内容滚动 */
.music-player {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding: 12px 16px;
  border-top: 1px solid var(--chrome-line);
  background: var(--el-bg-color-overlay);
  box-shadow: var(--el-box-shadow-lighter);
}

/* 收起态：整体缩小为右下角悬浮方框，点击展开 */
.music-player-mini {
  position: fixed;
  right: 24px;
  bottom: 24px;
  z-index: 20;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  background: var(--el-bg-color-overlay);
  box-shadow: var(--el-box-shadow-lighter);
  color: var(--el-color-primary);
  font-size: 22px;
  cursor: pointer;
  transition: box-shadow 0.2s ease, transform 0.2s ease;
}

.music-player-mini:hover {
  box-shadow: var(--el-box-shadow-light);
  transform: translateY(-2px);
}

/* 播放模式按钮：单曲循环时右上角加「1」角标 */
.player-mode-btn {
  position: relative;
}

.mode-one {
  position: absolute;
  top: 3px;
  right: 5px;
  font-size: 9px;
  font-weight: 700;
  line-height: 1;
  color: var(--el-color-primary);
  pointer-events: none;
}

.player-info {
  flex: 0 1 240px;
  min-width: 0;
}

.player-title {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--el-text-color-primary);
  font-size: 14px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.player-sub {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin-top: 2px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.remote-hint {
  color: var(--el-color-primary);
}

.player-controls {
  flex: 1 1 320px;
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.player-time {
  flex: none;
  min-width: 42px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  text-align: center;
}

.player-progress {
  flex: 1 1 auto;
  min-width: 120px;
}

.player-volume-icon {
  flex: none;
  color: var(--el-text-color-secondary);
}

.player-volume {
  flex: none;
  width: 90px;
}

.player-playlist-badge {
  flex: none;
  line-height: 1;
}

.player-playlist-badge :deep(.el-badge__content) {
  top: 6px;
  right: 10px;
}

.playlist-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.playlist-title {
  color: var(--el-text-color-primary);
  font-size: 13px;
  font-weight: 600;
}

.playlist-items {
  max-height: 320px;
  overflow-y: auto;
}

.playlist-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 6px;
  border-radius: 6px;
  cursor: pointer;
}

.playlist-item:hover {
  background: var(--el-fill-color-light);
}

.playlist-item.is-current .playlist-item-name {
  color: var(--el-color-primary);
  font-weight: 600;
}

.playlist-index {
  flex: none;
  width: 20px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  text-align: center;
}

.playlist-item-info {
  flex: 1;
  min-width: 0;
}

.playlist-item-name {
  color: var(--el-text-color-regular);
  font-size: 13px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.playlist-item-meta {
  display: flex;
  gap: 8px;
  margin-top: 2px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

/* 同步歌词面板：行居中排版，当前行高亮；列表 position:relative 供 offsetTop 计算滚动位置 */
.lyrics-panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.lyrics-header {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}

.lyrics-title {
  flex: none;
  color: var(--el-text-color-primary);
  font-size: 13px;
  font-weight: 600;
}

.lyrics-hint {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  text-align: right;
}

.lyrics-state {
  padding: 36px 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
  text-align: center;
}

.lyrics-list {
  position: relative;
  max-height: 340px;
  overflow-y: auto;
  overscroll-behavior-y: contain;
}

.lyric-line {
  padding: 7px 10px;
  border-radius: 6px;
  color: var(--el-text-color-regular);
  font-size: 13px;
  line-height: 1.5;
  text-align: center;
  white-space: pre-wrap;
  cursor: pointer;
  transition: color 0.15s ease, background 0.15s ease;
}

.lyric-line:hover {
  background: var(--el-fill-color-light);
}

/* 段落标记（[主歌] 等）：弱化展示 */
.lyric-line.is-section {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

/* 当前行：主题色高亮 */
.lyric-line.is-active {
  color: var(--el-color-primary);
  font-weight: 600;
  background: rgba(var(--el-color-primary-rgb), 0.08);
}
</style>
